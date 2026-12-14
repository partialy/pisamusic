package cn.partialy.pm.announcement

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionProtocol
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import java.lang.reflect.Type
import java.net.URI
import java.util.regex.Pattern

private val HEX_COLOR_PATTERN = Pattern.compile("^#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
private val COLOR_PRESET_MAP = mapOf(
    "neutral" to "#475569",
    "primary" to "#4f46e5",
    "info" to "#0284c7",
    "success" to "#059669",
    "warning" to "#d97706",
    "danger" to "#e11d48",
)

fun isAllowedAnnouncementUrl(value: String): Boolean {
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null
}

fun announcementOperation(action: PmActionBinding?): String? =
    runCatching { action?.select("android")?.let(PmActionProtocol::parse)?.takeIf { PmActionProtocol.supports(it,"android") }?.operation }.getOrNull()

fun shouldUnderlineAnnouncementAction(action: PmActionBinding?): Boolean =
    announcementOperation(action) in setOf("open_url", "open_page", "open_setting", "open_faq", "join_room", "open_share")

fun resolveAnnouncementColor(color: String?, defaultColor: Int): Int {
    if (color.isNullOrBlank()) return defaultColor
    val trimmed = color.trim()
    val hex = COLOR_PRESET_MAP[trimmed] ?: trimmed
    if (!HEX_COLOR_PATTERN.matcher(hex).matches()) return defaultColor
    return try {
        val digits = hex.drop(1)
        val rgba = if (digits.length <= 4) digits.map { "$it$it" }.joinToString("") else digits
        val androidHex = if (rgba.length == 8) rgba.takeLast(2) + rgba.take(6) else "FF$rgba"
        androidHex.toLong(16).toInt()
    } catch (_: Exception) {
        defaultColor
    }
}

fun parseAnnouncementAction(json: JsonElement?): PmActionBinding? {
    if (json == null || !json.isJsonObject) return null
    return runCatching {
        val obj = json.asJsonObject
        val default = obj.string("default") ?: return null
        PmActionProtocol.parse(default)
        val overrides = obj.get("overrides")?.let { raw ->
            require(raw.isJsonObject)
            raw.asJsonObject.entrySet().associate { (platform, value) ->
                require(platform == "android" || platform == "desktop")
                val uri = value.asString
                require(PmActionProtocol.supports(PmActionProtocol.parse(uri), platform))
                platform to uri
            }
        }
        PmActionBinding(default, overrides).takeIf { announcementOperation(it) != null }
    }.getOrNull()
}

fun parseAnnouncementBlock(json: JsonElement?): AnnouncementBlock? {
    if (json == null || !json.isJsonObject) return null
    val obj = json.asJsonObject
    val type = obj.string("type")?.trim().orEmpty()

    return when (type.lowercase()) {
        "text" -> {
            val text = obj.string("text")
            if (!text.isNullOrEmpty()) {
                AnnouncementBlock.Text(
                    text = text,
                    bold = obj.boolean("bold") ?: false,
                    color = obj.string("color")?.trim(),
                    italic = obj.boolean("italic") ?: false,
                )
            } else {
                null
            }
        }
        "image" -> {
            val fileId = obj.string("fileId")?.trim().orEmpty()
            if (fileId.isNotEmpty()) {
                val alt = obj.string("alt")?.trim()?.ifEmpty { "公告图片" } ?: "公告图片"
                val rawUrl = obj.string("url")?.trim().orEmpty()
                val url = if (isAllowedAnnouncementUrl(rawUrl)) rawUrl else null
                AnnouncementBlock.Image(fileId = fileId, alt = alt, url = url)
            } else {
                null
            }
        }
        "highlight" -> {
            val text = obj.string("text")
            val color = obj.string("color")?.trim().orEmpty()
            if (!text.isNullOrEmpty() && color.isNotEmpty()) {
                val action = parseAnnouncementAction(obj.get("action"))
                AnnouncementBlock.Highlight(color = color, text = text, action = action, actionLabel = obj.string("actionLabel"))
            } else {
                null
            }
        }
        else -> null
    }
}

fun parseAnnouncementContent(raw: AnnouncementContent): AnnouncementContent {
    if (raw.schemaVersion != 2) {
        return AnnouncementContent(schemaVersion = 2, blocks = listOf(AnnouncementBlock.Text("暂无公告")))
    }
    val filtered = raw.blocks.mapNotNull { block ->
        when (block) {
            is AnnouncementBlock.Text -> {
                if (block.text.isNotEmpty()) block else null
            }
            is AnnouncementBlock.Image -> {
                if (block.fileId.isNotEmpty()) {
                    val validUrl = block.url?.takeIf { isAllowedAnnouncementUrl(it) }
                    block.copy(url = validUrl)
                } else null
            }
            is AnnouncementBlock.Highlight -> {
                if (block.text.isNotEmpty()) {
                    block.copy(action = block.action?.takeIf { announcementOperation(it) != null })
                } else null
            }
        }
    }
    return if (filtered.isNotEmpty()) {
        AnnouncementContent(schemaVersion = 2, blocks = filtered)
    } else {
        AnnouncementContent(schemaVersion = 2, blocks = listOf(AnnouncementBlock.Text("暂无公告")))
    }
}

fun announcementPreview(content: AnnouncementContent): String {
    val normalized = parseAnnouncementContent(content)
    val sb = StringBuilder()
    for (block in normalized.blocks) {
        when (block) {
            is AnnouncementBlock.Text -> sb.append(block.text)
            is AnnouncementBlock.Highlight -> sb.append(block.text)
            is AnnouncementBlock.Image -> sb.append("【图片】")
        }
    }
    val result = sb.toString().replace("\r\n", "\n").trim()
    return result.ifEmpty { "暂无公告" }
}

private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.boolean(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

class AnnouncementActionAdapter : JsonDeserializer<PmActionBinding> {
    override fun deserialize(
        json: JsonElement?,
        typeOfT: Type?,
        context: JsonDeserializationContext?,
    ): PmActionBinding? = parseAnnouncementAction(json)
}

class AnnouncementContentAdapter : JsonDeserializer<AnnouncementContent>, JsonSerializer<AnnouncementContent> {
    override fun deserialize(
        json: JsonElement?,
        typeOfT: Type?,
        context: JsonDeserializationContext?,
    ): AnnouncementContent {
        if (json == null || !json.isJsonObject) {
            return AnnouncementContent(schemaVersion = 2, blocks = listOf(AnnouncementBlock.Text("暂无公告")))
        }
        val obj = json.asJsonObject
        val schemaVersion = obj.get("schemaVersion")?.asInt ?: 0
        if (schemaVersion != 2) {
            return AnnouncementContent(schemaVersion = 2, blocks = listOf(AnnouncementBlock.Text("暂无公告")))
        }
        val blocksArray = obj.getAsJsonArray("blocks")
        if (blocksArray == null || blocksArray.size() == 0) {
            return AnnouncementContent(schemaVersion = 2, blocks = listOf(AnnouncementBlock.Text("暂无公告")))
        }
        val blocks = mutableListOf<AnnouncementBlock>()
        for (element in blocksArray) {
            parseAnnouncementBlock(element)?.let { blocks.add(it) }
        }
        return if (blocks.isNotEmpty()) {
            AnnouncementContent(schemaVersion = 2, blocks = blocks)
        } else {
            AnnouncementContent(schemaVersion = 2, blocks = listOf(AnnouncementBlock.Text("暂无公告")))
        }
    }

    override fun serialize(
        src: AnnouncementContent?,
        typeOfSrc: Type?,
        context: JsonSerializationContext?,
    ): JsonElement {
        val root = JsonObject()
        root.addProperty("schemaVersion", src?.schemaVersion ?: 2)
        val array = com.google.gson.JsonArray()
        src?.blocks?.forEach { block ->
            val blockObj = JsonObject()
            when (block) {
                is AnnouncementBlock.Text -> {
                    blockObj.addProperty("type", "text")
                    blockObj.addProperty("text", block.text)
                    if (block.bold) blockObj.addProperty("bold", true)
                    if (block.italic) blockObj.addProperty("italic", true)
                    block.color?.let { blockObj.addProperty("color", it) }
                }
                is AnnouncementBlock.Image -> {
                    blockObj.addProperty("type", "image")
                    blockObj.addProperty("fileId", block.fileId)
                    blockObj.addProperty("alt", block.alt)
                    block.url?.let { blockObj.addProperty("url", it) }
                }
                is AnnouncementBlock.Highlight -> {
                    blockObj.addProperty("type", "highlight")
                    blockObj.addProperty("color", block.color)
                    blockObj.addProperty("text", block.text)
                    val a = block.action
                    if (a == null) blockObj.add("action", com.google.gson.JsonNull.INSTANCE)
                    else {
                        val actionObj = JsonObject()
                        actionObj.addProperty("default", a.default)
                        a.overrides?.let { overrides ->
                            val obj = JsonObject()
                            overrides.forEach { (platform, uri) -> obj.addProperty(platform, uri) }
                            actionObj.add("overrides", obj)
                        }
                        blockObj.add("action", actionObj)
                    }
                    block.actionLabel?.let { blockObj.addProperty("actionLabel", it) }
                }
            }
            array.add(blockObj)
        }
        root.add("blocks", array)
        return root
    }
}
