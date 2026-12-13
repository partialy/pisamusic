package cn.partialy.pm.conceptvip.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 概念会员官方直连领取协议（方案 A：1005/20489 标准版签名族）。
 * 与扫码登录 / V3 设备注册 / 萤火投稿（3116/11440）隔离，直连酷狗官方接口，不经过 Pisa Server。
 */
internal data class CheckinCred(
    val userid: String,
    val token: String,
    val dfid: String = "",
) {
    override fun toString() = "CheckinCred(userid=$userid, redacted)"
}

internal enum class CheckinSignType { ANDROID, REGISTER }

internal object ConceptVipCheckinProtocol {
    const val APPID = "1005"
    const val CLIENTVER = "20489"
    const val GATEWAY = "https://gateway.kugou.com"
    const val USERSERVICE = "https://userservice.kugou.com"
    const val KUGOU_VIP = "https://kugouvip.kugou.com"

    const val UA_DEFAULT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
    const val UA_LISTEN_SONG = "Android13-1070-10566-201-0-ReportPlaySongToServerProtocol-wifi"

    const val MIX_SONG_ID = 666075191L
    const val AD_ID = 12307537187L
    const val RECEIVE_VIP_SOURCE_ID = "90137"

    private const val ANDROID_SECRET = "OIlwieks28dk2k092lksi2UIkp"
    private const val REGISTER_SECRET = "1014"
    private const val RSA_PUBLIC_KEY_B64 =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5" +
            "HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXng" +
            "peIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB"

    private val ALLOWED_ORIGINS = setOf(GATEWAY, USERSERVICE, KUGOU_VIP)

    fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun signAndroid(params: Map<String, String>, data: String): String {
        val canonical = params.keys.sorted().joinToString("") { key -> "$key=${params[key]}" }
        return md5Hex(ANDROID_SECRET + canonical + data + ANDROID_SECRET)
    }

    fun signRegister(params: Map<String, String>): String {
        val canonical = params.values.sorted().joinToString("")
        return md5Hex(REGISTER_SECRET + canonical + REGISTER_SECRET)
    }

