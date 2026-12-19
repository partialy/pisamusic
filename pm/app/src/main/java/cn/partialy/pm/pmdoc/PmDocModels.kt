package cn.partialy.pm.pmdoc

import cn.partialy.pm.action.PmActionBinding
import com.google.gson.annotations.JsonAdapter

@JsonAdapter(PmDocGsonAdapter::class)
data class PmDoc(
    val schemaVersion: Int = PmDocSchema.VERSION,
    val blocks: List<PmDocBlock> = emptyList(),
)

sealed interface PmDocLinkTarget {
    data class Action(val binding: PmActionBinding) : PmDocLinkTarget
    data class External(val url: String) : PmDocLinkTarget
}

sealed interface PmDocInline {
    val text: String
    val bold: Boolean
    val tone: String?

    data class Text(
        override val text: String,
        override val bold: Boolean = false,
        val italic: Boolean = false,
        override val tone: String? = null,
    ) : PmDocInline

    data class Link(
        override val text: String,
        val target: PmDocLinkTarget,
        override val bold: Boolean = false,
        override val tone: String? = null,
    ) : PmDocInline
}

data class PmDocCalloutAction(
    val label: String,
    val binding: PmActionBinding,
)

data class PmDocKvItem(
    val label: String,
    val value: String,
    val accent: Boolean = false,
)

data class PmDocActionItem(
    val label: String,
    val binding: PmActionBinding,
)

sealed interface PmDocBlock {
    data class Paragraph(
        val inlines: List<PmDocInline>,
    ) : PmDocBlock

    data class Image(
        val fileId: String,
        val alt: String = "",
        val url: String? = null,
        val aspectRatio: Float? = null,
    ) : PmDocBlock

    data class Heading(
        val level: Int = 3,
        val text: String,
    ) : PmDocBlock

    data class ListBlock(
        val ordered: Boolean = false,
        val items: List<List<PmDocInline>>,
    ) : PmDocBlock

    data class Callout(
        val tone: String = "amber",
        val text: String,
        val action: PmDocCalloutAction? = null,
    ) : PmDocBlock

    data class KvCard(
        val tone: String = "emerald",
        val items: List<PmDocKvItem>,
    ) : PmDocBlock

    data class ActionBar(
        val actions: List<PmDocActionItem>,
    ) : PmDocBlock

    data object Divider : PmDocBlock
}
