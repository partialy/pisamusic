package cn.partialy.pm.ui.discover.nativeui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.databinding.ItemDiscoverBannerBinding
import cn.partialy.pm.databinding.ItemDiscoverCheckinBinding
import cn.partialy.pm.databinding.ItemDiscoverFaqBinding
import cn.partialy.pm.databinding.ItemDiscoverHotKeywordsBinding
import cn.partialy.pm.databinding.ItemDiscoverListenTogetherBinding
import cn.partialy.pm.databinding.ItemDiscoverListeningBinding
import cn.partialy.pm.databinding.ItemDiscoverNewSongsBinding
import cn.partialy.pm.databinding.ItemDiscoverNoticesBinding
import cn.partialy.pm.databinding.ItemDiscoverServiceGridBinding
import cn.partialy.pm.model.DiscoverServiceEntryDto
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.discover.nativeui.holders.BannerCarouselHolder
import cn.partialy.pm.ui.discover.nativeui.holders.CheckinQuotaHolder
import cn.partialy.pm.ui.discover.nativeui.holders.FaqQuickHolder
import cn.partialy.pm.ui.discover.nativeui.holders.HotKeywordsHolder
import cn.partialy.pm.ui.discover.nativeui.holders.ListenTogetherHolder
import cn.partialy.pm.ui.discover.nativeui.holders.ListeningDigestHolder
import cn.partialy.pm.ui.discover.nativeui.holders.NewSongsHolder
import cn.partialy.pm.ui.discover.nativeui.holders.NoticeStripHolder
import cn.partialy.pm.ui.discover.nativeui.holders.ServiceGridHolder

internal interface DiscoverBlockCallbacks {
    fun onLoginClick()
    fun onCheckinClick()
    fun onCheckinHistoryClick()
    fun onNoticeClick(notice: cn.partialy.pm.model.DiscoverNoticeDto)
    fun onActionClick(action: PmActionBinding?)
    fun onListeningDetailClick()
    fun onCreateListenTogetherRoom()
    fun onJoinListenTogetherByCode()
    fun onScanListenTogetherRoom()
    fun isServiceBadgeVisible(entry: DiscoverServiceEntryDto): Boolean
    fun onServiceEntryClick(entry: DiscoverServiceEntryDto)
    fun onHotKeywordClick(keyword: String)
    fun onSearchClick()
    fun onNewSongSourceFilterClick(source: String)
    fun onPlayAllNewSongs(songs: List<SongInfo>)
    fun onPlayNewSong(song: SongInfo, queue: List<SongInfo>)
    fun onToggleFaq(faqId: String)
}

