package cn.partialy.pm.logging.privacy

import cn.partialy.pm.logging.LogHardLimits
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * 零隐私日志脱敏器：全部使用 Gson 与标准库实现，支持纯 JVM 单测与运行时复用。
 */
object LogSanitizer {
    private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

    private val urlInTextRegex = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val bearerRegex = Regex("""\bBearer\s+[A-Za-z0-9._\-+/=]+""", RegexOption.IGNORE_CASE)
    private val cookieHeaderRegex = Regex("""\b(Cookie|Set-Cookie)\s*[:=]\s*[^\r\n;]+""", RegexOption.IGNORE_CASE)
    private val inlineSecretRegex = Regex(
        """\b(token|access_token|refresh_token|device_token|dfid|password|passwd|pwd|secret|signature|sign)\s*[:=]\s*[^\s,;'"&]+""",
        RegexOption.IGNORE_CASE,
    )
    private val sigPathSegmentRegex = Regex("""^[A-Za-z0-9_\-+=]{32,}$""")

    fun sanitizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            if (scheme.isNullOrBlank() || host.isNullOrBlank()) {
                return sanitizeText(trimmed, LogHardLimits.MAX_MESSAGE_LENGTH)
            }
            val portSuffix = if (uri.port > 0) ":${uri.port}" else ""
            val safePath = sanitizePath(uri.rawPath.orEmpty())
            val safeQuery = sanitizeQuery(uri.rawQuery)
            buildString {
                append(scheme).append("://").append(host).append(portSuffix).append(safePath)
                if (safeQuery.isNotEmpty()) {
                    append('?').append(safeQuery)
                }
            }.take(LogHardLimits.MAX_MESSAGE_LENGTH)
        }.getOrElse {
            sanitizeText(trimmed, LogHardLimits.MAX_MESSAGE_LENGTH)
        }
    }

    private fun sanitizePath(rawPath: String): String {
        if (rawPath.isEmpty()) return ""
        val segments = rawPath.split('/')
        return segments.joinToString("/") { seg ->
            if (seg.isNotEmpty() && sigPathSegmentRegex.matches(seg)) {
                LogFieldPolicy.SIG_PLACEHOLDER
            } else {
                seg
            }
        }
    }

    private fun sanitizeQuery(rawQuery: String?): String {
        if (rawQuery.isNullOrBlank()) return ""
        val kept = mutableListOf<String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val decodedKey = runCatching {
                URLDecoder.decode(rawKey, StandardCharsets.UTF_8.name())
            }.getOrDefault(rawKey)
            val normalized = LogFieldPolicy.normalizeKey(decodedKey)
            if (normalized in LogFieldPolicy.ALLOWED_QUERY_KEYS) {
                val safeVal = rawVal.take(64)
                kept.add("$rawKey=$safeVal")
            }
        }
        return kept.joinToString("&")
    }

    fun sanitizeText(raw: String?, maxLength: Int = LogHardLimits.MAX_MESSAGE_LENGTH): String {
        if (raw.isNullOrEmpty()) return ""
        var text = urlInTextRegex.replace(raw) { match ->
            sanitizeUrl(match.value)
        }
        text = bearerRegex.replace(text, "Bearer ${LogFieldPolicy.REDACTED}")
        text = cookieHeaderRegex.replace(text) { match ->
            val key = match.groupValues.getOrElse(1) { "Cookie" }
            "$key: ${LogFieldPolicy.REDACTED}"
        }
        text = inlineSecretRegex.replace(text) { match ->
            val key = match.groupValues.getOrElse(1) { "secret" }
            "$key=${LogFieldPolicy.REDACTED}"
        }
        return if (text.length <= maxLength) text else text.take(maxLength)
    }

    fun sanitizeThrowableMessage(error: Throwable?): String =
        sanitizeText(error?.message, LogHardLimits.MAX_MESSAGE_LENGTH)

    fun sanitizeStackTrace(error: Throwable?, maxLength: Int = 4096): String {
        if (error == null) return ""
        return sanitizeText(error.stackTraceToString(), maxLength)
    }

    fun sanitizePayloadMap(
        fields: Map<String, Any?>,
        maxBytes: Int = LogFieldPolicy.MAX_PAYLOAD_BYTES,
    ): String {
        if (fields.isEmpty()) return "{}"
        val root = JsonObject()
        var count = 0
        var truncated = false
        for ((key, value) in fields) {
            if (count >= LogFieldPolicy.MAX_OBJECT_KEYS) {
                truncated = true
                break
            }
            if (LogFieldPolicy.isSensitiveKey(key)) {
                root.addProperty(key, LogFieldPolicy.REDACTED)
                count++
                continue
            }
            val element = toSafeJsonElement(value, depth = 1)
            root.add(key, element)
            count++
        }
        if (truncated) {
            root.addProperty("_truncated", true)
        }
        return fitToMaxBytes(root, maxBytes)
    }

    /**
     * 解析并脱敏 JSON 字符串；解析失败直接丢弃原文返回 `"{}"`。
     */
    fun sanitizeJsonString(
        rawJson: String?,
        maxBytes: Int = LogFieldPolicy.MAX_PAYLOAD_BYTES,
    ): String {
        if (rawJson.isNullOrBlank()) return "{}"
        val parsed = runCatching { JsonParser.parseString(rawJson.trim()) }.getOrNull()
            ?: return "{}"
        val safeObj = when {
            parsed.isJsonObject -> sanitizeJsonObject(parsed.asJsonObject, depth = 1)
            parsed.isJsonArray -> JsonObject().apply {
                add("items", sanitizeJsonArray(parsed.asJsonArray, depth = 1))
            }
            else -> return "{}"
        }
        return fitToMaxBytes(safeObj, maxBytes)
    }

    private fun toSafeJsonElement(value: Any?, depth: Int): JsonElement {
        if (value == null) return JsonNull.INSTANCE
        if (depth > LogFieldPolicy.MAX_JSON_DEPTH) {
            return JsonPrimitive("[MAX_DEPTH]")
        }
        return when (value) {
            is JsonElement -> sanitizeJsonElement(value, depth)
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is String -> JsonPrimitive(sanitizeStringValue(value))
            is Map<*, *> -> {
                val obj = JsonObject()
                var count = 0
                for ((k, v) in value) {
                    if (count >= LogFieldPolicy.MAX_OBJECT_KEYS) {
                        obj.addProperty("_truncated", true)
                        break
                    }
                    val key = k?.toString() ?: continue
                    if (LogFieldPolicy.isSensitiveKey(key)) {
                        obj.addProperty(key, LogFieldPolicy.REDACTED)
                    } else {
                        obj.add(key, toSafeJsonElement(v, depth + 1))
                    }
                    count++
                }
                obj
            }
            is Iterable<*> -> {
                val arr = JsonArray()
                var count = 0
                for (item in value) {
                    if (count >= LogFieldPolicy.MAX_ARRAY_ITEMS) break
                    arr.add(toSafeJsonElement(item, depth + 1))
                    count++
                }
                arr
            }
            is Array<*> -> {
                val arr = JsonArray()
                var count = 0
                for (item in value) {
                    if (count >= LogFieldPolicy.MAX_ARRAY_ITEMS) break
                    arr.add(toSafeJsonElement(item, depth + 1))
                    count++
                }
                arr
            }
            else -> JsonPrimitive(sanitizeStringValue(value.toString()))
        }
    }

    private fun sanitizeJsonElement(element: JsonElement, depth: Int): JsonElement {
        if (element.isJsonNull) return JsonNull.INSTANCE
        if (depth > LogFieldPolicy.MAX_JSON_DEPTH) {
            return JsonPrimitive("[MAX_DEPTH]")
        }
        return when {
            element.isJsonObject -> sanitizeJsonObject(element.asJsonObject, depth)
            element.isJsonArray -> sanitizeJsonArray(element.asJsonArray, depth)
            element.isJsonPrimitive -> {
                val p = element.asJsonPrimitive
                if (p.isString) JsonPrimitive(sanitizeStringValue(p.asString)) else p
            }
            else -> JsonNull.INSTANCE
        }
    }

    private fun sanitizeJsonObject(input: JsonObject, depth: Int): JsonObject {
        val output = JsonObject()
        var count = 0
        var truncated = false
        for ((key, value) in input.entrySet()) {
            if (count >= LogFieldPolicy.MAX_OBJECT_KEYS) {
                truncated = true
                break
            }
            if (LogFieldPolicy.isSensitiveKey(key)) {
                output.addProperty(key, LogFieldPolicy.REDACTED)
            } else {
                output.add(key, sanitizeJsonElement(value, depth + 1))
            }
            count++
        }
        if (truncated) {
            output.addProperty("_truncated", true)
        }
        return output
    }

    private fun sanitizeJsonArray(input: JsonArray, depth: Int): JsonArray {
        val output = JsonArray()
        val limit = minOf(input.size(), LogFieldPolicy.MAX_ARRAY_ITEMS)
        for (i in 0 until limit) {
            output.add(sanitizeJsonElement(input.get(i), depth + 1))
        }
        return output
    }

    private fun sanitizeStringValue(raw: String): String =
        sanitizeText(raw, LogFieldPolicy.MAX_STRING_VALUE_LEN)

    private fun fitToMaxBytes(root: JsonObject, maxBytes: Int): String {
        val initial = gson.toJson(root)
        if (initial.toByteArray(StandardCharsets.UTF_8).size <= maxBytes) {
            return initial
        }
        val working = root.deepCopy()
        // 优先缩减长字符串或数组，再移除尾部键，始终保留合法 JSON。
        val keys = working.keySet().toList().filter { it != "_truncated" }
        for (key in keys.asReversed()) {
            working.remove(key)
            working.addProperty("_truncated", true)
            val candidate = gson.toJson(working)
            if (candidate.toByteArray(StandardCharsets.UTF_8).size <= maxBytes) {
                return candidate
            }
        }
        return """{"_truncated":true}"""
    }
}
