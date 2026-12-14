package cn.partialy.pm.logging.network

import cn.partialy.pm.logging.privacy.LogFieldPolicy
import cn.partialy.pm.logging.privacy.LogSanitizer
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.StringReader

/** 失败诊断报文采集：仅保护用户密码字段并限制体积，不对其余业务请求头、查询参数或响应字段做多余打码。 */
internal object HttpFailureDetails {
    const val MAX_PEEK = 8192L
    private const val HIDDEN = "[REDACTED]"
    private val envelopeKeys = setOf("code", "status", "error_code", "errorCode", "error_msg", "success", "msg", "message", "error", "detail", "isEnc")

    data class Business(val code: Int?, val failed: Boolean, val message: String?, val success: Boolean?, val encrypted: Boolean = false)

    fun source(request: Request): String? {
        val host = request.url.host.lowercase()
        val path = request.url.encodedPath.lowercase()
        val api = request.tag(retrofit2.Invocation::class.java)?.method()?.declaringClass?.simpleName
        return when {
            api == "KgLiteApiService" -> "KL"
            api == "KgApiService" -> "KG"
            api == "WyApiService" -> "WY"
            api == "QqApiService" -> "QQ"
            "kugou" in host || Regex("""/(kg-lite|kgl)(/|$)""").containsMatchIn(path) -> if ("kg-lite" in path || "/kgl/" in path) "KL" else "KG"
            Regex("""/(kg|kg-service|lib-kg)(/|$)""").containsMatchIn(path) -> "KG"
            "163.com" in host || Regex("""/(wy|wy-service|netease)(/|$)""").containsMatchIn(path) -> "WY"
            "qq.com" in host || Regex("""/qq(/|$)""").containsMatchIn(path) -> "QQ"
            "kuwo" in host || Regex("""/kw(/|$)""").containsMatchIn(path) -> "KW"
            else -> null
        }
    }

    fun isPublic(request: Request, client: String = ""): Boolean = true

    fun safePath(request: Request): String = request.url.encodedPath.take(512)

    fun safeUrl(request: Request): String = LogSanitizer.sanitizeUrl(request.url.toString())

    fun message(value: String?): String? = value?.takeIf { it.isNotBlank() }?.let {
        LogSanitizer.sanitizeText(it, 1024)
    }

    private fun isPasswordKey(key: String): Boolean = LogFieldPolicy.isSensitiveKey(key)

    private fun headers(headers: Headers): Map<String, String> =
        headers.names().take(48).associateWith { name ->
            if (isPasswordKey(name)) HIDDEN else LogSanitizer.sanitizeText(headers.values(name).joinToString(", "), 1024)
        }

    private fun query(request: Request): Map<String, Any> =
        request.url.queryParameterNames.take(48).associateWith { key ->
            if (isPasswordKey(key)) {
                HIDDEN
            } else {
                val values = request.url.queryParameterValues(key).take(8).map {
                    LogSanitizer.sanitizeText(it.orEmpty(), 512)
                }
                if (values.size == 1) values.first() else values
            }
        }

    private fun requestBody(request: Request): Any? {
        val body = request.body ?: return null
        if (body.isOneShot() || body.isDuplex()) return "[NON_REPEATABLE_BODY]"
        if (body is FormBody) return (0 until minOf(body.size, 48)).associate {
            val key = body.name(it)
            key to if (isPasswordKey(key)) HIDDEN else LogSanitizer.sanitizeText(body.value(it), 512)
        }
        if (!body.javaClass.name.startsWith("okhttp3.RequestBody") ||
            body.contentType()?.subtype?.contains("json", true) != true ||
            body.contentLength() !in 0..MAX_PEEK) return "[BODY_OMITTED]"
        val raw = Buffer().also { body.writeTo(it) }.readUtf8()
        return parseBody(raw)
    }

    private fun parseBody(raw: String): Any {
        val parsed = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?: return LogSanitizer.sanitizeText(raw.trim(), 2048).ifBlank { "[EMPTY]" }
        fun clean(element: JsonElement, depth: Int): Any? {
            if (depth > 8) return "[MAX_DEPTH]"
            return when {
                element.isJsonNull -> null
                element.isJsonObject -> element.asJsonObject.entrySet().take(64).associate { (key, value) ->
                    key to if (isPasswordKey(key)) HIDDEN else clean(value, depth + 1)
                }
                element.isJsonArray -> element.asJsonArray.take(32).map { clean(it, depth + 1) }
                element.asJsonPrimitive.isBoolean -> element.asBoolean
                element.asJsonPrimitive.isNumber -> element.asNumber
                else -> LogSanitizer.sanitizeText(element.asString, 1024)
            }
        }
        return clean(parsed, 0) ?: "[EMPTY]"
    }

    fun peek(response: Response): String? {
        val type = response.body?.contentType() ?: return null
        if (!(type.subtype.contains("json", true) || type.type == "text")) return null
        if (response.body?.contentLength() == 0L || response.code == 206) return null
        return runCatching { response.peekBody(MAX_PEEK).use { it.string() } }.getOrNull()
    }

    /** Read only top-level envelope, including leading fields of a truncated JSON response. */
    fun business(raw: String?, source: String?, client: String): Business? {
        if (raw == null) return null
        val fields = mutableMapOf<String, JsonElement>()
        runCatching {
            JsonReader(StringReader(raw)).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    if (key in envelopeKeys && reader.peek() in setOf(JsonToken.STRING, JsonToken.NUMBER, JsonToken.BOOLEAN, JsonToken.NULL)) {
                        fields[key] = JsonParser.parseReader(reader)
                    } else reader.skipValue()
                }
                reader.endObject()
            }
        }
        fun int(key: String) = runCatching { fields[key]?.asString?.toIntOrNull() }.getOrNull()
        val code = int("code")
        val error = int("error_code") ?: int("errorCode")
        val status = int("status")
        val success = runCatching { fields["success"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean }.getOrNull()
        val failed = success == false || (error != null && error != 0) ||
            when {
                client == "native_music" && source == "WY" -> code != null && code != 200
                client in setOf("music_gateway", "cookie_request") && source == "WY" -> code != null && code != 200
                client == "music_gateway" && source == "QQ" -> code != null && code != 0
                source == "KG" || source == "KL" -> (status != null && (status == 0 || status >= 400)) || (code != null && code !in setOf(0, 200))
                source != null || client in setOf("system", "h5_system", "music_gateway") -> (code != null && code !in setOf(0, 200)) || (status != null && status >= 400)
                else -> false
            }
        if (fields.isEmpty()) return null
        val msg = listOf("msg", "message", "error_msg", "error", "detail").firstNotNullOfOrNull { k ->
            runCatching { fields[k]?.asString }.getOrNull()
        }
        return Business(code ?: error ?: status, failed, message(msg), success, fields["isEnc"]?.let { runCatching { it.asBoolean }.getOrDefault(false) } == true)
    }

    fun collect(request: Request, response: Response?, raw: String?, client: String = ""): Map<String, Any?> = buildMap {
        put("request_headers", headers(request.headers))
        if (response != null && response.request.headers != request.headers) {
            put("wire_request_headers", headers(response.request.headers))
        }
        put("query_params", query(request))
        requestBody(request)?.let { put("request_body", it) }
        response?.let {
            put("response_headers", headers(it.headers))
            raw?.let { value -> put("response_body", parseBody(value)) }
        }
    }
}
