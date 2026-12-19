package cn.partialy.pm.customsource.protocol
import cn.partialy.pm.customsource.model.*
import com.google.gson.JsonObject

object LxProtocolAdapter {
    fun parseMetadata(script: String): ScriptMetadata {
        val head = Regex("""^\uFEFF?\s*/\*[*!]?([\s\S]*?)\*/""").find(script)?.groupValues?.get(1).orEmpty()
        fun field(name: String) = Regex("""^\s*\*?\s*@$name[ \t]+([^\r\n]+)""", RegexOption.MULTILINE)
            .find(head)?.groupValues?.get(1)?.trim()?.take(1024).orEmpty()
        val name = field("name")
        require(name.isNotBlank()) { "INVALID_METADATA" }
        return ScriptMetadata(name, field("description"), field("version"), field("author"), field("homepage"))
    }
    fun parseCapabilities(payload: JsonObject): List<SourceCapability> {
        val sources = payload.get("sources")?.takeIf { it.isJsonObject }?.asJsonObject ?: error("INVALID_CAPABILITY")
        val result = CustomSourceLimits.platforms.mapNotNull { source ->
            val item = sources.get(source)?.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            fun strings(key: String) = item.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { it.takeIf { v -> v.isJsonPrimitive && v.asJsonPrimitive.isString }?.asString }.orEmpty()
            if (item.get("type")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString != "music" || "musicUrl" !in strings("actions")) return@mapNotNull null
            val supported = CustomSourceLimits.qualities.filter { it in strings("qualitys") }
            if (supported.isEmpty()) null else SourceCapability(source, supported)
        }
        require(result.isNotEmpty()) { "NO_SUPPORTED_CAPABILITY" }
        return result
    }
    fun platform(source: String): String? = when(source) {
        "kg", "wy", "kw" -> source
        "qq" -> "tx"
        "migu" -> "mg"
        else -> null
    }
    fun quality(tier: String): String? = when(tier) {
        "standard" -> "128k"
        "high" -> "320k"
        "lossless" -> "flac"
        "hires" -> "flac24bit"
        else -> null
    }
}
