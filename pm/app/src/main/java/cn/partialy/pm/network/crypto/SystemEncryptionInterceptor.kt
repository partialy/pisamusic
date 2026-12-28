package cn.partialy.pm.network.crypto

import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 仅作用于自有后端（SystemApiService、H5 代理、原生反馈及投稿提交链路）：
 *
 * - 请求方向（V2）：
 *   1. 通过 Native(.so) 生成 128 位随机 hex `x-pm-random` 和 32 位 `x-pm-nonce`；
 *   2. 使用经服务端响应头校准后的毫秒时间戳 `x-pm-ts`；
 *   3. 若存在非空 JSON body，则包装 `{ts, nonce, p:<原 body>}` 并由 Native 层 AES-128-GCM（绑定 AAD）加密；
 *   4. 对 METHOD / ENCODED_PATH / SORTED_ENCODED_QUERY / BODY_HASH / TS / NONCE / PLATFORM 全请求签名写入 `x-pm-sign`。
 * - 响应方向：读取 `x-pm-server-time` 校准本地时钟偏移；若响应体为加密信封，交由 Native 层解密还原明文 JSON。
 */
@Singleton
class SystemEncryptionInterceptor internal constructor(
    private val engine: SystemCryptoEngine,
    private val clockMs: () -> Long,
) : Interceptor {

    @Inject
    constructor() : this(NativeCryptoBridge, System::currentTimeMillis)

    private val serverClockOffsetMs = AtomicLong(0L)

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val method = original.method.uppercase()
        val encodedPath = original.url.encodedPath.ifEmpty { "/" }
        val sortedEncodedQuery = canonicalizeEncodedQuery(original.url.encodedQuery)
        val reqRandom = engine.randomHex(EncryptionConstants.RANDOM_BYTES)
        val nonce = engine.randomHex(EncryptionConstants.NONCE_BYTES)
        val ts = clockMs() + serverClockOffsetMs.get()

        val builder = original.newBuilder()
        val bodyHashHex = rewriteRequestBody(original, method, encodedPath, reqRandom, ts, nonce, builder)
        val sign = engine.signRequest(
            method = method,
            encodedPath = encodedPath,
            sortedEncodedQuery = sortedEncodedQuery,
            bodyHashHex = bodyHashHex,
            ts = ts,
            nonce = nonce,
            randomHex = reqRandom,
        )

        builder
            .header(EncryptionConstants.HEADER_VER, EncryptionConstants.ENC_VER)
            .header(EncryptionConstants.HEADER_PLATFORM, EncryptionConstants.PLATFORM_ANDROID)
            .header(EncryptionConstants.HEADER_RANDOM, reqRandom)
            .header(EncryptionConstants.HEADER_TS, ts.toString())
            .header(EncryptionConstants.HEADER_NONCE, nonce)
            .header(EncryptionConstants.HEADER_SIGN, sign)

        val response = chain.proceed(builder.build())
        updateClockOffset(response)
        return rewriteResponseBody(response)
    }

    private fun rewriteRequestBody(
        original: Request,
        method: String,
        encodedPath: String,
        reqRandom: String,
        ts: Long,
        nonce: String,
        builder: Request.Builder,
    ): String {
        val body = original.body ?: return EncryptionConstants.EMPTY_SHA256_HEX
        if (method == "GET" || method == "HEAD" || !isJsonBody(body)) {
            return EncryptionConstants.EMPTY_SHA256_HEX
        }

        val plain = readBodyAsString(body)
        if (plain.isBlank()) {
            return EncryptionConstants.EMPTY_SHA256_HEX
        }

        val payload = buildString {
            append("{\"ts\":").append(ts)
            append(",\"nonce\":\"").append(nonce).append("\"")
            append(",\"p\":").append(plain)
            append('}')
        }
        val encData = engine.encryptRequest(
            randomHex = reqRandom,
            method = method,
            encodedPath = encodedPath,
            ts = ts,
            nonce = nonce,
            plainUtf8 = payload.toByteArray(StandardCharsets.UTF_8),
        )
        val envelope = JsonObject().apply {
            addProperty("isEnc", true)
            addProperty("encData", encData)
        }.toString()
        builder.method(original.method, envelope.toRequestBody(JSON_MEDIA_TYPE))
        return engine.sha256Hex(encData.toByteArray(StandardCharsets.UTF_8))
    }

    private fun updateClockOffset(response: Response) {
        val raw = response.header(EncryptionConstants.HEADER_SERVER_TIME)?.trim() ?: return
        val serverTime = raw.toLongOrNull() ?: return
        if (serverTime <= 0L) return
        serverClockOffsetMs.set(serverTime - clockMs())
    }

    private fun rewriteResponseBody(response: Response): Response {
        val body = response.body ?: return response
        val contentType = body.contentType()
        if (contentType != null && !contentType.toString().contains("json", ignoreCase = true)) {
            return response
        }

        val raw = try {
            body.string()
        } catch (e: Exception) {
            Log.w(TAG, "read response body failed", e)
            return response
        }

        if (raw.isEmpty()) {
            return response.newBuilder()
                .body(raw.toResponseBody(contentType))
                .build()
        }

        val parsed = try {
            val element = JsonParser.parseString(raw)
            if (element.isJsonObject) element.asJsonObject else return response.newBuilder()
                .body(raw.toResponseBody(contentType))
                .build()
        } catch (_: Exception) {
            return response.newBuilder()
                .body(raw.toResponseBody(contentType))
                .build()
        }

        val isEncElement = parsed.get("isEnc")
        val isEnc = isEncElement != null && isEncElement.isJsonPrimitive &&
            isEncElement.asJsonPrimitive.isBoolean && isEncElement.asBoolean
        if (!isEnc) {
            return response.newBuilder()
                .body(raw.toResponseBody(contentType))
                .build()
        }

        val encDataElement = parsed.get("encData")
        val encData = if (encDataElement != null && encDataElement.isJsonPrimitive && encDataElement.asJsonPrimitive.isString) {
            encDataElement.asString
        } else {
            ""
        }
        val respKey = response.header(EncryptionConstants.HEADER_RANDOM)
        if (encData.isEmpty() || respKey.isNullOrEmpty()) {
            Log.w(TAG, "encrypted response missing encData / x-pm-random header")
            return response.newBuilder()
                .body(raw.toResponseBody(contentType))
                .build()
        }

        val plain = try {
            String(engine.decryptResponse(respKey, encData), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "decrypt response failed", e)
            return response.newBuilder()
                .body(raw.toResponseBody(contentType))
                .build()
        }

        return response.newBuilder()
            .body(plain.toResponseBody(JSON_MEDIA_TYPE))
            .build()
    }

    private fun isJsonBody(body: RequestBody): Boolean {
        val ct = body.contentType()?.toString() ?: return false
        return ct.contains("json", ignoreCase = true)
    }

    private fun readBodyAsString(body: RequestBody): String {
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    internal companion object {
        private const val TAG = "SystemEncInterceptor"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun canonicalizeEncodedQuery(rawQuery: String?): String {
            if (rawQuery.isNullOrEmpty()) return ""
            val parts = rawQuery.split('&').filter { it.isNotEmpty() }
            if (parts.isEmpty()) return ""
            return parts.sorted().joinToString("&")
        }
    }
}
