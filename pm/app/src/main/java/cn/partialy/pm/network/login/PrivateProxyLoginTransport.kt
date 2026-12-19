package cn.partialy.pm.network.login

import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.gateway.GatewaySigner
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

enum class ProxyLoginSource(val id: String) {
    WY("wy"),
    QQ("qq");

    companion object {
        fun fromId(raw: String): ProxyLoginSource? = entries.firstOrNull { it.id == raw }
    }
}

data class ProxyEndpointSnapshot(
    val source: ProxyLoginSource,
    val baseUrl: String,
    val asValue: String,
    val secret: String,
)

data class ProxyResponse(
    val status: Int,
    val body: JSONObject,
    val setCookies: List<String>,
)

class ProxyLoginTransportException(
    val stage: String,
    val reason: String,
    val httpStatus: Int? = null,
) : IOException("代理登录请求失败（$stage）：$reason${httpStatus?.let { "（HTTP $it）" } ?: ""}")

class SessionCookieJar {
    private val entries = linkedMapOf<String, String>()

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun get(name: String): String? = entries[name]

    @Synchronized
    fun has(name: String): Boolean = entries.containsKey(name)

    @Synchronized
    fun set(name: String, value: String) {
        if (!COOKIE_NAME_RE.matches(name) || INVALID_COOKIE_VALUE_RE.containsMatchIn(value)) return
        entries[name] = value
    }

