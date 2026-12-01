package cn.partialy.pm.announcement

import cn.partialy.pm.action.PmActionBinding
import com.google.gson.annotations.JsonAdapter
import cn.partialy.pm.model.AnnouncementItem

const val ANNOUNCEMENT_VERSION = 3

@JsonAdapter(AnnouncementContentAdapter::class)
data class AnnouncementContent(
    val schemaVersion: Int = 2,
    val blocks: List<AnnouncementBlock> = emptyList(),
)

sealed interface AnnouncementBlock {
    data class Text(
        val text: String,
        val bold: Boolean = false,
        val color: String? = null,
        val italic: Boolean = false,
    ) : AnnouncementBlock

    data class Image(
        val fileId: String,
        val alt: String = "公告图片",
        val url: String? = null,
    ) : AnnouncementBlock

    data class Highlight(
        val color: String,
        val text: String,
        val action: PmActionBinding? = null,
        val actionLabel: String? = null,
    ) : AnnouncementBlock
}

data class AnnouncementFeedState(
    val loading: Boolean = false,
    val error: String? = null,
    val announcements: List<AnnouncementItem> = emptyList(),
)
