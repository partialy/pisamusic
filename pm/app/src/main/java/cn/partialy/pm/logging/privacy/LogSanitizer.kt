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
import java.nio.charset.StandardCharsets

/**
 * 结构化日志裁剪器：仅保护用户密码字段并控制单条日志体积上限，保留排障所需的完整 URL、请求头与参数。
 */
object LogSanitizer {
    private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

    private val inlinePasswordRegex = Regex(
        """\b(password|passwd|pwd|password_hash)\s*[:=]\s*[^\s,;'"&]+""",
        RegexOption.IGNORE_CASE,
    )

    fun sanitizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return sanitizeText(trimmed, LogHardLimits.MAX_MESSAGE_LENGTH)
    }

    fun sanitizeText(raw: String?, maxLength: Int = LogHardLimits.MAX_MESSAGE_LENGTH): String {
        if (raw.isNullOrEmpty()) return ""
        val text = inlinePasswordRegex.replace(raw) { match ->
            val key = match.groupValues.getOrElse(1) { "password" }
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
        if (depth > LogFieldPolicy.MAX_JSON_DEPTH) return JsonPrimitive("[MAX_DEPTH]")
        return when {
            element.isJsonObject -> sanitizeJsonObject(element.asJsonObject, depth)
            element.isJsonArray -> sanitizeJsonArray(element.asJsonArray, depth)
            element.isJsonPrimitive -> {
                val prim = element.asJsonPrimitive
                when {
                    prim.isBoolean -> JsonPrimitive(prim.asBoolean)
                    prim.isNumber -> JsonPrimitive(prim.asNumber)
                    else -> JsonPrimitive(sanitizeStringValue(prim.asString))
                }
            }
            else -> JsonNull.INSTANCE
        }
    }

    private fun sanitizeJsonObject(obj: JsonObject, depth: Int): JsonObject {
        val out = JsonObject()
        var count = 0
        for ((key, value) in obj.entrySet()) {
            if (count >= LogFieldPolicy.MAX_OBJECT_KEYS) {
                out.addProperty("_truncated", true)
                break
            }
            if (LogFieldPolicy.isSensitiveKey(key)) {
                out.addProperty(key, LogFieldPolicy.REDACTED)
            } else {
                out.add(key, sanitizeJsonElement(value, depth + 1))
            }
            count++
        }
        return out
    }

    private fun sanitizeJsonArray(arr: JsonArray, depth: Int): JsonArray {
        val out = JsonArray()
        var count = 0
        for (item in arr) {
            if (count >= LogFieldPolicy.MAX_ARRAY_ITEMS) break
            out.add(sanitizeJsonElement(item, depth + 1))
            count++
        }
        return out
    }

    private fun sanitizeStringValue(raw: String): String =
        sanitizeText(raw, LogFieldPolicy.MAX_STRING_VALUE_LEN)

    private fun fitToMaxBytes(root: JsonObject, maxBytes: Int): String {
        val safeLimit = maxBytes.coerceAtLeast(128)
        var json = gson.toJson(root)
        if (json.toByteArray(StandardCharsets.UTF_8).size <= safeLimit) {
            return json
        }
        val keys = root.keySet().filter { it != "_truncated" }
        for (key in keys.reversed()) {
            root.remove(key)
            root.addProperty("_truncated", true)
            json = gson.toJson(root)
            if (json.toByteArray(StandardCharsets.UTF_8).size <= safeLimit) {
                return json
            }
        }
        return """{"_truncated":true}"""
    }
}