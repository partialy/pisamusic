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

/** Bounded, failure-only diagnostics. No unstructured body or private credential is persisted. */
internal object HttpFailureDetails {
    const val MAX_PEEK = 4096L
    private const val HIDDEN = "[REDACTED]"
    private val publicRoute = Regex("""(?:^|/)(?:search(?:_by_type|suggest)?|getSearchTip|hot_tab|cloudsearch|linkkeyword|link_keyword|song_url|songurl|playurl|playback|downloadurl|song/url|lyric)(?:/|$)""", RegexOption.IGNORE_CASE)
    private val privateRoute = Regex("""auth|login|logout|cookie|credential|captcha|verify|password|account|user|profile|cloud(?!search)|storage|upload|private|token|object|feedback|qr""", RegexOption.IGNORE_CASE)
    private val secretKey = Regex("""cookie|token|secret|signature|authorization|credential|password|passwd|captcha|verify|csrf|session|api.?key|access.?key|security|encdata|encseckey|params|userid|deviceid|email|phone|ticket|uuid|mid|dfid|url|path|key|hash""", RegexOption.IGNORE_CASE)
    private val publicHeaders = setOf("content-type", "content-length", "content-encoding", "accept", "accept-encoding", "res-dec", "retry-after", "range", "content-range", "cache-control", "transfer-encoding", "ssa-code")
    private val safeQuery = setOf("page", "pagesize", "limit", "offset", "type", "source", "quality", "version", "platform", "purpose", "num", "search_type", "highlight", "br", "level", "res-dec")
    private val routeSegments = setOf("api", "proxy", "kg", "kg-service", "kg-lite", "kgl", "lib-kg", "wy", "wy-service", "qq", "kw", "ms", "music", "music-service", "search", "search_by_type", "suggest", "getsearchtip", "hot_tab", "hot", "cloudsearch", "pc", "song", "songs", "playlist", "playlists", "url", "song_url", "songurl", "playurl", "playback", "downloadurl", "linkkeyword", "link_keyword", "link", "song-downloads", "prepare", "lyric", "new", "detail", "config", "auth", "login", "logout", "account", "user", "profile", "credentials", "music-credentials", "cloud", "cloud-music", "storage", "upload", "upload-token", "complete", "verify", "captcha", "feedback", "health", "discovery", "ping", "register", "dev", "eapi", "weapi")
    private val privateClients = setOf("cloud_asset", "avatar_storage", "credential_check", "feedback_storage", "feedback_api", "download_transfer", "download_metadata", "local_cover", "theme_package", "comment_media", "image_loader")
    private fun technicalValue(raw: String?): String? = raw?.takeIf { it.matches(Regex("[a-zA-Z0-9_.-]{1,32}")) && !safeMessagePattern.containsMatchIn(it) }
    private val safeMessagePattern = Regex("""https?://|bearer|cookie|token|authorization|password|secret|signature|credential|session|api.?key|[A-Za-z0-9_-]{24,}|\b\d{7,}\b|[\r\n{}<>@]""", RegexOption.IGNORE_CASE)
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

    fun isPublic(request: Request, client: String = ""): Boolean {
        val path = request.url.encodedPath
        return client !in privateClients && !privateRoute.containsMatchIn(path) && publicRoute.containsMatchIn(path)
    }

    fun safePath(request: Request): String {
        val path = request.url.encodedPath
        return path.split('/').joinToString("/") {
            if (it.isEmpty() || it.lowercase() in routeSegments || it.matches(Regex("v[0-9]{1,2}"))) it else "_redacted_"
        }.take(256)
    }

    fun safeUrl(request: Request): String {
        val base = request.url.scheme + "://" + request.url.host + safePath(request)
        if (!isPublic(request)) return base
        val query = request.url.queryParameterNames.filter { it.lowercase() in safeQuery && !sensitive(it) }
            .mapNotNull { k -> technicalValue(request.url.queryParameter(k))?.let { k + "=" + it } }
        return base + if (query.isEmpty()) "" else "?" + query.joinToString("&")
    }

