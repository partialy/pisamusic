package cn.partialy.pm.network.nativeapi.kg

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder
import java.util.UUID

internal data class KgQrStartResult(
    val qrKey: String,
    val qrUrl: String,
    val device: KgDeviceContext,
    val expiresAt: Long,
)

internal sealed interface KgQrPollOutcome {
    data class Pending(val state: String) : KgQrPollOutcome
    data class Authorized(
        val userid: String,
        val token: String,
        val nickname: String,
        val dfid: String?,
        val extraFields: Map<String, String>,
    ) : KgQrPollOutcome {
        override fun toString() = "Authorized(redacted)"
    }
}

/**
 * 无状态酷狗扫码登录协议封装（支持 KG / KL），不依赖业务账号库。
 */
internal class KgNativeQrLogin(
    private val api: KgNativeApi = KgNativeLoginClient(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun create(
        profile: KgProtocolProfile,
        device: KgDeviceContext = KgDeviceContext.fromGuid(UUID.randomUUID().toString()),
        ttlMs: Long = DEFAULT_TTL_MS,
    ): KgQrStartResult {
        val raw = api.get(profile, KgAuthEndpoint.QR_KEY, device)
        val key = parseQrKey(raw)
        val url = "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=" + URLEncoder.encode(key, "UTF-8")
        return KgQrStartResult(
            qrKey = key,
            qrUrl = url,
            device = device,
            expiresAt = clock() + ttlMs,
        )
    }

    suspend fun poll(
        profile: KgProtocolProfile,
        device: KgDeviceContext,
        qrKey: String,
    ): KgQrPollOutcome {
        val raw = api.get(profile, KgAuthEndpoint.QR_POLL, device, qrKey = qrKey)
        return parseQrPoll(raw)
    }

    companion object {
        const val DEFAULT_TTL_MS = 120_000L

        private fun primitive(value: JsonElement?) = value as? JsonPrimitive
        private fun int(value: JsonElement?) = primitive(value)?.contentOrNull?.toIntOrNull()
        private fun text(value: JsonElement?) = primitive(value)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun data(raw: JsonObject): JsonObject? {
            if (int(raw["status"]) != 1 || (raw["error_code"] != null && raw["error_code"] != JsonNull && int(raw["error_code"]) != 0)) {
                return null
            }
            return raw["data"] as? JsonObject
        }

        fun parseQrKey(raw: JsonObject): String {
            val key = text(data(raw)?.get("qrcode"))
            require(!key.isNullOrEmpty() && key.length <= 1024 && key.none { it.code <= 32 || it.code == 127 }) {
                "上游登录二维码无效"
            }
            return key
        }

        fun parseQrPoll(raw: JsonObject): KgQrPollOutcome {
            val data = data(raw) ?: return KgQrPollOutcome.Pending("unknown")
            return when (int(data["status"])) {
                0 -> KgQrPollOutcome.Pending("expired")
                1 -> KgQrPollOutcome.Pending("waiting")
                2 -> KgQrPollOutcome.Pending("confirming")
                4 -> {
                    val uid = primitive(data["userid"])?.contentOrNull.orEmpty()
                    val token = text(data["token"])
                    if (!uid.matches(Regex("[1-9][0-9]{0,29}")) || !KgDeviceContext.validToken(token)) {
                        return KgQrPollOutcome.Pending("unknown")
                    }
                    val dfid = text(data["dfid"])?.takeIf { KgDeviceContext.validDfid(it) }
                    val extras = listOf("vip_type", "vip_token", "t1").mapNotNull { key ->
                        val value = primitive(data[key])?.contentOrNull
                        if (value != null) key to value else null
                    }.toMap()
                    KgQrPollOutcome.Authorized(
                        userid = uid,
                        token = requireNotNull(token),
                        nickname = text(data["nickname"]).orEmpty(),
                        dfid = dfid,
                        extraFields = extras,
                    )
                }
                else -> KgQrPollOutcome.Pending("unknown")
            }
        }
    }
}
