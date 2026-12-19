package cn.partialy.pm.action

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

data class PmAction(val operation: String, val params: Map<String, String>)
data class PmActionBinding(val default: String, val overrides: Map<String, String>? = null) {
    fun select(platform: String): String = overrides?.get(platform) ?: default
}
data class PmActionResult(val success: Boolean, val code: String, val message: String? = null)
class PmActionException(val code: String, message: String) : IllegalArgumentException(message)

object PmActionProtocol {
    private val actions: JsonObject by lazy { JsonParser().parse(PmActionSchema.JSON).asJsonObject.getAsJsonObject("actions") }
    private val uriPattern = Regex("^pm://action/([a-z][a-z0-9_]*)(?:\\?([^#]+))?$")
    private val keyPattern = Regex("[a-z][A-Za-z0-9_]*")
    private val valuePattern = Regex("(?:[A-Za-z0-9._~-]|%[0-9A-Fa-f]{2})*")
    private fun fail(code: String, message: String): Nothing = throw PmActionException(code, message)
    private fun definition(operation: String): JsonObject = actions.getAsJsonObject(operation)
        ?: fail("UNKNOWN_ACTION", "未知动作")

    fun parse(uri: String): PmAction {
        if (uri.toByteArray(Charsets.UTF_8).size > PmActionSchema.MAX_BYTES) fail("INVALID_PROTOCOL", "协议长度超过限制")
        val match = uriPattern.matchEntire(uri) ?: fail("INVALID_PROTOCOL", "动作协议格式无效")
        val operation = match.groupValues[1]
        definition(operation)
        val params = linkedMapOf<String, String>()
        val query = match.groupValues[2]
        if (query.isNotEmpty()) query.split('&').forEach { part ->
            val i = part.indexOf('=')
            if (i <= 0) fail("INVALID_PROTOCOL", "动作参数无效")
            val key = part.substring(0, i)
            if (!keyPattern.matches(key) || params.containsKey(key)) fail("INVALID_PARAMS", "动作参数无效或重复")
            val raw = part.substring(i + 1)
            if (!valuePattern.matches(raw)) fail("INVALID_PROTOCOL", "动作参数未正确编码")
            params[key] = decode(raw)
        }
        validate(operation, params)
        return PmAction(operation, params.toMap())
    }

    fun build(operation: String, params: Map<String, String> = emptyMap()): String {
        validate(operation, params)
        val query = definition(operation).getAsJsonObject("params").keySet().filter(params::containsKey)
            .joinToString("&") { key -> "$key=${encode(params.getValue(key))}" }
        val uri = "pm://action/$operation" + if (query.isEmpty()) "" else "?$query"
        if (uri.toByteArray(Charsets.UTF_8).size > PmActionSchema.MAX_BYTES) fail("INVALID_PROTOCOL", "协议长度超过限制")
        return uri
    }

    fun actionLabel(operation: String): String = definition(operation).get("label").asString

    fun describeAction(action: PmAction): String {
        val def = definition(action.operation)
        val details = action.params.map { (key,value) ->
            val param = def.getAsJsonObject("params").getAsJsonObject(key)
            param.get("label").asString + "：" + (param.getAsJsonObject("options")?.get(value)?.asString ?: value)
        }
        return (listOf(actionLabel(action.operation)) + details).joinToString(" · ")
    }

    fun supports(action: PmAction, platform: String): Boolean {
        val def = definition(action.operation)
        if (def.getAsJsonArray("platforms").none { it.asString == platform }) return false
        val options = def.getAsJsonObject("optionPlatforms")
        val constraints = def.getAsJsonArray("paramConstraints")
        return action.params.all { (key, value) ->
            val allowed = options?.getAsJsonObject(key)?.getAsJsonArray(value)
            if (allowed != null && allowed.none { it.asString == platform }) return@all false
            if (constraints != null) {
                for (element in constraints) {
                    val c = element.asJsonObject
                    if (c.get("param").asString != key) continue
                    val parentVal = action.params[c.get("dependsOn").asString] ?: continue
                    val byParent = c.getAsJsonObject("valuePlatforms")
                        ?.getAsJsonObject(parentVal)
                        ?.getAsJsonArray(value)
                    if (byParent != null && byParent.none { it.asString == platform }) return@all false
                }
            }
            true
        }
    }

    private fun validate(operation: String, params: Map<String, String>) {
        val defObj = definition(operation)
        val defs = defObj.getAsJsonObject("params")
        for ((key, value) in params) {
            val def = defs.getAsJsonObject(key) ?: fail("INVALID_PARAMS", "存在未知参数")
            val label = def.get("label").asString
            if (def.get("required").asBoolean && value.isBlank()) fail("INVALID_PARAMS", "请正确填写「$label」")
            if (def.has("max") && value.codePointCount(0, value.length) > def.get("max").asInt) fail("INVALID_PARAMS", "「$label」长度超过限制")
            if (def.has("pattern") && !Regex(def.get("pattern").asString).matches(value)) fail("INVALID_PARAMS", "「$label」格式无效")
            encode(value)
            when (def.get("type").asString) {
                "enum" -> if (!def.getAsJsonObject("options").has(value)) fail("INVALID_PARAMS", "请选择有效的「$label」")
                "web_url" -> if (!validUrl(value)) fail("INVALID_PARAMS", "请输入有效的 HTTP 或 HTTPS 网页地址")
            }
        }
        for ((key, def) in defs.entrySet()) if (def.asJsonObject.get("required").asBoolean && !params.containsKey(key)) fail("INVALID_PARAMS", "请填写「${def.asJsonObject.get("label").asString}」")
        val constraints = defObj.getAsJsonArray("paramConstraints")
        if (constraints != null) {
            for (element in constraints) {
                val c = element.asJsonObject
                val param = c.get("param").asString
                val value = params[param] ?: continue
                if (value.isEmpty()) continue
                val dependsOn = c.get("dependsOn").asString
                val parentVal = params[dependsOn]
                val allowed = parentVal?.let { c.getAsJsonObject("allowedValues")?.getAsJsonArray(it) }
                if (allowed == null || allowed.none { it.asString == value }) {
                    val pLabel = defs.getAsJsonObject(param)?.get("label")?.asString ?: param
                    val dLabel = defs.getAsJsonObject(dependsOn)?.get("label")?.asString ?: dependsOn
                    fail("INVALID_PARAMS", "当前「$dLabel」不支持所选「$pLabel」")
                }
            }
        }
    }

    private fun validUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            value.none { it == '\\' || it.code <= 32 || it.code == 127 }
    }.getOrDefault(false)

    private fun decode(raw: String): String = try {
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '%') { bytes.write(raw.substring(i + 1, i + 3).toInt(16)); i += 3 }
            else { bytes.write(raw[i].code); i++ }
        }
        StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    } catch (_: Exception) { fail("INVALID_PROTOCOL", "协议编码无效") }

    private fun encode(value: String): String {
        val bytes = try {
            StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(value))
        } catch (_: Exception) { fail("INVALID_PARAMS", "包含无效字符") }
        return buildString {
            while (bytes.hasRemaining()) {
                val n = bytes.get().toInt() and 255
                val c = n.toChar()
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~") append(c)
                else { append('%'); append("0123456789ABCDEF"[n shr 4]); append("0123456789ABCDEF"[n and 15]) }
            }
        }
    }
}
