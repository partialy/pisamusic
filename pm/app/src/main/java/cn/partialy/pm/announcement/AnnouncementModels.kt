package cn.partialy.pm.announcement

import cn.partialy.pm.model.AnnouncementItem
import cn.partialy.pm.pmdoc.PmDoc

const val ANNOUNCEMENT_VERSION = 3

typealias AnnouncementContent = PmDoc

data class AnnouncementFeedState(
    val loading: Boolean = false,
    val error: String? = null,
    val announcements: List<AnnouncementItem> = emptyList(),
)
