package cn.partialy.pm.network.nativeapi.kg

import cn.partialy.pm.network.nativeapi.auth.NativeAuthJsonReply
import cn.partialy.pm.network.nativeapi.auth.NativeAuthTransport
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal data class KgCredential(
    val userid: String,
    val token: String,
) {
    override fun toString() = "KgCredential(redacted)"
}

internal enum class KgAuthEndpoint(val origin: String, val path: String, val web: Boolean) {
    QR_KEY("https://login-user.kugou.com", "/v2/qrcode", true),
    QR_POLL("https://login-user.kugou.com", "/v2/get_userinfo_qrcode", true),
    UNION_VIP("https://kugouvip.kugou.com", "/v1/get_union_vip", false),
    HISTORY("https://gateway.kugou.com", "/youth/v1/activity/get_month_vip_record", false),
    SMS_SEND("https://gateway.kugou.com", "/v7/send_mobile_code", false),
    SMS_LOGIN("https://loginserviceretry.kugou.com", "/v7/login_by_verifycode", false),
    TOKEN_REFRESH("https://gateway.kugou.com", "/v5/login_by_token", false),
    REGISTER_DEV("https://userservice.kugou.com", "/risk/v3/r_register_dev", false),
}

internal interface KgNativeApi {
    suspend fun get(
        profile: KgProtocolProfile,
        endpoint: KgAuthEndpoint,
        device: KgDeviceContext,
        qrKey: String? = null,
        credential: KgCredential? = null,
    ): JsonObject

    suspend fun post(
        profile: KgProtocolProfile,
        endpoint: KgAuthEndpoint,
        device: KgDeviceContext,
        jsonBody: String,
        credential: KgCredential? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): NativeAuthJsonReply

    suspend fun registerDevice(
        profile: KgProtocolProfile,
        device: KgDeviceContext,
        credential: KgCredential,
        encryptedFactsBase64: String,
        pHex: String,
    ): ByteArray
}

/**
 * 酷狗标准版 / 概念版统一官方直连请求构造与执行客户端。
 */
