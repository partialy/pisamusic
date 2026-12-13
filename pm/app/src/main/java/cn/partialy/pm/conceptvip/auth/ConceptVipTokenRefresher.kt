package cn.partialy.pm.conceptvip.auth

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.api.ConceptEndpoint
import cn.partialy.pm.conceptvip.api.ConceptVipAccountApi
import cn.partialy.pm.conceptvip.api.ConceptVipLiteCrypto
import cn.partialy.pm.conceptvip.api.ConceptVipProtocol
import cn.partialy.pm.conceptvip.api.DirectCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal sealed interface TokenRefreshOutcome {
    data class Refreshed(val account: ConceptVipAccount) : TokenRefreshOutcome {
        override fun toString() = "Refreshed(userid=${account.userid})"
    }
    data class Unchanged(val account: ConceptVipAccount) : TokenRefreshOutcome {
        override fun toString() = "Unchanged(userid=${account.userid})"
    }
    data class AuthExpired(val reason: String) : TokenRefreshOutcome
    data class TransientError(val reason: String) : TokenRefreshOutcome
    data class Conflict(val reason: String) : TokenRefreshOutcome
}

/**
 * 概念版（3116/11440）Token 续票引擎：
 * - 直连官方 HTTPS /v5/login_by_token
 * - 强制保留原 dfid / mid / uuid / KUGOU_API_*
 * - CAS 原子提交，防止与手动重登并发覆盖
 */
