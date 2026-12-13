package cn.partialy.pm.conceptvip.auth

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.api.ConceptEndpoint
import cn.partialy.pm.conceptvip.api.ConceptVipAccountApi
import cn.partialy.pm.conceptvip.api.ConceptVipLiteCrypto
import cn.partialy.pm.conceptvip.api.ConceptVipProtocol
import cn.partialy.pm.conceptvip.api.DirectDevice
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

internal data class SmsAccountCandidate(
    val userid: String,
    val nickname: String,
)

internal sealed interface SmsSendResult {
    data class Sent(val maskedMobile: String, val cooldownUntil: Long) : SmsSendResult
    data class RiskControl(val message: String) : SmsSendResult
}

internal sealed interface SmsVerifyResult {
    data class Completed(
        val userid: String,
        val hasDeviceBinding: Boolean,
        val committedRevision: String?,
    ) : SmsVerifyResult {
        override fun toString() = "Completed(userid=$userid, hasDeviceBinding=$hasDeviceBinding)"
    }
    data class SelectAccount(val candidates: List<SmsAccountCandidate>) : SmsVerifyResult
    data class RiskControl(val message: String) : SmsVerifyResult
}

/**
 * 概念版（3116/11440）短信验证码登录状态机。
 * 手机号、验证码仅保留于内存会话，完成或取消后立即清零，绝不落盘或写入日志/异常。
 */