internal class DiscoverNativeAdapter(
    private val callbacks: DiscoverBlockCallbacks,
) : ListAdapter<DiscoverBlockItem, RecyclerView.ViewHolder>(DIFF_CALLBACK) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is DiscoverBlockItem.CheckinQuota -> TYPE_CHECKIN
        is DiscoverBlockItem.NoticeStrip -> TYPE_NOTICES
        is DiscoverBlockItem.AdminBanner -> TYPE_BANNER
        is DiscoverBlockItem.ListeningDigest -> TYPE_LISTENING
        is DiscoverBlockItem.ListenTogether -> TYPE_LISTEN_TOGETHER
        is DiscoverBlockItem.ServiceGrid -> TYPE_SERVICE_GRID
        is DiscoverBlockItem.HotKeywords -> TYPE_HOT_KEYWORDS
        is DiscoverBlockItem.NewSongs -> TYPE_NEW_SONGS
        is DiscoverBlockItem.FaqQuick -> TYPE_FAQ
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_CHECKIN -> CheckinQuotaHolder(
                ItemDiscoverCheckinBinding.inflate(inflater, parent, false),
                onLoginClick = callbacks::onLoginClick,
                onCheckinClick = callbacks::onCheckinClick,
                onHistoryClick = callbacks::onCheckinHistoryClick,
            )
            TYPE_NOTICES -> NoticeStripHolder(
                ItemDiscoverNoticesBinding.inflate(inflater, parent, false),
                onNoticeClick = callbacks::onNoticeClick,
            )
            TYPE_BANNER -> BannerCarouselHolder(
                ItemDiscoverBannerBinding.inflate(inflater, parent, false),
                onBannerClick = callbacks::onActionClick,
            )
            TYPE_LISTENING -> ListeningDigestHolder(
                ItemDiscoverListeningBinding.inflate(inflater, parent, false),
                onDetailClick = callbacks::onListeningDetailClick,
                onLoginClick = callbacks::onLoginClick,
            )
            TYPE_LISTEN_TOGETHER -> ListenTogetherHolder(
                ItemDiscoverListenTogetherBinding.inflate(inflater, parent, false),
                onCreateRoomClick = callbacks::onCreateListenTogetherRoom,
                onJoinCodeClick = callbacks::onJoinListenTogetherByCode,
                onScanClick = callbacks::onScanListenTogetherRoom,
            )
            TYPE_SERVICE_GRID -> ServiceGridHolder(
                ItemDiscoverServiceGridBinding.inflate(inflater, parent, false),
                isBadgeVisible = callbacks::isServiceBadgeVisible,
                onEntryClick = callbacks::onServiceEntryClick,
            )
            TYPE_HOT_KEYWORDS -> HotKeywordsHolder(
                ItemDiscoverHotKeywordsBinding.inflate(inflater, parent, false),
                onKeywordClick = callbacks::onHotKeywordClick,
                onSearchClick = callbacks::onSearchClick,
            )
            TYPE_NEW_SONGS -> NewSongsHolder(
                ItemDiscoverNewSongsBinding.inflate(inflater, parent, false),
                onSourceFilterClick = callbacks::onNewSongSourceFilterClick,
                onPlayAllClick = callbacks::onPlayAllNewSongs,
                onSongClick = callbacks::onPlayNewSong,
            )
            TYPE_FAQ -> FaqQuickHolder(
                ItemDiscoverFaqBinding.inflate(inflater, parent, false),
                onToggleFaq = callbacks::onToggleFaq,
                onViewAllClick = callbacks::onActionClick,
            )
            else -> error("Unsupported viewType=$viewType")
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is DiscoverBlockItem.CheckinQuota -> (holder as CheckinQuotaHolder).bind(item)
            is DiscoverBlockItem.NoticeStrip -> (holder as NoticeStripHolder).bind(item)
            is DiscoverBlockItem.AdminBanner -> (holder as BannerCarouselHolder).bind(item)
            is DiscoverBlockItem.ListeningDigest -> (holder as ListeningDigestHolder).bind(item)
            is DiscoverBlockItem.ListenTogether -> (holder as ListenTogetherHolder).bind()
            is DiscoverBlockItem.ServiceGrid -> (holder as ServiceGridHolder).bind(item)
            is DiscoverBlockItem.HotKeywords -> (holder as HotKeywordsHolder).bind(item)
            is DiscoverBlockItem.NewSongs -> (holder as NewSongsHolder).bind(item)
            is DiscoverBlockItem.FaqQuick -> (holder as FaqQuickHolder).bind(item)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is BannerCarouselHolder) {
            holder.unbind()
        }
    }

    private companion object {
        const val TYPE_CHECKIN = 1
        const val TYPE_NOTICES = 2
        const val TYPE_BANNER = 3
        const val TYPE_LISTENING = 4
        const val TYPE_LISTEN_TOGETHER = 5
        const val TYPE_SERVICE_GRID = 6
        const val TYPE_HOT_KEYWORDS = 7
        const val TYPE_NEW_SONGS = 8
        const val TYPE_FAQ = 9

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<DiscoverBlockItem>() {
            override fun areItemsTheSame(oldItem: DiscoverBlockItem, newItem: DiscoverBlockItem): Boolean =
                oldItem.stableId == newItem.stableId

            override fun areContentsTheSame(oldItem: DiscoverBlockItem, newItem: DiscoverBlockItem): Boolean =
                oldItem == newItem
        }
    }
}