    fun message(value: String?): String? = value?.takeIf { it.isNotBlank() }?.let {
        if (safeMessagePattern.containsMatchIn(it)) HIDDEN else LogSanitizer.sanitizeText(it, 256)
    }

    private fun headers(headers: Headers): Map<String, String> =
        headers.names().sortedBy { if (it.lowercase() in publicHeaders) 0 else 1 }.take(32).associateWith {
            if (it.lowercase() in publicHeaders) message(headers.values(it).joinToString(", ")) ?: "" else HIDDEN
        }

    private fun sensitive(key: String) = LogFieldPolicy.isSensitiveKey(key) || secretKey.containsMatchIn(key)

    private fun query(request: Request): Map<String, Any> = request.url.queryParameterNames.take(24).associateWith { key ->
        if (key.lowercase() in safeQuery && !sensitive(key)) request.url.queryParameterValues(key).take(8).map { technicalValue(it) ?: HIDDEN }
        else HIDDEN
    }

    private fun requestBody(request: Request): Any? {
        val body = request.body ?: return null
        if (body.isOneShot() || body.isDuplex()) return "[NON_REPEATABLE_BODY]"
        if (body is FormBody) return (0 until minOf(body.size, 24)).associate {
            val key = body.name(it)
            key to if (key.lowercase() in safeQuery && !sensitive(key)) technicalValue(body.value(it)) ?: HIDDEN else HIDDEN
        }
        // Only bounded JSON from OkHttp's in-memory RequestBody factories, not custom/file bodies.
        if (!body.javaClass.name.startsWith("okhttp3.RequestBody") ||
            body.contentType()?.subtype?.contains("json", true) != true ||
            body.contentLength() !in 0..MAX_PEEK) return "[BODY_OMITTED]"
        val raw = Buffer().also { body.writeTo(it) }.readUtf8()
        return parseBody(raw, request = true)
    }

    private fun parseBody(raw: String, request: Boolean = false): Any {
        val parsed = runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return raw.trim().takeIf { it in setOf("Internal Server Error", "Bad Gateway", "Too Many Requests", "Service Unavailable", "Gateway Timeout") } ?: "[NON_JSON_OR_TRUNCATED]"
        fun safe(element: JsonElement, depth: Int): Any? {
            if (depth > 4) return "[MAX_DEPTH]"
            return when {
                element.isJsonNull -> null
                element.isJsonObject -> element.asJsonObject.entrySet().take(24).associate { (key, value) ->
                    // Unknown data values can be credentials echoed under an arbitrary name.
                    key to if (sensitive(key) || (key in setOf("data", "result") && !value.isJsonObject && !value.isJsonArray) || (request && key.lowercase() !in safeQuery) ||
                        (!request && key !in envelopeKeys && key.lowercase() !in safeQuery && key !in setOf("data", "result", "count", "total"))) HIDDEN
                        else safe(value, depth + 1)
                }
                element.isJsonArray -> element.asJsonArray.take(12).map { if (it.isJsonObject || it.isJsonArray) safe(it, depth + 1) else HIDDEN }
                element.asJsonPrimitive.isBoolean -> element.asBoolean
                element.asJsonPrimitive.isNumber -> element.asNumber
                else -> if (request) technicalValue(element.asString) ?: HIDDEN else message(element.asString)
            }
        }
        return safe(parsed, 0) ?: "[EMPTY]"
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
        if (response != null && response.request.headers != request.headers)
            put("wire_request_headers", headers(response.request.headers))
        if (isPublic(request, client)) {
            put("query_params", query(request))
            put("request_body", runCatching { requestBody(request) }.getOrDefault("[BODY_UNAVAILABLE]"))
        } else put("request_body", "[PRIVATE_REQUEST]")
        response?.let {
            put("response_headers", headers(it.headers))
            put("response_body", if (!isPublic(request, client)) "[PRIVATE_RESPONSE]" else raw?.let { value -> parseBody(value) } ?: "[BODY_OMITTED]")
        }
    }
}
