package cn.partialy.pm.conceptvip.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** HTTPS-only allowlisted account requests. Independent implementation based on MIT KG upstream. */
internal data class DirectDevice(val guid: String, val mid: String, val dfid: String? = null, val dev: String? = null)
internal data class DirectCredential(val userid: String, val token: String) {
    override fun toString() = "DirectCredential(redacted)"
}
internal data class DirectPostResult(val body: JsonObject, val ssaCode: String? = null) {
    override fun toString() = "DirectPostResult(ssaCode=${ssaCode != null})"
}
internal enum class ConceptEndpoint(val origin: String, val path: String, val web: Boolean) {
    QR_KEY("https://login-user.kugou.com", "/v2/qrcode", true),
    QR_POLL("https://login-user.kugou.com", "/v2/get_userinfo_qrcode", true),
    UNION_VIP("https://kugouvip.kugou.com", "/v1/get_union_vip", false),
    HISTORY("https://gateway.kugou.com", "/youth/v1/activity/get_month_vip_record", false),
    SMS_SEND("https://gateway.kugou.com", "/v7/send_mobile_code", false),
    SMS_LOGIN("https://loginserviceretry.kugou.com", "/v7/login_by_verifycode", false),
    TOKEN_REFRESH("https://gateway.kugou.com", "/v5/login_by_token", false),
}

internal object ConceptVipProtocol {
    private const val APPID = "3116"
    private const val CLIENT_VERSION = "11440"
    private const val SRC_APPID = "2919"
    private fun md5Bytes(value: String) = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
    private fun md5(value: String) = md5Bytes(value).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun deviceFromGuid(guid: String) = DirectDevice(guid, BigInteger(1, md5Bytes(guid)).toString())
    fun request(endpoint: ConceptEndpoint, device: DirectDevice, now: Long, qrKey: String? = null, credential: DirectCredential? = null): Request {
        val time = (now / 1000).toString()
        val params = linkedMapOf(
            "dfid" to (device.dfid ?: "-"), "mid" to device.mid, "uuid" to "-",
            "appid" to APPID, "clientver" to CLIENT_VERSION, "clienttime" to time,
        )
        when (endpoint) {
            ConceptEndpoint.QR_KEY -> params.putAll(mapOf(
                "appid" to "1001", "type" to "1", "plat" to "4", "srcappid" to SRC_APPID,
                "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=$APPID&",
            ))
            ConceptEndpoint.QR_POLL -> {
                require(!qrKey.isNullOrBlank()) { "登录会话无效" }
                params.putAll(mapOf("plat" to "4", "srcappid" to SRC_APPID, "qrcode" to qrKey))
                device.dev?.let { params["dev"] = it }
            }
            ConceptEndpoint.UNION_VIP -> {
                requireNotNull(credential) { "账号未登录" }
                params.putAll(mapOf("userid" to credential.userid, "token" to credential.token, "busi_type" to "concept"))
            }
            ConceptEndpoint.HISTORY -> {
                requireNotNull(credential) { "账号未登录" }
                require(!device.dfid.isNullOrBlank()) { "请先绑定设备" }
                params.putAll(mapOf("userid" to credential.userid, "token" to credential.token, "latest_limit" to "100"))
            }
            ConceptEndpoint.SMS_SEND, ConceptEndpoint.SMS_LOGIN, ConceptEndpoint.TOKEN_REFRESH -> {
                error("POST endpoint requires postRequest()")
            }
        }
        val salt = if (endpoint.web) "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt" else "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val canonical = params.toSortedMap().entries.joinToString("") { (key, value) -> "$key=$value" }
        params["signature"] = md5(salt + canonical + salt)
        val url = (endpoint.origin + endpoint.path).toHttpUrl().newBuilder().apply {
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        return Request.Builder().url(url).get()
            .header("dfid", params.getValue("dfid")).header("mid", device.mid)
            .header("clienttime", time).header("Cache-Control", "no-store")
            .header("Accept", "application/json").build()
    }

    fun postRequest(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        now: Long,
        jsonBody: String,
        credential: DirectCredential? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request {
        require(!endpoint.web) { "不支持的 POST 端点" }
        val time = (now / 1000).toString()
        val dfid = device.dfid?.takeIf { it.isNotBlank() } ?: "-"
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to device.mid,
            "uuid" to "-",
            "appid" to APPID,
            "clientver" to CLIENT_VERSION,
            "clienttime" to time,
        )
        if (credential != null) {
            params["userid"] = credential.userid
            params["token"] = credential.token
        }
        val salt = ConceptVipLiteCrypto.ANDROID_SALT
        val canonical = params.toSortedMap().entries.joinToString("") { (key, value) -> "$key=$value" }
        params["signature"] = md5(salt + canonical + jsonBody + salt)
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
}

internal interface ConceptVipAccountApi {
    suspend fun get(endpoint: ConceptEndpoint, device: DirectDevice, qrKey: String? = null, credential: DirectCredential? = null): JsonObject
    suspend fun post(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        jsonBody: String,
        credential: DirectCredential? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): DirectPostResult = error("POST 未实现")
}

internal class ConceptVipDirectClient(private val clock: () -> Long = System::currentTimeMillis) : ConceptVipAccountApi {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
    override suspend fun get(endpoint: ConceptEndpoint, device: DirectDevice, qrKey: String?, credential: DirectCredential?): JsonObject =
        execute(ConceptVipProtocol.request(endpoint, device, clock(), qrKey, credential)).body

    override suspend fun post(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        jsonBody: String,
        credential: DirectCredential?,
        extraHeaders: Map<String, String>,
    ): DirectPostResult =
        execute(ConceptVipProtocol.postRequest(endpoint, device, clock(), jsonBody, credential, extraHeaders))

    private suspend fun execute(request: Request): DirectPostResult =
        withContext(Dispatchers.IO) {
            try {
                suspendCancellableCoroutine { continuation ->
                    val call = client.newCall(request)
                    continuation.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(IllegalStateException("概念版接口请求失败"))
                        }
                        override fun onResponse(call: Call, response: Response) {
                            try {
                                val result = response.use { res ->
                                    check(res.isSuccessful)
                                    val ssaCode = res.header("ssa-code")?.takeIf { it.isNotBlank() }
                                    val source = requireNotNull(res.body).source()
                                    val limit = 512L * 1024L
                                    check(!source.request(limit + 1)) { "上游响应过大" }
                                    DirectPostResult(Json.parseToJsonElement(source.readUtf8()) as JsonObject, ssaCode)
                                }
                                if (continuation.isActive) continuation.resume(result)
                            } catch (_: Exception) {
                                if (continuation.isActive) continuation.resumeWithException(IllegalStateException("概念版接口响应异常"))
                            }
                        }
                    })
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error("概念版接口请求失败，请稍后重试") }
        }
}