    @Synchronized
    fun delete(name: String) {
        entries.remove(name)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun snapshot(): Map<String, String> = LinkedHashMap(entries)

    @Synchronized
    fun restore(snap: Map<String, String>) {
        entries.clear()
        entries.putAll(snap)
    }

    @Synchronized
    fun toHeader(): String = entries.entries.joinToString("; ") { "${it.key}=${it.value}" }

    @Synchronized
    fun applySetCookies(lines: List<String>, keepEmpty: Boolean = false) {
        for (line in lines) {
            val parts = line.split(";")
            val first = parts.firstOrNull() ?: continue
            val at = first.indexOf('=')
            if (at < 1) continue
            val name = first.substring(0, at).trim()
            val value = first.substring(at + 1).trim()
            if (!COOKIE_NAME_RE.matches(name) || INVALID_COOKIE_VALUE_RE.containsMatchIn(value)) continue
            val maxAge = parts.drop(1)
                .firstOrNull { it.trim().startsWith("max-age=", ignoreCase = true) }
                ?.substringAfter('=')
                ?.trim()
                ?.toLongOrNull()
            val expired = maxAge != null && maxAge <= 0L
            if (expired || (!keepEmpty && value.isEmpty())) {
                entries.remove(name)
            } else {
                entries[name] = value
            }
        }
    }

    companion object {
        private val COOKIE_NAME_RE = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
        private val INVALID_COOKIE_VALUE_RE = Regex("[;\\x00-\\x20\\x7f-\\uffff]")
    }
}

@Singleton
class PrivateProxyLoginTransport private constructor(
    private val configManagerProvider: () -> ConfigManager?,
) {
    @Inject
    constructor(configManager: ConfigManager) : this({ configManager })

    internal constructor() : this({ null })

    private val client: OkHttpClient = OkHttpClient.Builder()
        .cache(null)
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun resolveEndpoint(source: ProxyLoginSource): ProxyEndpointSnapshot {
        val state = configManagerProvider()?.captureRuntimeState()
            ?: throw ProxyLoginTransportException("endpoint", "运行时配置未就绪")
        val rawBase = when (source) {
            ProxyLoginSource.WY -> MusicSourceRuntime.serviceBaseUrl(state.endpoints.wyBaseUrl)
            ProxyLoginSource.QQ ->
                MusicSourceRuntime.serviceBaseUrl(state.musicSources?.sources?.get("qq")?.serviceBaseUrl)
                    ?: MusicSourceRuntime.serviceBaseUrl(state.endpoints.msBaseUrl)
        } ?: throw ProxyLoginTransportException("endpoint", "${source.id.uppercase()} 登录网关地址未配置")

        val sign = state.gatewaySign
        if (sign.secret.isBlank() || sign.asValue.isBlank()) {
            throw ProxyLoginTransportException("endpoint", "网关签名配置未就绪")
        }
        return ProxyEndpointSnapshot(
            source = source,
            baseUrl = if (rawBase.endsWith("/")) rawBase else "$rawBase/",
            asValue = sign.asValue,
            secret = sign.secret,
        )
    }

    suspend fun request(
        endpoint: ProxyEndpointSnapshot,
        jar: SessionCookieJar,
        path: String,
        method: String = "GET",
        params: Map<String, String> = emptyMap(),
        credentialHeader: String = "Cookie",
    ): ProxyResponse = withContext(Dispatchers.IO) {
        val baseHttpUrl = endpoint.baseUrl.toHttpUrlOrNull()
            ?: throw ProxyLoginTransportException(path, "网关基址格式无效")
        val cleanPath = path.trimStart('/')
        val urlBuilder = baseHttpUrl.newBuilder()
            .addPathSegments(cleanPath)
            .removeAllQueryParameters("res-dec")
        if (endpoint.source != ProxyLoginSource.QQ) {
            urlBuilder
                .addQueryParameter("timestamp", System.currentTimeMillis().toString())
                .addQueryParameter("pisa_login_nonce", UUID.randomUUID().toString())
        }

        val upperMethod = method.uppercase()
        val isJsonPost = upperMethod == "POST" && endpoint.source != ProxyLoginSource.QQ
        if (!isJsonPost) {
            for ((k, v) in params) {
                urlBuilder.addQueryParameter(k, v)
            }
        }
        val finalUrl = urlBuilder.build()
        val bodyBytes = if (isJsonPost) {
            JSONObject(params).toString().toByteArray(Charsets.UTF_8)
        } else {
            ByteArray(0)
        }
        val timestamp = System.currentTimeMillis().toString()
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val signature = GatewaySigner.buildSignature(
            method = upperMethod,
            url = finalUrl,
            bodyBytes = bodyBytes,
            timestamp = timestamp,
            nonce = nonce,
            asValue = endpoint.asValue,
            secret = endpoint.secret,
        )

        val reqBuilder = Request.Builder()
            .url(finalUrl)
            .header("res-dec", "1")
            .header("t", timestamp)
            .header("n", nonce)
            .header("s", signature)
            .header("Cache-Control", "no-store, no-cache, max-age=0")
            .header("Pragma", "no-cache")
            .header("X-ApiCache-Bypass", "1")
            .header("Accept", "application/json")

        if (jar.size() > 0) {
            val headerName = if (credentialHeader == "X-Music-Credential") "X-Music-Credential" else "Cookie"
            reqBuilder.header(headerName, jar.toHeader())
        }

        if (upperMethod == "POST") {
            val mediaType = "application/json; charset=utf-8".toMediaType()
            reqBuilder.post(bodyBytes.toRequestBody(mediaType))
        } else {
            reqBuilder.get()
        }

        val response = try {
            client.newCall(reqBuilder.build()).execute()
        } catch (e: IOException) {
            throw ProxyLoginTransportException(path, e.message ?: "网络请求失败")
        }

        response.use { res ->
            if (res.isRedirect) {
                throw ProxyLoginTransportException(path, "不允许非预期跳转", res.code)
            }
            if (!res.isSuccessful) {
                val msg = if (res.code == 401 || res.code == 403) "网关鉴权失败或拒绝访问" else "上游请求失败"
                throw ProxyLoginTransportException(path, msg, res.code)
            }
            val setCookies = res.headers("Set-Cookie")
            val bodyStream = res.body?.byteStream()
                ?: throw ProxyLoginTransportException(path, "响应体为空")
            val buffer = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = bodyStream.read(buffer)
                if (read == -1) break
                total += read
                if (total > MAX_RESPONSE_BYTES) {
                    throw ProxyLoginTransportException(path, "响应体超出大小限制")
                }
                out.write(buffer, 0, read)
            }
            val rawText = out.toString(Charsets.UTF_8.name())
            val json = if (rawText.isBlank()) {
                JSONObject()
            } else {
                try {
                    JSONObject(rawText)
                } catch (_: Exception) {
                    throw ProxyLoginTransportException(path, "响应不是有效 JSON")
                }
            }
            ProxyResponse(status = res.code, body = json, setCookies = setCookies)
        }
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 1024 * 1024
    }
}