internal class ConceptVipSmsLogin(
    private val accounts: ConceptVipAccountAccess,
    private val api: ConceptVipAccountApi,
    private val clock: () -> Long = System::currentTimeMillis,
    private val tempKeyProvider: () -> String = { ConceptVipLiteCrypto.randomTempKey() },
) {
    private val mutex = Mutex()
    private var busy = false
    private var session: SmsSession? = null

    private class SmsSession(
        var mobile: String,
        val device: DirectDevice,
        val target: ConceptVipAccount?,
        val expectedRevision: String?,
        var cooldownUntil: Long,
    ) {
        fun clear() {
            mobile = ""
        }
    }

    private fun maskMobile(mobile: String): String =
        if (mobile.length == 11) "${mobile.substring(0, 3)}****${mobile.substring(7)}" else "***"

    private fun formatProtocolMobile(mobile: String): String =
        "${mobile.substring(0, 2)}*****${mobile.substring(10, 11)}"

    private fun intField(obj: JsonObject, key: String): Int? =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun textField(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun isRiskControl(body: JsonObject, ssaCode: String?): Boolean {
        if (!ssaCode.isNullOrBlank()) return true
        val code = intField(body, "error_code") ?: 0
        if (code in RISK_ERROR_CODES) return true
        val msg = textField(body, "error_msg") ?: textField(body, "msg") ?: ""
        return RISK_MSG_REGEX.containsMatchIn(msg)
    }

    private fun parseCandidates(data: JsonObject?): List<SmsAccountCandidate> {
        if (data == null) return emptyList()
        val listEl = listOf("userid_list", "list", "accounts", "users")
            .firstNotNullOfOrNull { key -> data[key] as? JsonArray }
            ?: return emptyList()
        return listEl.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> {
                    val uid = item.contentOrNull?.trim().orEmpty()
                    if (uid.matches(UID_REGEX)) SmsAccountCandidate(uid, "") else null
                }
                is JsonObject -> {
                    val uid = (item["userid"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (!uid.matches(UID_REGEX)) return@mapNotNull null
                    val nick = (item["nickname"] as? JsonPrimitive)?.contentOrNull?.trim()
                        ?: (item["username"] as? JsonPrimitive)?.contentOrNull?.trim()
                        ?: ""
                    SmsAccountCandidate(uid, nick)
                }
                else -> null
            }
        }.distinctBy { it.userid }
    }

    private fun buildDevice(target: ConceptVipAccount?): DirectDevice {
        val fields = target?.extraCookieFields.orEmpty()
        val guid = fields["KUGOU_API_GUID"] ?: UUID.randomUUID().toString()
        val base = ConceptVipProtocol.deviceFromGuid(guid)
        return base.copy(
            mid = fields["KUGOU_API_MID"] ?: target?.mid ?: base.mid,
            dfid = target?.dfid,
            dev = fields["KUGOU_API_DEV"],
        )
    }

    suspend fun send(
        rawMobile: String,
        targetUserid: String? = null,
        expectedRevision: String? = null,
    ): SmsSendResult {
        val mobile = rawMobile.trim()
        require(mobile.matches(MOBILE_REGEX)) { "请输入正确的 11 位手机号" }
        val (device, target, existingCooldown) = mutex.withLock {
            check(!busy) { "短信请求处理中，请稍候" }
            val now = clock()
            val currentSession = session
            if (currentSession != null && currentSession.cooldownUntil > now) {
                val left = ((currentSession.cooldownUntil - now + 999L) / 1000L).coerceAtLeast(1L)
                error("请等待 ${left} 秒后再重新获取验证码")
            }
            val targetAcc = targetUserid?.let { uid ->
                accounts.read().firstOrNull { it.userid == uid } ?: error("账号不存在")
            }
            check(expectedRevision == null || targetAcc?.credentialRevision == expectedRevision) { "本地账号已变更" }
            val dev = if (currentSession != null && currentSession.target?.userid == targetUserid) {
                currentSession.device
            } else {
                buildDevice(targetAcc)
            }
            busy = true
            Triple(dev, targetAcc, currentSession?.cooldownUntil ?: 0L)
        }
        return try {
            val body = buildJsonObject {
                put("businessid", 5)
                put("mobile", mobile)
                put("plat", 3)
            }.toString()
            val res = api.post(
                endpoint = ConceptEndpoint.SMS_SEND,
                device = device,
                jsonBody = body,
                extraHeaders = mapOf("x-router" to "login.user.kugou.com"),
            )
            if (isRiskControl(res.body, res.ssaCode)) {
                return SmsSendResult.RiskControl("当前环境触发官方安全风控，请切换扫码登录")
            }
            val status = intField(res.body, "status") ?: 0
            val errCode = intField(res.body, "error_code") ?: 0
            if (status != 1 || errCode != 0) {
                val msg = textField(res.body, "error_msg") ?: textField(res.body, "msg")
                if (msg != null && RATE_LIMIT_REGEX.containsMatchIn(msg)) {
                    error("验证码发送过于频繁，请稍后再试")
                }
                error("验证码发送失败，请稍后重试")
            }
            val now = clock()
            val cooldownUntil = maxOf(existingCooldown, now + COOLDOWN_MS)
            mutex.withLock {
                session?.clear()
                session = SmsSession(mobile, device, target, expectedRevision, cooldownUntil)
            }
            SmsSendResult.Sent(maskMobile(mobile), cooldownUntil)
        } finally {
            mutex.withLock { busy = false }
        }
    }

    suspend fun verify(rawCode: String, selectedUserid: String? = null): SmsVerifyResult {
        val code = rawCode.trim()
        require(code.matches(CODE_REGEX)) { "请输入有效的短信验证码" }
        if (selectedUserid != null) {
            require(selectedUserid.matches(UID_REGEX)) { "所选账号标识无效" }
        }
        val active = mutex.withLock {
            check(!busy) { "登录请求处理中，请稍候" }
            val s = session?.takeIf { it.mobile.matches(MOBILE_REGEX) } ?: error("请先获取短信验证码")
            if (s.target != null && selectedUserid != null && selectedUserid != s.target.userid) {
                error("所选账号与当前重登目标不一致")
            }
            busy = true
            s
        }
        return try {
            val nowMs = clock()
            val tempKey = tempKeyProvider()
            val plainParams = buildJsonObject {
                put("mobile", active.mobile)
                put("code", code)
            }.toString()
            val encParams = ConceptVipLiteCrypto.aesEncryptWithTempKey(plainParams, tempKey)
            val pkPlain = buildJsonObject {
                put("clienttime_ms", nowMs)
                put("key", tempKey)
            }.toString()
            val pkHex = ConceptVipLiteCrypto.rsaEncryptNoPadding(pkPlain).uppercase()
            val mac = active.target?.extraCookieFields?.get("KUGOU_API_MAC").orEmpty()
            val dev = active.device.dev.orEmpty()
            val t1 = ConceptVipLiteCrypto.aesEncryptFixed(
                "|$nowMs",
                ConceptVipLiteCrypto.LITE_T1_KEY,
                ConceptVipLiteCrypto.LITE_T1_IV,
            )
            val t2 = ConceptVipLiteCrypto.aesEncryptFixed(
                "${active.device.guid}|0f607264fc6318a92b9e13c65db7cd3c|$mac|$dev|$nowMs",
                ConceptVipLiteCrypto.LITE_T2_KEY,
                ConceptVipLiteCrypto.LITE_T2_IV,
            )
            val body = buildJsonObject {
                put("plat", 1)
                put("support_multi", 1)
                put("t1", t1)
                put("t2", t2)
                put("clienttime_ms", nowMs)
                put("mobile", formatProtocolMobile(active.mobile))
                put("key", ConceptVipLiteCrypto.signParamsKey(nowMs))
                put("pk", pkHex)
                put("params", encParams)
                put("dfid", active.device.dfid?.takeIf { it.isNotBlank() } ?: "-")
                put("gitversion", "5f0b7c4")
                if (dev.isNotBlank()) put("dev", dev)
                val targetUid = selectedUserid ?: active.target?.userid
                if (!targetUid.isNullOrBlank()) put("userid", targetUid)
            }.toString()

            val res = api.post(
                endpoint = ConceptEndpoint.SMS_LOGIN,
                device = active.device,
                jsonBody = body,
                extraHeaders = mapOf(
                    "support-calm" to "1",
                    "User-Agent" to "Android16-1070-11440-130-0-LOGIN-wifi",
                ),
            )
            if (isRiskControl(res.body, res.ssaCode)) {
                return SmsVerifyResult.RiskControl("当前环境触发官方安全风控，请切换扫码登录")
            }
            val errCode = intField(res.body, "error_code") ?: 0
            val rawData = runCatching { res.body["data"]?.jsonObject }.getOrNull()
            if (errCode == 34175) {
                val candidates = parseCandidates(rawData)
                if (candidates.isNotEmpty() && active.target == null) {
                    return SmsVerifyResult.SelectAccount(candidates)
                }
                error("该手机号绑定了多个酷狗账号，请使用扫码登录")
            }
            val status = intField(res.body, "status") ?: 0
            if (status != 1 || errCode != 0 || rawData == null) {
                error("短信验证码错误或已失效，请重新验证")
            }
            val data = ConceptVipLiteCrypto.mergeSecuParams(rawData, tempKey)
            val uid = textField(data, "userid").orEmpty()
            val token = textField(data, "token").orEmpty()
            if (!uid.matches(UID_REGEX) || token.isBlank() || token in INVALID_TOKENS || token.any { it.code !in 32..126 || it == ';' }) {
                error("登录响应缺少有效凭据")
            }
            val dfid = textField(data, "dfid")?.takeIf { DeviceRegistrationProtocol.validDfid(it) }
            val nickname = textField(data, "nickname").orEmpty()
            val extras = LinkedHashMap<String, String>()
            listOf("vip_type", "vip_token", "t1").forEach { key ->
                (data[key] as? JsonPrimitive)?.contentOrNull?.let { extras[key] = it }
            }
            extras["KUGOU_API_GUID"] = active.device.guid
            extras["KUGOU_API_MID"] = active.device.mid

            val committed = mutex.withLock {
                val current = accounts.read().firstOrNull { it.userid == uid }
                val target = active.target
                if (target != null && (target.userid != uid || current?.credentialRevision != target.credentialRevision)) {
                    error("登录账号与目标账号不一致或状态已变更")
                }
                if (target == null && current != null) {
                    error("账号已存在，请从对应账号重新登录")
                }
                val candidate = ConceptVipAccount(
                    userid = uid,
                    token = token,
                    dfid = dfid ?: target?.dfid,
                    mid = active.device.mid,
                    uuid = target?.uuid,
                    nickname = nickname.ifBlank { target?.nickname.orEmpty() },
                    extraCookieFields = extras,
                    autoCheckinEnabled = target?.autoCheckinEnabled ?: false,
                )
                val saved = accounts.commit(candidate, target?.credentialRevision)
                    ?: error("账号已变更，请重新登录")
                session?.clear()
                session = null
                saved
            }
            SmsVerifyResult.Completed(
                userid = committed.userid,
                hasDeviceBinding = !committed.dfid.isNullOrBlank(),
                committedRevision = committed.credentialRevision,
            )
        } finally {
            mutex.withLock { busy = false }
        }
    }

    suspend fun cancel() = mutex.withLock {
        session?.clear()
        session = null
    }

    companion object {
        private const val COOLDOWN_MS = 60_000L
        private val MOBILE_REGEX = Regex("^1[3-9]\\d{9}$")
        private val CODE_REGEX = Regex("^\\d{4,8}$")
        private val UID_REGEX = Regex("^[1-9][0-9]{0,29}$")
        private val INVALID_TOKENS = setOf("null", "undefined")
        private val RISK_ERROR_CODES = setOf(20028, 20029, 20030)
        private val RISK_MSG_REGEX = Regex("滑块|安全验证|图形|验证码校验|风控")
        private val RATE_LIMIT_REGEX = Regex("频繁|稍后|60\\s*秒|上限|次数")
    }
}
