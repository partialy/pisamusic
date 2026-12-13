package cn.partialy.pm.network.nativeapi.kg

import cn.partialy.pm.network.nativeapi.auth.SmsAccountCandidate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal sealed interface KgSmsSendOutcome {
    data class Sent(val maskedMobile: String, val cooldownUntil: Long) : KgSmsSendOutcome
    data class RiskControl(val message: String) : KgSmsSendOutcome
}

internal sealed interface KgSmsVerifyOutcome {
    data class Authorized(
        val userid: String,
        val token: String,
        val nickname: String,
        val dfid: String?,
        val extraFields: Map<String, String>,
    ) : KgSmsVerifyOutcome {
        override fun toString() = "Authorized(redacted)"
    }
    data class SelectAccount(val candidates: List<SmsAccountCandidate>) : KgSmsVerifyOutcome
    data class RiskControl(val message: String) : KgSmsVerifyOutcome
}

/**
 * 无状态酷狗短信登录协议封装（支持 KG 1005/20489 与 KL 3116/11440），不持久化任何凭据或手机号。
 */
internal class KgNativeSmsLogin(
    private val api: KgNativeApi = KgNativeLoginClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val tempKeyProvider: () -> String = { KgProtocolCrypto.randomTempKey() },
) {
    suspend fun sendCode(
        profile: KgProtocolProfile,
        device: KgDeviceContext,
        rawMobile: String,
        existingCooldown: Long = 0L,
    ): KgSmsSendOutcome {
        val mobile = rawMobile.trim()
        require(mobile.matches(MOBILE_REGEX)) { "请输入正确的 11 位手机号" }
        val body = buildJsonObject {
            put("businessid", 5)
            put("mobile", mobile)
            put("plat", 3)
        }.toString()
        val res = api.post(
            profile = profile,
            endpoint = KgAuthEndpoint.SMS_SEND,
            device = device,
            jsonBody = body,
            extraHeaders = mapOf("x-router" to "login.user.kugou.com"),
        )
        if (isRiskControl(res.body, res.ssaCode)) {
            return KgSmsSendOutcome.RiskControl("当前环境触发官方安全风控，请切换扫码登录")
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
        val cooldownUntil = maxOf(existingCooldown, clock() + COOLDOWN_MS)
        return KgSmsSendOutcome.Sent(maskMobile(mobile), cooldownUntil)
    }

    suspend fun verifyCode(
        profile: KgProtocolProfile,
        device: KgDeviceContext,
        rawMobile: String,
        rawCode: String,
        selectedUserid: String? = null,
    ): KgSmsVerifyOutcome {
        val mobile = rawMobile.trim()
        val code = rawCode.trim()
        require(mobile.matches(MOBILE_REGEX)) { "请输入正确的 11 位手机号" }
        require(code.matches(CODE_REGEX)) { "请输入有效的短信验证码" }
        if (selectedUserid != null) {
            require(selectedUserid.matches(UID_REGEX)) { "所选账号标识无效" }
        }

        val nowMs = clock()
        val tempKey = tempKeyProvider()
        val plainParams = buildJsonObject {
            put("mobile", mobile)
            put("code", code)
        }.toString()
        val encParams = KgProtocolCrypto.aesEncryptWithTempKey(plainParams, tempKey)
        val pkPlain = buildJsonObject {
            put("clienttime_ms", nowMs)
            put("key", tempKey)
        }.toString()
        val pkHex = KgProtocolCrypto.rsaEncryptNoPadding(profile, pkPlain).uppercase()

        val body = buildJsonObject {
            put("plat", 1)
            put("support_multi", 1)
            if (profile.isLite) {
                val mac = device.mac.orEmpty()
                val dev = device.dev.orEmpty()
                val t1 = KgProtocolCrypto.aesEncryptFixed(
                    "|$nowMs",
                    KgProtocolProfile.LITE_T1_KEY,
                    KgProtocolProfile.LITE_T1_IV,
                )
                val t2 = KgProtocolCrypto.aesEncryptFixed(
                    "${device.guid}|0f607264fc6318a92b9e13c65db7cd3c|$mac|$dev|$nowMs",
                    KgProtocolProfile.LITE_T2_KEY,
                    KgProtocolProfile.LITE_T2_IV,
                )
                put("t1", t1)
                put("t2", t2)
                put("dfid", device.dfid?.takeIf { it.isNotBlank() } ?: "-")
                put("gitversion", "5f0b7c4")
                if (dev.isNotBlank()) put("dev", dev)
            } else {
                put("t1", 0)
                put("t2", 0)
                put("t3", "MCwwLDAsMCwwLDAsMCwwLDA=")
            }
            put("clienttime_ms", nowMs)
            put("mobile", formatProtocolMobile(mobile))
            put("key", KgProtocolSigner.signParamsKey(profile, nowMs))
            put("pk", pkHex)
            put("params", encParams)
            if (!selectedUserid.isNullOrBlank()) put("userid", selectedUserid)
        }.toString()

        val res = api.post(
            profile = profile,
            endpoint = KgAuthEndpoint.SMS_LOGIN,
            device = device,
            jsonBody = body,
            extraHeaders = mapOf(
                "support-calm" to "1",
                "User-Agent" to "Android16-1070-11440-130-0-LOGIN-wifi",
            ),
        )
        if (isRiskControl(res.body, res.ssaCode)) {
            return KgSmsVerifyOutcome.RiskControl("当前环境触发官方安全风控，请切换扫码登录")
        }
        val errCode = intField(res.body, "error_code") ?: 0
        val rawData = runCatching { res.body["data"]?.jsonObject }.getOrNull()
        if (errCode == 34175) {
            val candidates = parseCandidates(rawData)
            if (candidates.isNotEmpty()) {
                return KgSmsVerifyOutcome.SelectAccount(candidates)
            }
            error("该手机号绑定了多个酷狗账号，请使用扫码登录")
        }
        val status = intField(res.body, "status") ?: 0
        if (status != 1 || errCode != 0 || rawData == null) {
            error("短信验证码错误或已失效，请重新验证")
        }
        val data = KgProtocolCrypto.mergeSecuParams(rawData, tempKey)
        val uid = textField(data, "userid").orEmpty()
        val token = textField(data, "token").orEmpty()
        if (!uid.matches(UID_REGEX) || !KgDeviceContext.validToken(token)) {
            error("登录响应缺少有效凭据")
        }
        val dfid = textField(data, "dfid")?.takeIf { KgDeviceContext.validDfid(it) }
        val nickname = textField(data, "nickname").orEmpty()
        val extras = LinkedHashMap<String, String>()
        listOf("vip_type", "vip_token", "t1").forEach { key ->
            (data[key] as? JsonPrimitive)?.contentOrNull?.let { extras[key] = it }
        }
        return KgSmsVerifyOutcome.Authorized(
            userid = uid,
            token = token,
            nickname = nickname,
            dfid = dfid,
            extraFields = extras,
        )
    }

    companion object {
        const val COOLDOWN_MS = 60_000L
        val MOBILE_REGEX = Regex("^1[3-9]\\d{9}$")
        val CODE_REGEX = Regex("^\\d{4,8}$")
        val UID_REGEX = Regex("^[1-9][0-9]{0,29}$")
        private val RISK_ERROR_CODES = setOf(20028, 20029, 20030)
        private val RISK_MSG_REGEX = Regex("滑块|安全验证|图形|验证码校验|风控")
        private val RATE_LIMIT_REGEX = Regex("频繁|稍后|60\\s*秒|上限|次数")

        fun maskMobile(mobile: String): String =
            if (mobile.length == 11) "${mobile.substring(0, 3)}****${mobile.substring(7)}" else "***"

        fun formatProtocolMobile(mobile: String): String =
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
    }
}
