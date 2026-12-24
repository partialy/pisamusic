package cn.partialy.pm.pmdoc

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionProtocol
import cn.partialy.pm.action.PmActionRegistry
import cn.partialy.pm.action.PmPageActionRouter
import cn.partialy.pm.action.PmSettingActionRouter
import com.google.gson.JsonArray
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import java.lang.reflect.Type
import java.net.URI

object PmDocParser {

    private val LINK_OPERATIONS = setOf("open_url", "open_page", "open_setting", "open_faq", "join_room", "open_share")

    // 历史公告迁移会把上传文件名写入 alt，客户端展示时不应把文件名当作图片说明
    private val IMAGE_FILE_NAME_PATTERN = Regex(
        """^[\w\p{IsHan}.\-_()\[\] ]+\.(?:png|jpe?g|webp|gif|bmp|svg|avif|heic|tiff?)$""",
        RegexOption.IGNORE_CASE,
    )

    internal fun visibleImageCaption(raw: String?): String {
        val alt = raw?.trim().orEmpty()
        return if (IMAGE_FILE_NAME_PATTERN.matches(alt)) "" else alt
    }

    fun plainTextDoc(text: String): PmDoc {
        val trimmed = text.trim()
        return if (trimmed.isEmpty()) {
            PmDoc(schemaVersion = PmDocSchema.VERSION, blocks = emptyList())
        } else {
            PmDoc(
                schemaVersion = PmDocSchema.VERSION,
                blocks = listOf(PmDocBlock.Paragraph(listOf(PmDocInline.Text(text = trimmed)))),
            )
        }
    }