    fun rsaEncryptNoPadding(plain: String): String {
        val keyBytes = Base64.getDecoder().decode(RSA_PUBLIC_KEY_B64)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
        val input = plain.toByteArray(Charsets.UTF_8)
        require(input.size <= 128) { "RSA 明文超长" }
        val padded = ByteArray(128)
        System.arraycopy(input, 0, padded, 0, input.size)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        return cipher.doFinal(padded).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    data class Spec(
        val method: String,
        val baseUrl: String,
        val path: String,
        val extraParams: Map<String, String> = emptyMap(),
        val body: String? = null,
        val bodyMediaType: String = "application/json; charset=utf-8",
        val signType: CheckinSignType = CheckinSignType.ANDROID,
        val cred: CheckinCred,
        val headers: Map<String, String> = emptyMap(),
        val userAgent: String? = null,
    )

    fun buildRequest(spec: Spec, nowMillis: Long): Request {
        require(spec.baseUrl in ALLOWED_ORIGINS) { "不允许的请求域名" }
        val dfid = spec.cred.dfid.ifBlank { "-" }
        val md5Dfid = md5Hex(dfid)
        val mid = md5Dfid + md5Dfid.substring(0, 7)
        val uuid = md5Hex(dfid + mid)
        val clienttime = (nowMillis / 1000L).toString()

        val params = LinkedHashMap<String, String>()
        params["dfid"] = dfid
        params["mid"] = mid
        params["uuid"] = uuid
        params["appid"] = APPID
        params["clientver"] = CLIENTVER
        params["userid"] = spec.cred.userid.ifBlank { "0" }
        params["clienttime"] = clienttime
        if (spec.cred.token.isNotBlank()) params["token"] = spec.cred.token
        params.putAll(spec.extraParams)

        params["signature"] = when (spec.signType) {
            CheckinSignType.ANDROID -> signAndroid(params, spec.body ?: "")
            CheckinSignType.REGISTER -> signRegister(params)
        }

        val url = (spec.baseUrl + spec.path).toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()

        val builder = Request.Builder()
            .url(url)
            .header("dfid", dfid)
            .header("clienttime", clienttime)
            .header("mid", mid)
            .header("Cache-Control", "no-store")
            .header("Accept", "application/json")
            .header("User-Agent", spec.userAgent ?: UA_DEFAULT)
        spec.headers.forEach { (k, v) -> builder.header(k, v) }

        if (spec.method == "POST") {
            val mediaType = spec.bodyMediaType.toMediaType()
            builder.post((spec.body ?: "").toByteArray(Charsets.UTF_8).toRequestBody(mediaType))
        } else {
            builder.get()
        }
        return builder.build()
    }
}

internal interface ConceptVipCheckinGateway {
    suspend fun registerDev(cred: CheckinCred): JsonObject
    suspend fun getMyInfo(cred: CheckinCred): JsonObject
    suspend fun reportListenSong(cred: CheckinCred): JsonObject
    suspend fun adPlayReport(cred: CheckinCred): JsonObject
    suspend fun getUnionVip(cred: CheckinCred): JsonObject
    suspend fun receiveVipListenSong(cred: CheckinCred): JsonObject
    suspend fun upgradeVipReward(cred: CheckinCred): JsonObject
    suspend fun getMonthVipRecord(cred: CheckinCred, month: String? = null): JsonObject
}

internal class ConceptVipCheckinApi(
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val client: OkHttpClient = defaultClient(),
) : ConceptVipCheckinGateway {

    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun execute(spec: ConceptVipCheckinProtocol.Spec): JsonObject = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                return@withContext executeOnce(spec)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                lastError = e
                if (attempt < 2) sleeper(1000L * (1 shl attempt))
            }
        }
        throw lastError ?: IllegalStateException("官方接口请求失败")
    }

    private suspend fun executeOnce(spec: ConceptVipCheckinProtocol.Spec): JsonObject {
        val request = ConceptVipCheckinProtocol.buildRequest(spec, clock())
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(IllegalStateException("网络连接异常"))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val parsed = response.use { res ->
                            if (!res.isSuccessful) {
                                throw IllegalStateException("HTTP ${res.code}")
                            }
                            val body = res.body ?: return@use JsonObject(emptyMap())
                            val source = body.source()
                            val limit = 512L * 1024L
                            check(!source.request(limit + 1)) { "上游响应过大" }
                            val text = source.readUtf8().trim()
                            if (text.isEmpty()) JsonObject(emptyMap()) else json.parseToJsonElement(text).jsonObject
                        }
                        if (continuation.isActive) continuation.resume(parsed)
                    } catch (e: Exception) {
                        if (continuation.isActive) {
                            val msg = if (e is IllegalStateException && e.message?.startsWith("HTTP ") == true) {
                                e.message!!
                            } else {
                                "官方接口响应解析异常"
                            }
                            continuation.resumeWithException(IllegalStateException(msg))
                        }
                    }
                }
            })
        }
    }

    override suspend fun registerDev(cred: CheckinCred): JsonObject {
        val dataMap = """{"mid":"","uuid":"","appid":"1014","userid":"0"}"""
        return execute(
            ConceptVipCheckinProtocol.Spec(
                method = "POST",
                baseUrl = ConceptVipCheckinProtocol.USERSERVICE,
                path = "/risk/v1/r_register_dev",
                extraParams = mapOf(
                    "mid" to "",
                    "uuid" to "",
                    "appid" to "1014",
                    "userid" to "0",
                    "p.token" to "",
                    "platid" to "4",
                ),
                body = Base64.getEncoder().encodeToString(dataMap.toByteArray(Charsets.UTF_8)),
                signType = CheckinSignType.REGISTER,
                cred = cred,
            )
        )
    }

    override suspend fun getMyInfo(cred: CheckinCred): JsonObject {
        val nowSec = clock() / 1000L
        val pPlain = buildJsonObject {
            put("token", cred.token)
            put("clienttime", nowSec)
        }.toString()
        val body = buildJsonObject {
            put("visit_time", nowSec)
            put("usertype", 1)
            put("p", ConceptVipCheckinProtocol.rsaEncryptNoPadding(pPlain).uppercase())
            put("userid", cred.userid.toLongOrNull() ?: 0L)
        }.toString()
        return execute(
            ConceptVipCheckinProtocol.Spec(
                method = "POST",
                baseUrl = ConceptVipCheckinProtocol.GATEWAY,
                path = "/v3/get_my_info",
                extraParams = mapOf("plat" to "1"),
                body = body,
                signType = CheckinSignType.ANDROID,
                cred = cred,
                headers = mapOf("x-router" to "usercenter.kugou.com"),
            )
        )
    }

    override suspend fun reportListenSong(cred: CheckinCred): JsonObject {
        val body = buildJsonObject {
            put("mixsongid", ConceptVipCheckinProtocol.MIX_SONG_ID)
        }.toString()
        return execute(
            ConceptVipCheckinProtocol.Spec(
                method = "POST",
                baseUrl = ConceptVipCheckinProtocol.GATEWAY,
                path = "/youth/v2/report/listen_song",
                extraParams = mapOf("clientver" to "10566"),
                body = body,
                signType = CheckinSignType.ANDROID,
                cred = cred,
                userAgent = ConceptVipCheckinProtocol.UA_LISTEN_SONG,
            )
        )
    }

    override suspend fun adPlayReport(cred: CheckinCred): JsonObject {
        val now = clock()
        val body = buildJsonObject {
            put("ad_id", ConceptVipCheckinProtocol.AD_ID)
            put("play_end", now)
            put("play_start", now - 30_000L)
        }.toString()
        return execute(
            ConceptVipCheckinProtocol.Spec(
                method = "POST",
                baseUrl = ConceptVipCheckinProtocol.GATEWAY,
                path = "/youth/v1/ad/play_report",
                body = body,
                signType = CheckinSignType.ANDROID,
                cred = cred,
            )
        )
    }

    override suspend fun getUnionVip(cred: CheckinCred): JsonObject = execute(
        ConceptVipCheckinProtocol.Spec(
            method = "GET",
            baseUrl = ConceptVipCheckinProtocol.KUGOU_VIP,
            path = "/v1/get_union_vip",
            extraParams = mapOf("busi_type" to "concept"),
            signType = CheckinSignType.ANDROID,
            cred = cred,
        )
    )

    override suspend fun receiveVipListenSong(cred: CheckinCred): JsonObject = execute(
        ConceptVipCheckinProtocol.Spec(
            method = "POST",
            baseUrl = ConceptVipCheckinProtocol.GATEWAY,
            path = "/youth/v1/recharge/receive_vip_listen_song",
            extraParams = mapOf("source_id" to ConceptVipCheckinProtocol.RECEIVE_VIP_SOURCE_ID),
            signType = CheckinSignType.ANDROID,
            cred = cred,
        )
    )

    override suspend fun upgradeVipReward(cred: CheckinCred): JsonObject = execute(
        ConceptVipCheckinProtocol.Spec(
            method = "POST",
            baseUrl = ConceptVipCheckinProtocol.GATEWAY,
            path = "/youth/v1/listen_song/upgrade_vip_reward",
            extraParams = mapOf(
                "kugouid" to cred.userid,
                "ad_type" to "1",
            ),
            signType = CheckinSignType.ANDROID,
            cred = cred,
        )
    )

    override suspend fun getMonthVipRecord(cred: CheckinCred, month: String?): JsonObject = execute(
        ConceptVipCheckinProtocol.Spec(
            method = "GET",
            baseUrl = ConceptVipCheckinProtocol.GATEWAY,
            path = "/youth/v1/activity/get_month_vip_record",
            extraParams = if (month != null) mapOf("month" to month) else emptyMap(),
            signType = CheckinSignType.ANDROID,
            cred = cred,
        )
    )

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
