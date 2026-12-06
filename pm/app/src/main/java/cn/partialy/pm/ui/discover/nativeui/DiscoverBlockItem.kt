package cn.partialy.pm.ui.discover.nativeui

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.download.quota.SongDownloadQuotaSnapshot
import cn.partialy.pm.listening.ListeningSummary
import cn.partialy.pm.listening.ListeningTrackStatDto
import cn.partialy.pm.model.DiscoverBannerConfigDto
import cn.partialy.pm.model.DiscoverFaqDto
import cn.partialy.pm.model.DiscoverModuleIds
import cn.partialy.pm.model.DiscoverNoticeDto
import cn.partialy.pm.model.DiscoverServiceEntryDto
import cn.partialy.pm.network.checkin.CheckinStatusDto
import cn.partialy.pm.ui.search.SearchHotItem

sealed interface DiscoverBlockItem {
    val stableId: String

    data class CheckinQuota(
        val loggedIn: Boolean,
        val status: CheckinStatusDto?,
        val quota: SongDownloadQuotaSnapshot?,
        val submitting: Boolean,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.CHECKIN_QUOTA
    }

    data class NoticeStrip(
        val notices: List<DiscoverNoticeDto>,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.NOTICE_STRIP
    }

    data class AdminBanner(
        val banner: DiscoverBannerConfigDto,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.ADMIN_BANNER
    }

    data class ListeningDigest(
        val loggedIn: Boolean,
        val summary: ListeningSummary?,
        val tracks: List<ListeningTrackStatDto>,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.LISTENING_DIGEST
    }

    data object ListenTogether : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.LISTEN_TOGETHER
    }

    data class ServiceGrid(
        val entries: List<DiscoverServiceEntryDto>,
        val badgeRefreshEpoch: Long,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.SERVICE_GRID
    }

    data class HotKeywords(
        val keywords: List<SearchHotItem>,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.HOT_KEYWORDS
    }

    data class NewSongs(
        val songs: List<DiscoverNewSongItem>,
        val selectedSource: String,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.NEW_SONGS
    }

    data class FaqQuick(
        val faqs: List<DiscoverFaqDto>,
        val expandedFaqId: String?,
        val moreAction: PmActionBinding?,
    ) : DiscoverBlockItem {
        override val stableId: String = DiscoverModuleIds.FAQ_QUICK
    }

    companion object {
        fun buildBlocks(state: DiscoverNativeUiState): List<DiscoverBlockItem> {
            val layout = state.layout
            val result = ArrayList<DiscoverBlockItem>(layout.modules.size)
            for (mod in layout.modules) {
                if (!mod.enabled) continue
                when (mod.id) {
                    DiscoverModuleIds.CHECKIN_QUOTA -> result.add(
                        CheckinQuota(
                            loggedIn = state.loggedIn,
                            status = state.checkinStatus,
                            quota = state.quota,
                            submitting = state.checkinSubmitting,
                        ),
                    )
                    DiscoverModuleIds.NOTICE_STRIP -> if (layout.notices.isNotEmpty()) {
                        result.add(NoticeStrip(layout.notices))
                    }
                    DiscoverModuleIds.ADMIN_BANNER -> if (layout.banner.items.isNotEmpty()) {
                        result.add(AdminBanner(layout.banner))
                    }
                    DiscoverModuleIds.LISTENING_DIGEST -> result.add(
                        ListeningDigest(
                            loggedIn = state.loggedIn,
                            summary = state.listeningSummary,
                            tracks = state.listeningTracks,
                        ),
                    )
                    DiscoverModuleIds.LISTEN_TOGETHER -> result.add(ListenTogether)
                    DiscoverModuleIds.SERVICE_GRID -> if (layout.serviceEntries.isNotEmpty()) {
                        result.add(ServiceGrid(layout.serviceEntries, state.badgeRefreshEpoch))
                    }
                    DiscoverModuleIds.HOT_KEYWORDS -> if (state.hotKeywords.isNotEmpty()) {
                        result.add(HotKeywords(state.hotKeywords))
                    }
                    DiscoverModuleIds.NEW_SONGS -> if (state.newSongs.isNotEmpty()) {
                        result.add(NewSongs(state.newSongs, state.selectedNewSongSource))
                    }
                    DiscoverModuleIds.FAQ_QUICK -> if (layout.faqs.isNotEmpty()) {
                        result.add(FaqQuick(layout.faqs, state.expandedFaqId, layout.faqMoreAction))
                    }
                }
            }
            return result
        }
    }
}