    fun isSafeHttpsUrl(raw: String?): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value.length > 2048) return false
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null
    }

    fun isAndroidActionSupportedUri(uri: String): Boolean = runCatching {
        val action = PmActionProtocol.parse(uri)
        if (!PmActionProtocol.supports(action, "android")) return@runCatching false
        if (!PmActionRegistry.isRegisteredOperation(action.operation)) return@runCatching false
        when (action.operation) {
            "open_page" -> PmPageActionRouter.supports(action.params["page"])
            "open_setting" -> PmSettingActionRouter.supports(action.params["section"], action.params["item"])
            else -> true
        }
    }.getOrDefault(false)

    fun parseActionBinding(json: JsonElement?): PmActionBinding? {
        if (json == null || !json.isJsonObject) return null
        return runCatching {
            val obj = json.asJsonObject
            val defaultUri = obj.stringOrNull("default") ?: return null
            PmActionProtocol.parse(defaultUri)
            val overrides = obj.get("overrides")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()
                ?.associate { (platform, value) ->
                    require(platform == "android" || platform == "desktop")
                    val uri = value.asString
                    require(PmActionProtocol.supports(PmActionProtocol.parse(uri), platform))
                    platform to uri
                }
            PmActionBinding(defaultUri, overrides)
        }.getOrNull()
    }

    fun androidOperation(binding: PmActionBinding?): String? = runCatching {
        val uri = binding?.select("android") ?: return@runCatching null
        if (!isAndroidActionSupportedUri(uri)) return@runCatching null
        PmActionProtocol.parse(uri).operation
    }.getOrNull()

    fun shouldUnderlineAction(binding: PmActionBinding?): Boolean =
        androidOperation(binding) in LINK_OPERATIONS

    fun isCopyAction(binding: PmActionBinding?): Boolean =
        androidOperation(binding) == "copy_text"

    fun parse(json: JsonElement?): PmDoc {
        if (json == null || !json.isJsonObject) return PmDoc()
        val obj = json.asJsonObject
        val version = obj.intOrNull("schemaVersion") ?: 0
        if (version != PmDocSchema.VERSION) return PmDoc()
        val arr = obj.get("blocks")?.takeIf { it.isJsonArray }?.asJsonArray ?: return PmDoc()
        val blocks = ArrayList<PmDocBlock>(arr.size())
        for (el in arr) {
            parseBlock(el)?.let { blocks.add(it) }
        }
        return PmDoc(schemaVersion = PmDocSchema.VERSION, blocks = blocks)
    }

    private fun parseBlock(el: JsonElement?): PmDocBlock? {
        if (el == null || !el.isJsonObject) return null
        val obj = el.asJsonObject
        return when (obj.stringOrNull("type")?.trim()) {
            "paragraph" -> {
                val inlines = parseInlines(obj.get("inlines"))
                if (inlines.isNotEmpty()) PmDocBlock.Paragraph(inlines) else null
            }
            "image" -> {
                val fileId = obj.stringOrNull("fileId")?.trim().orEmpty()
                if (fileId.isEmpty()) return null
                val alt = visibleImageCaption(obj.stringOrNull("alt"))
                val url = obj.stringOrNull("url")?.trim()?.takeIf { isSafeHttpsUrl(it) }
                val ratio = obj.floatOrNull("aspectRatio")?.takeIf { it > 0.1f && it <= 10f }
                PmDocBlock.Image(fileId = fileId, alt = alt, url = url, aspectRatio = ratio)
            }
            "heading" -> {
                val text = obj.stringOrNull("text")?.trim().orEmpty()
                if (text.isEmpty()) return null
                val level = if (obj.intOrNull("level") == 2) 2 else 3
                PmDocBlock.Heading(level = level, text = text)
            }
            "list" -> {
                val itemsArr = obj.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
                val items = ArrayList<List<PmDocInline>>(itemsArr.size())
                for (itemEl in itemsArr) {
                    val inlines = parseInlines(itemEl)
                    if (inlines.isNotEmpty()) items.add(inlines)
                }
                if (items.isNotEmpty()) {
                    PmDocBlock.ListBlock(ordered = obj.boolOrNull("ordered") == true, items = items)
                } else null
            }
            "callout" -> {
                val text = obj.stringOrNull("text")?.trim().orEmpty()
                if (text.isEmpty()) return null
                val tone = obj.stringOrNull("tone")?.takeIf { it in PmDocSchema.VALID_CARD_TONES } ?: "amber"
                val actionObj = obj.get("action")?.takeIf { it.isJsonObject }?.asJsonObject
                val action = actionObj?.let { ao ->
                    val label = ao.stringOrNull("label")?.trim().orEmpty()
                    val binding = parseActionBinding(ao.get("binding"))
                    if (label.isNotEmpty() && binding != null) PmDocCalloutAction(label, binding) else null
                }
                PmDocBlock.Callout(tone = tone, text = text, action = action)
            }
            "kv_card" -> {
                val tone = obj.stringOrNull("tone")?.takeIf { it in PmDocSchema.VALID_CARD_TONES } ?: "emerald"
                val itemsArr = obj.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
                val items = ArrayList<PmDocKvItem>(itemsArr.size())
                for (itEl in itemsArr) {
                    val itObj = itEl?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val label = itObj.stringOrNull("label")?.trim().orEmpty()
                    val value = itObj.stringOrNull("value")?.trim().orEmpty()
                    if (label.isNotEmpty() && value.isNotEmpty()) {
                        items.add(PmDocKvItem(label = label, value = value, accent = itObj.boolOrNull("accent") == true))
                    }
                }
                if (items.isNotEmpty()) PmDocBlock.KvCard(tone = tone, items = items) else null
            }
            "action_bar" -> {
                val actionsArr = obj.get("actions")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
                val actions = ArrayList<PmDocActionItem>(actionsArr.size())
                for (actEl in actionsArr) {
                    val actObj = actEl?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val label = actObj.stringOrNull("label")?.trim().orEmpty()
                    val binding = parseActionBinding(actObj.get("binding"))
                    if (label.isNotEmpty() && binding != null) {
                        actions.add(PmDocActionItem(label = label, binding = binding))
                    }
                }
                if (actions.isNotEmpty()) PmDocBlock.ActionBar(actions = actions) else null
            }
            "divider" -> PmDocBlock.Divider
            // 未来未知块静默跳过，保证向前兼容
            else -> null
        }
    }

    private fun parseInlines(el: JsonElement?): List<PmDocInline> {
        val arr = el?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        val result = ArrayList<PmDocInline>(arr.size())
        for (item in arr) {
            val obj = item?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val tone = obj.stringOrNull("tone")?.takeIf { it in PmDocSchema.VALID_TONES }
            val bold = obj.boolOrNull("bold") == true
            when (obj.stringOrNull("type")?.trim()) {
                "text" -> {
                    val text = obj.stringOrNull("text").orEmpty()
                    if (text.isNotEmpty()) {
                        result.add(
                            PmDocInline.Text(
                                text = text,
                                bold = bold,
                                italic = obj.boolOrNull("italic") == true,
                                tone = tone,
                            ),
                        )
                    }
                }
                "link" -> {
                    val text = obj.stringOrNull("text").orEmpty()
                    val targetObj = obj.get("target")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val target: PmDocLinkTarget? = when (targetObj.stringOrNull("kind")) {
                        "action" -> parseActionBinding(targetObj.get("binding"))?.let { PmDocLinkTarget.Action(it) }
                        "external" -> targetObj.stringOrNull("url")?.trim()?.takeIf { isSafeHttpsUrl(it) }
                            ?.let { PmDocLinkTarget.External(it) }
                        else -> null
                    }
                    if (text.isNotEmpty() && target != null) {
                        result.add(PmDocInline.Link(text = text, target = target, bold = bold, tone = tone))
                    }
                }
            }
        }
        return result
    }

    fun extractPlainText(doc: PmDoc?): String {
        if (doc == null || doc.blocks.isEmpty()) return ""
        val parts = ArrayList<String>()
        for (block in doc.blocks) {
            when (block) {
                is PmDocBlock.Paragraph -> parts.add(block.inlines.joinToString("") { it.text })
                is PmDocBlock.Heading -> parts.add(block.text)
                is PmDocBlock.ListBlock -> parts.add(block.items.joinToString("；") { it.joinToString("") { i -> i.text } })
                is PmDocBlock.Callout -> parts.add(block.text)
                is PmDocBlock.KvCard -> parts.add(block.items.joinToString(" · ") { "${it.label} ${it.value}" })
                is PmDocBlock.Image -> visibleImageCaption(block.alt).takeIf { it.isNotBlank() }?.let(parts::add)
                is PmDocBlock.ActionBar, PmDocBlock.Divider -> Unit
            }
        }
        return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    fun extractPreview(doc: PmDoc?, fallback: String = "暂无公告"): String {
        val plain = extractPlainText(doc)
        if (plain.isNotEmpty()) return plain
        if (doc?.blocks?.any { it is PmDocBlock.Image } == true) return "【图片】"
        return fallback
    }

    internal fun serialize(doc: PmDoc?): JsonElement {
        val root = JsonObject()
        root.addProperty("schemaVersion", doc?.schemaVersion ?: PmDocSchema.VERSION)
        val blocksArr = JsonArray()
        doc?.blocks?.forEach { block ->
            val obj = JsonObject()
            when (block) {
                is PmDocBlock.Paragraph -> {
                    obj.addProperty("type", "paragraph")
                    obj.add("inlines", serializeInlines(block.inlines))
                }
                is PmDocBlock.Image -> {
                    obj.addProperty("type", "image")
                    obj.addProperty("fileId", block.fileId)
                    obj.addProperty("alt", block.alt)
                    block.url?.let { obj.addProperty("url", it) }
                    block.aspectRatio?.let { obj.addProperty("aspectRatio", it) }
                }
                is PmDocBlock.Heading -> {
                    obj.addProperty("type", "heading")
                    obj.addProperty("level", block.level)
                    obj.addProperty("text", block.text)
                }
                is PmDocBlock.ListBlock -> {
                    obj.addProperty("type", "list")
                    if (block.ordered) obj.addProperty("ordered", true)
                    val itemsArr = JsonArray()
                    block.items.forEach { itemsArr.add(serializeInlines(it)) }
                    obj.add("items", itemsArr)
                }
                is PmDocBlock.Callout -> {
                    obj.addProperty("type", "callout")
                    obj.addProperty("tone", block.tone)
                    obj.addProperty("text", block.text)
                    block.action?.let { act ->
                        val ao = JsonObject()
                        ao.addProperty("label", act.label)
                        ao.add("binding", serializeBinding(act.binding))
                        obj.add("action", ao)
                    }
                }
                is PmDocBlock.KvCard -> {
                    obj.addProperty("type", "kv_card")
                    obj.addProperty("tone", block.tone)
                    val arr = JsonArray()
                    block.items.forEach { itItem ->
                        val io = JsonObject()
                        io.addProperty("label", itItem.label)
                        io.addProperty("value", itItem.value)
                        if (itItem.accent) io.addProperty("accent", true)
                        arr.add(io)
                    }
                    obj.add("items", arr)
                }
                is PmDocBlock.ActionBar -> {
                    obj.addProperty("type", "action_bar")
                    val arr = JsonArray()
                    block.actions.forEach { act ->
                        val ao = JsonObject()
                        ao.addProperty("label", act.label)
                        ao.add("binding", serializeBinding(act.binding))
                        arr.add(ao)
                    }
                    obj.add("actions", arr)
                }
                PmDocBlock.Divider -> obj.addProperty("type", "divider")
            }
            blocksArr.add(obj)
        }
        root.add("blocks", blocksArr)
        return root
    }

    private fun serializeInlines(inlines: List<PmDocInline>): JsonArray {
        val arr = JsonArray()
        inlines.forEach { inline ->
            val obj = JsonObject()
            when (inline) {
                is PmDocInline.Text -> {
                    obj.addProperty("type", "text")
                    obj.addProperty("text", inline.text)
                    if (inline.bold) obj.addProperty("bold", true)
                    if (inline.italic) obj.addProperty("italic", true)
                    inline.tone?.let { obj.addProperty("tone", it) }
                }
                is PmDocInline.Link -> {
                    obj.addProperty("type", "link")
                    obj.addProperty("text", inline.text)
                    if (inline.bold) obj.addProperty("bold", true)
                    inline.tone?.let { obj.addProperty("tone", it) }
                    val targetObj = JsonObject()
                    when (val t = inline.target) {
                        is PmDocLinkTarget.Action -> {
                            targetObj.addProperty("kind", "action")
                            targetObj.add("binding", serializeBinding(t.binding))
                        }
                        is PmDocLinkTarget.External -> {
                            targetObj.addProperty("kind", "external")
                            targetObj.addProperty("url", t.url)
                        }
                    }
                    obj.add("target", targetObj)
                }
            }
            arr.add(obj)
        }
        return arr
    }

    private fun serializeBinding(binding: PmActionBinding): JsonObject {
        val obj = JsonObject()
        obj.addProperty("default", binding.default)
        binding.overrides?.takeIf { it.isNotEmpty() }?.let { map ->
            val ov = JsonObject()
            map.forEach { (k, v) -> ov.addProperty(k, v) }
            obj.add("overrides", ov)
        }
        return obj
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.boolOrNull(key: String): Boolean? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

    private fun JsonObject.intOrNull(key: String): Int? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt }.getOrNull()

    private fun JsonObject.floatOrNull(key: String): Float? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asFloat }.getOrNull()
}

class PmDocGsonAdapter : JsonDeserializer<PmDoc>, JsonSerializer<PmDoc> {
    override fun deserialize(
        json: JsonElement?,
        typeOfT: Type?,
        context: JsonDeserializationContext?,
    ): PmDoc = PmDocParser.parse(json)

    override fun serialize(
        src: PmDoc?,
        typeOfSrc: Type?,
        context: JsonSerializationContext?,
    ): JsonElement = PmDocParser.serialize(src)
}