internal class ConceptVipTokenRefresher(
    private val accounts: ConceptVipAccountAccess,
    private val api: ConceptVipAccountApi,
    private val refreshStore: RefreshStateRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val tempKeyProvider: () -> String = { ConceptVipLiteCrypto.randomTempKey() },
) {
    private fun intField(obj: JsonObject, key: String): Int? =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun textField(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun isValidToken(value: String): Boolean =
        value.isNotBlank() && value !in INVALID_TOKENS && value.all { it.code in 32..126 && it != ';' }

    suspend fun refresh(userid: String): TokenRefreshOutcome {
        val snapshot = accounts.read().firstOrNull { it.userid == userid }
            ?: return TokenRefreshOutcome.Conflict("账号不存在")
        val guid = snapshot.extraCookieFields["KUGOU_API_GUID"]?.takeIf { it.isNotBlank() }
            ?: return TokenRefreshOutcome.Conflict("设备信息缺失，请重新登录")
        val mid = snapshot.extraCookieFields["KUGOU_API_MID"]?.takeIf { it.isNotBlank() }
            ?: snapshot.mid?.takeIf { it.isNotBlank() }
            ?: ConceptVipProtocol.deviceFromGuid(guid).mid
        val device = ConceptVipProtocol.deviceFromGuid(guid).copy(
            mid = mid,
            dfid = snapshot.dfid,
            dev = snapshot.extraCookieFields["KUGOU_API_DEV"],
        )

        val nowMs = clock()
        val tempKey = tempKeyProvider()
        val p3Plain = buildJsonObject {
            put("clienttime", nowMs / 1000L)
            put("token", snapshot.token)
        }.toString()
        val p3 = ConceptVipLiteCrypto.aesEncryptFixed(
            p3Plain,
            ConceptVipLiteCrypto.LITE_TOKEN_KEY,
            ConceptVipLiteCrypto.LITE_TOKEN_IV,
        )
        val encParams = ConceptVipLiteCrypto.aesEncryptWithTempKey("{}", tempKey)
        val pkPlain = buildJsonObject {
            put("clienttime_ms", nowMs)
            put("key", tempKey)
        }.toString()
        val pkHex = ConceptVipLiteCrypto.rsaEncryptNoPadding(pkPlain)
        val mac = snapshot.extraCookieFields["KUGOU_API_MAC"].orEmpty()
        val dev = device.dev.orEmpty()
        val oldT1 = snapshot.extraCookieFields["t1"].orEmpty()
        val t1 = ConceptVipLiteCrypto.aesEncryptFixed(
            if (oldT1.isNotBlank()) "$oldT1|$nowMs" else "|$nowMs",
            ConceptVipLiteCrypto.LITE_T1_KEY,
            ConceptVipLiteCrypto.LITE_T1_IV,
        )
        val t2 = ConceptVipLiteCrypto.aesEncryptFixed(
            "$guid|0f607264fc6318a92b9e13c65db7cd3c|$mac|$dev|$nowMs",
            ConceptVipLiteCrypto.LITE_T2_KEY,
            ConceptVipLiteCrypto.LITE_T2_IV,
        )
        val body = buildJsonObject {
            put("dfid", snapshot.dfid?.takeIf { it.isNotBlank() } ?: "-")
            put("p3", p3)
            put("plat", 1)
            put("t1", t1)
            put("t2", t2)
            put("t3", "MCwwLDAsMCwwLDAsMCwwLDA=")
            put("pk", pkHex)
            put("params", encParams)
            put("userid", snapshot.userid)
            put("clienttime_ms", nowMs)
            if (dev.isNotBlank()) put("dev", dev)
        }.toString()

        var postResult = try {
            api.post(
                endpoint = ConceptEndpoint.TOKEN_REFRESH,
                device = device,
                jsonBody = body,
                credential = DirectCredential(snapshot.userid, snapshot.token),
                extraHeaders = mapOf("x-router" to "login.user.kugou.com"),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            sleeper(1500L)
            try {
                api.post(
                    endpoint = ConceptEndpoint.TOKEN_REFRESH,
                    device = device,
                    jsonBody = body,
                    credential = DirectCredential(snapshot.userid, snapshot.token),
                    extraHeaders = mapOf("x-router" to "login.user.kugou.com"),
                )
            } catch (cancelled2: CancellationException) {
                throw cancelled2
            } catch (_: Exception) {
                refreshStore.recordTransientError(userid, clock())
                return TokenRefreshOutcome.TransientError("续票请求网络异常，已保留原凭据")
            }
        }

        val resp = postResult.body
        val status = intField(resp, "status") ?: 0
        val errCode = intField(resp, "error_code") ?: 0
        val errMsg = textField(resp, "error_msg") ?: textField(resp, "msg") ?: ""

        if (status != 1 || errCode != 0) {
            return if (errCode in AUTH_EXPIRED_CODES || (status == 0 && AUTH_EXPIRED_REGEX.containsMatchIn(errMsg))) {
                refreshStore.recordAuthExpired(userid, clock())
                TokenRefreshOutcome.AuthExpired("登录凭据已失效，请重新登录")
            } else {
                refreshStore.recordTransientError(userid, clock())
                TokenRefreshOutcome.TransientError("续票暂未成功，已保留原凭据")
            }
        }

        val rawData = runCatching { resp["data"]?.jsonObject }.getOrNull()
        if (rawData == null) {
            refreshStore.recordTransientError(userid, clock())
            return TokenRefreshOutcome.TransientError("续票响应缺少数据，已保留原凭据")
        }
        val data = ConceptVipLiteCrypto.mergeSecuParams(rawData, tempKey)
        val returnedUid = textField(data, "userid").orEmpty()
        val newToken = textField(data, "token").orEmpty()
        if (returnedUid != snapshot.userid || !isValidToken(newToken)) {
            refreshStore.recordTransientError(userid, clock())
            return TokenRefreshOutcome.TransientError("续票返回账号或凭据异常，已保留原凭据")
        }

        val updatedExtras = LinkedHashMap<String, String>(snapshot.extraCookieFields)
        listOf("t1", "vip_type", "vip_token").forEach { key ->
            val rawVal = (data[key] as? JsonPrimitive)?.contentOrNull
            if (rawVal != null && rawVal !in INVALID_TOKENS) {
                updatedExtras[key] = rawVal
            }
        }
        val updatedNickname = textField(data, "nickname")?.takeIf { it !in INVALID_TOKENS } ?: snapshot.nickname
        val candidate = snapshot.copy(
            token = newToken,
            nickname = updatedNickname,
            extraCookieFields = updatedExtras,
        )
        val committed = accounts.commit(candidate, snapshot.credentialRevision)
            ?: return TokenRefreshOutcome.Conflict("账号状态已变更，跳过本次续票写入")

        val unchanged = newToken == snapshot.token
        refreshStore.recordSuccess(userid, unchanged, clock())
        return if (unchanged) TokenRefreshOutcome.Unchanged(committed) else TokenRefreshOutcome.Refreshed(committed)
    }

    companion object {
        private val INVALID_TOKENS = setOf("null", "undefined")
        private val AUTH_EXPIRED_CODES = setOf(20001, 20017, 20018, 20019)
        private val AUTH_EXPIRED_REGEX = Regex("过期|失效|未登录|重新登录|token")
    }
}