internal class KgNativeLoginClient(
    private val transport: NativeAuthTransport = NativeAuthTransport(),
    private val clock: () -> Long = System::currentTimeMillis,
) : KgNativeApi {

    override suspend fun get(
        profile: KgProtocolProfile,
        endpoint: KgAuthEndpoint,
        device: KgDeviceContext,
        qrKey: String?,
        credential: KgCredential?,
    ): JsonObject {
        val request = buildGetRequest(profile, endpoint, device, clock(), qrKey, credential)
        return transport.executeJson(request).body
    }

    override suspend fun post(
        profile: KgProtocolProfile,
        endpoint: KgAuthEndpoint,
        device: KgDeviceContext,
        jsonBody: String,
        credential: KgCredential?,
        extraHeaders: Map<String, String>,
    ): NativeAuthJsonReply {
        val request = buildPostRequest(profile, endpoint, device, clock(), jsonBody, credential, extraHeaders)
        return transport.executeJson(request)
    }

    override suspend fun registerDevice(
        profile: KgProtocolProfile,
        device: KgDeviceContext,
        credential: KgCredential,
        encryptedFactsBase64: String,
        pHex: String,
    ): ByteArray {
        val request = buildRegisterDeviceRequest(profile, device, clock(), credential, encryptedFactsBase64, pHex)
        return transport.executeBinary(request)
    }

    companion object {
        fun buildGetRequest(
            profile: KgProtocolProfile,
            endpoint: KgAuthEndpoint,
            device: KgDeviceContext,
            now: Long,
            qrKey: String? = null,
            credential: KgCredential? = null,
        ): Request {
            val time = (now / 1000).toString()
            val dfid = device.dfid?.takeIf { it.isNotBlank() } ?: "-"
            val params = linkedMapOf(
                "dfid" to dfid,
                "mid" to device.mid,
                "uuid" to "-",
                "appid" to profile.appid,
                "clientver" to profile.clientver,
                "clienttime" to time,
            )
            when (endpoint) {
                KgAuthEndpoint.QR_KEY -> params.putAll(
                    mapOf(
                        "appid" to "1001",
                        "type" to "1",
                        "plat" to "4",
                        "srcappid" to profile.srcappid,
                        "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=${profile.appid}&",
                    ),
                )
                KgAuthEndpoint.QR_POLL -> {
                    require(!qrKey.isNullOrBlank()) { "登录会话无效" }
                    params.putAll(
                        mapOf(
                            "plat" to "4",
                            "srcappid" to profile.srcappid,
                            "qrcode" to qrKey,
                        ),
                    )
                    device.dev?.let { params["dev"] = it }
                }
                KgAuthEndpoint.UNION_VIP -> {
                    requireNotNull(credential) { "账号未登录" }
                    params.putAll(
                        mapOf(
                            "userid" to credential.userid,
                            "token" to credential.token,
                            "busi_type" to if (profile.isLite) "concept" else "main",
                        ),
                    )
                }
                KgAuthEndpoint.HISTORY -> {
                    requireNotNull(credential) { "账号未登录" }
                    require(!device.dfid.isNullOrBlank()) { "请先绑定设备" }
                    params.putAll(
                        mapOf(
                            "userid" to credential.userid,
                            "token" to credential.token,
                            "latest_limit" to "100",
                        ),
                    )
                }
                else -> error("POST 端点不支持 GET 请求")
            }
            params["signature"] = if (endpoint.web) {
                KgProtocolSigner.signWeb(params)
            } else {
                KgProtocolSigner.signAndroid(profile, params)
            }
            val url = (endpoint.origin + endpoint.path).toHttpUrl().newBuilder().apply {
                params.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            return Request.Builder()
                .url(url)
                .get()
                .header("dfid", dfid)
                .header("mid", device.mid)
                .header("clienttime", time)
                .header("Cache-Control", "no-store")
                .header("Accept", "application/json")
                .build()
        }

        fun buildPostRequest(
            profile: KgProtocolProfile,
            endpoint: KgAuthEndpoint,
            device: KgDeviceContext,
            now: Long,
            jsonBody: String,
            credential: KgCredential? = null,
            extraHeaders: Map<String, String> = emptyMap(),
        ): Request {
            require(!endpoint.web && endpoint != KgAuthEndpoint.REGISTER_DEV) { "不支持的 POST 端点" }
            val time = (now / 1000).toString()
            val dfid = device.dfid?.takeIf { it.isNotBlank() } ?: "-"
            val params = linkedMapOf(
                "dfid" to dfid,
                "mid" to device.mid,
                "uuid" to "-",
                "appid" to profile.appid,
                "clientver" to profile.clientver,
                "clienttime" to time,
            )
            if (credential != null) {
                params["userid"] = credential.userid
                params["token"] = credential.token
            }
            params["signature"] = KgProtocolSigner.signAndroid(profile, params, jsonBody.toByteArray(Charsets.UTF_8))
            val url = (endpoint.origin + endpoint.path).toHttpUrl().newBuilder().apply {
                params.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            val builder = Request.Builder()
                .url(url)
                .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("dfid", dfid)
                .header("mid", device.mid)
                .header("clienttime", time)
                .header("kg-rc", "1")
                .header("kg-thash", "5d816a0")
                .header("kg-rec", "1")
                .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
                .header("Cache-Control", "no-store")
                .header("Accept", "application/json")
            extraHeaders.forEach { (k, v) -> builder.header(k, v) }
            return builder.build()
        }

        fun buildRegisterDeviceRequest(
            profile: KgProtocolProfile,
            device: KgDeviceContext,
            now: Long,
            credential: KgCredential,
            encryptedFactsBase64: String,
            pHex: String,
        ): Request {
            val time = (now / 1000).toString()
            val params = linkedMapOf(
                "dfid" to "-",
                "mid" to device.mid,
                "uuid" to "-",
                "appid" to profile.appid,
                "clientver" to profile.clientver,
                "clienttime" to time,
                "userid" to credential.userid,
                "token" to credential.token,
                "part" to "1",
                "platid" to "1",
                "p" to pHex,
            )
            params["signature"] = KgProtocolSigner.signAndroid(
                profile,
                params,
                encryptedFactsBase64.toByteArray(Charsets.UTF_8),
            )
            val url = (KgAuthEndpoint.REGISTER_DEV.origin + KgAuthEndpoint.REGISTER_DEV.path)
                .toHttpUrl()
                .newBuilder()
                .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
                .build()
            return Request.Builder()
                .url(url)
                .post(encryptedFactsBase64.toRequestBody("application/octet-stream".toMediaType()))
                .header("dfid", "-")
                .header("mid", device.mid)
                .header("clienttime", time)
                .header("Cache-Control", "no-store")
                .build()
        }
    }
}
