package cn.partialy.pm.announcement

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionProtocol
import cn.partialy.pm.pmdoc.PmDoc
import cn.partialy.pm.pmdoc.PmDocParser
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import java.lang.reflect.Type

fun announcementOperation(action: PmActionBinding?): String? =
    runCatching {
        action?.select("android")
            ?.let(PmActionProtocol::parse)
            ?.takeIf { PmActionProtocol.supports(it, "android") }
            ?.operation
    }.getOrNull()

fun parseAnnouncementAction(json: JsonElement?): PmActionBinding? =
    PmDocParser.parseActionBinding(json)?.takeIf { announcementOperation(it) != null }

fun announcementPreview(content: PmDoc?): String =
    PmDocParser.extractPreview(content, fallback = "暂无公告")

class AnnouncementActionAdapter : JsonDeserializer<PmActionBinding> {
    override fun deserialize(
        json: JsonElement?,
        typeOfT: Type?,
        context: JsonDeserializationContext?,
    ): PmActionBinding? = parseAnnouncementAction(json)
}
