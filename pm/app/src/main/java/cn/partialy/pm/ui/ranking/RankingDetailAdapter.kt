package cn.partialy.pm.ui.ranking

import android.animation.ValueAnimator
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import java.lang.ref.WeakReference
import androidx.core.graphics.ColorUtils
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemRankingDetailFooterBinding
import cn.partialy.pm.databinding.ItemRankingDetailHeroBinding
import cn.partialy.pm.databinding.ItemRankingTrackRowBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.ranking.RankingTrackItem
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowBannerView
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowConfig
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowIndicatorStyle
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowItem
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowShape

/**
 * 榜单详情顶部 Hero 展示状态。
 */
data class RankingHeroState(
    val title: String = "",
    val coverUrl: String = "",
    val metaText: String = "",
    val totalCount: Int = 0,
    val showIssuePill: Boolean = false,
    val issueLabel: String = "",
    val showRulePill: Boolean = false,
    val topPaddingPx: Int = 0,
    val bannerItems: List<PmCoverFlowItem> = emptyList(),
    val bannerTracks: List<RankingTrackItem> = emptyList(),
    val isCdMode: Boolean = false,
    val bannerResetToken: Int = 0,
)

/**
 * 榜单详情分页底栏状态（WY 不展示分页底栏）。
 */
enum class RankingFooterState {
    HIDDEN,
    LOAD_MORE,
    LOADING,
    DONE,
    ERROR,
}

/**
 * 榜单详情适配器：Hero（0，全宽 CoverFlow）+ 歌曲行（复用 `item_song_list.xml` + `SongListItemBinder`）+ 可选分页底栏。
 */
class RankingDetailAdapter(
    private val onPlayAllClick: () -> Unit,
    private val onMultiSelectClick: () -> Unit,
    private val onIssuePillClick: () -> Unit,
    private val onRulePillClick: () -> Unit,
    private val onBannerTrackClick: (RankingTrackItem) -> Unit,
    private val onSongClick: (SongInfo) -> Unit,
    private val onSongLongClick: (SongInfo) -> Unit,
    private val isSongLiked: (SongInfo) -> Boolean,
    private val onLoveClick: (SongInfo) -> Unit,
    private val onMoreClick: (SongInfo) -> Unit,
    private val onLoadMoreClick: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), SongListPlaybackStateTarget {

    private var heroState = RankingHeroState()
    private var tracks: List<RankingTrackItem> = emptyList()
    private var cachedSongs: List<SongInfo> = emptyList()
    private var footerState = RankingFooterState.HIDDEN
    private var footerTotalCount = 0
    private var playbackState = SongListPlaybackState()
    private var highlightedSongKey: String? = null
    private var highlightToken: Int = 0
    private var heroBannerRef: WeakReference<PmCoverFlowBannerView>? = null
    private var heroAutoScrollAllowed: Boolean = true

    val currentSongs: List<SongInfo>
        get() = cachedSongs

    val hasSongs: Boolean
        get() = tracks.isNotEmpty()

    fun setHeroBannerAutoScrollAllowed(allowed: Boolean) {
        if (heroAutoScrollAllowed == allowed) return
        heroAutoScrollAllowed = allowed
        heroBannerRef?.get()?.let { banner ->
            if (allowed) banner.resumeAutoScroll() else banner.pauseAutoScroll()
        }
    }

    fun releaseHeroBanner() {
        heroBannerRef?.get()?.release()
        heroBannerRef = null
    }

    fun updateHero(next: RankingHeroState) {
        if (heroState == next) return
        heroState = next
        notifyItemChanged(0, PAYLOAD_HERO_UPDATE)
    }

    /**
     * 仅更新歌曲与底栏区间，避免重绑 position 0 的 CoverFlow 造成滚动进度重置或闪烁。
     */
    fun submitTracks(
        nextTracks: List<RankingTrackItem>,
        nextFooterState: RankingFooterState,
        totalCount: Int,
    ) {
        if (tracks == nextTracks && footerState == nextFooterState && footerTotalCount == totalCount) {
            return
        }
        val oldTailCount = tracks.size + if (footerState == RankingFooterState.HIDDEN) 0 else 1
        tracks = nextTracks
        cachedSongs = nextTracks.map { it.song }
        footerState = nextFooterState
        footerTotalCount = totalCount
        val newTailCount = tracks.size + if (footerState == RankingFooterState.HIDDEN) 0 else 1

        val commonCount = minOf(oldTailCount, newTailCount)
        if (commonCount > 0) {
            notifyItemRangeChanged(1, commonCount)
        }
        when {
            newTailCount > oldTailCount -> notifyItemRangeInserted(1 + oldTailCount, newTailCount - oldTailCount)
            newTailCount < oldTailCount -> notifyItemRangeRemoved(1 + newTailCount, oldTailCount - newTailCount)
        }
    }

    fun notifySongChanged(song: SongInfo) {
        tracks.forEachIndexed { idx, item ->
            if (item.song.id == song.id && item.song.type == song.type) {
                notifyItemChanged(idx + 1)
            }
        }
    }

    fun notifyAllTracksChanged() {
        if (tracks.isNotEmpty()) {
            notifyItemRangeChanged(1, tracks.size)
        }
    }

    fun pulseHighlightSong(song: SongInfo) {
        val key = songKey(song)
        highlightedSongKey = key
        highlightToken += 1
        val idx = tracks.indexOfFirst { songKey(it.song) == key }
        if (idx >= 0) {
            notifyItemChanged(idx + 1, PAYLOAD_HIGHLIGHT)
        }
    }

    override fun updatePlaybackState(state: SongListPlaybackState) {
        if (playbackState == state) return
        val prev = playbackState.currentSong
        playbackState = state
        tracks.forEachIndexed { idx, item ->
            val song = item.song
            val wasCurrent = prev != null && prev.type == song.type && prev.id == song.id
            val nowCurrent = state.isCurrent(song)
            if (wasCurrent || nowCurrent) {
                notifyItemChanged(idx + 1)
            }
        }
    }

    override fun getItemCount(): Int = 1 + tracks.size + if (footerState == RankingFooterState.HIDDEN) 0 else 1

    override fun getItemViewType(position: Int): Int = when {
        position == 0 -> TYPE_HERO
        position <= tracks.size -> TYPE_TRACK
        else -> TYPE_FOOTER
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HERO -> HeroVH(ItemRankingDetailHeroBinding.inflate(inflater, parent, false))
            TYPE_TRACK -> TrackVH(ItemRankingTrackRowBinding.inflate(inflater, parent, false))
            TYPE_FOOTER -> FooterVH(ItemRankingDetailFooterBinding.inflate(inflater, parent, false))
            else -> error("未知榜单详情行类型: $viewType")
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is HeroVH -> holder.bind(heroState)
            is TrackVH -> holder.bind(tracks[position - 1])
            is FooterVH -> holder.bind(footerState, footerTotalCount)
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
            return
        }
        when (holder) {
            is HeroVH -> holder.bind(heroState)
            is TrackVH -> {
                val track = tracks[position - 1]
                if (payloads.contains(PAYLOAD_HIGHLIGHT) && songKey(track.song) == highlightedSongKey) {
                    holder.triggerHighlightPulse()
                } else {
                    holder.bind(track)
                }
            }
            is FooterVH -> holder.bind(footerState, footerTotalCount)
        }
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder is HeroVH) {
            holder.syncAutoScroll(heroAutoScrollAllowed)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        when (holder) {
            is HeroVH -> holder.onRecycled()
            is TrackVH -> holder.clearHighlight()
        }
        super.onViewRecycled(holder)
    }

    private inner class HeroVH(
        private val binding: ItemRankingDetailHeroBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var configuredCdMode: Boolean? = null
        private var lastBoundItems: List<PmCoverFlowItem>? = null
        private var lastResetToken: Int = -1
        private var lastHadRealTracks: Boolean = false
        private var currentBannerTracks: List<RankingTrackItem> = emptyList()

        init {
            heroBannerRef = WeakReference(binding.heroCoverFlow)
            binding.heroCoverFlow.onActiveIndexChanged = { index, _, _ ->
                updateActiveTrackCaption(index)
            }
            binding.heroCoverFlow.onItemClick = { index, _ ->
                currentBannerTracks.getOrNull(index)?.let(onBannerTrackClick)
            }
            binding.heroActiveTrackContainer.setOnClickListener {
                currentBannerTracks.getOrNull(binding.heroCoverFlow.getCurrentIndex())?.let(onBannerTrackClick)
            }
            binding.heroIssuePill.setOnClickListener { onIssuePillClick() }
            binding.heroRulePill.setOnClickListener { onRulePillClick() }
            binding.heroPlayAllBtn.setOnClickListener { onPlayAllClick() }
            binding.heroMultiSelectBtn.setOnClickListener { onMultiSelectClick() }
        }

        fun bind(state: RankingHeroState) = with(binding) {
            root.updatePadding(top = state.topPaddingPx)
            heroTitle.text = state.title
            heroMeta.text = state.metaText
            heroMeta.isVisible = state.metaText.isNotBlank()
            heroIssuePill.isVisible = state.showIssuePill
            heroIssueText.text = state.issueLabel.ifBlank {
                root.context.getString(R.string.ranking_issue_button)
            }
            heroRulePill.isVisible = state.showRulePill
            heroTotalText.text = if (state.totalCount > 0) {
                root.context.getString(R.string.ranking_total_count_format, state.totalCount)
            } else {
                ""
            }

            if (configuredCdMode != state.isCdMode) {
                configuredCdMode = state.isCdMode
                heroCoverFlow.setConfig(buildBannerConfig(state.isCdMode))
            }

            currentBannerTracks = state.bannerTracks
            val itemsChanged = state.bannerItems != lastBoundItems
            val tokenChanged = state.bannerResetToken != lastResetToken
            if (itemsChanged || tokenChanged) {
                val shouldReset = tokenChanged || (!lastHadRealTracks && state.bannerTracks.isNotEmpty())
                lastBoundItems = state.bannerItems
                lastResetToken = state.bannerResetToken
                lastHadRealTracks = state.bannerTracks.isNotEmpty()
                heroCoverFlow.setItems(state.bannerItems, resetPosition = shouldReset)
            }
            updateActiveTrackCaption(heroCoverFlow.getCurrentIndex())
            syncAutoScroll(heroAutoScrollAllowed)
        }

        fun syncAutoScroll(allowed: Boolean) {
            if (allowed) binding.heroCoverFlow.resumeAutoScroll()
            else binding.heroCoverFlow.pauseAutoScroll()
        }

        private fun updateActiveTrackCaption(index: Int) = with(binding) {
            val track = currentBannerTracks.getOrNull(index)
            if (track == null) {
                heroActiveTrackContainer.isVisible = false
                return@with
            }
            heroActiveTrackContainer.isVisible = true
            heroActiveTrackTitle.text = track.song.name
            heroActiveTrackArtist.text = track.song.artist
            heroActiveTrackArtist.isVisible = track.song.artist.isNotBlank()
        }

        fun onRecycled() {
            // 仅暂停自动滚动，不销毁资源，滑回顶部后可秒恢复
            binding.heroCoverFlow.pauseAutoScroll()
        }

        private fun buildBannerConfig(isCdMode: Boolean): PmCoverFlowConfig = if (isCdMode) {
            PmCoverFlowConfig(
                shape = PmCoverFlowShape.CIRCLE,
                isCd = true,
                loopEnabled = true,
                autoScrollEnabled = true,
                autoScrollIntervalMs = 3_000L,
                reflectionEnabled = true,
                showIndicator = true,
                indicatorStyle = PmCoverFlowIndicatorStyle.DOTS,
                showAmbientGlow = false,
            )
        } else {
            PmCoverFlowConfig(
                shape = PmCoverFlowShape.SQUARE,
                cornerRadiusDp = 18f,
                isCd = false,
                loopEnabled = true,
                autoScrollEnabled = true,
                autoScrollIntervalMs = 3_000L,
                reflectionEnabled = true,
                showIndicator = true,
                indicatorStyle = PmCoverFlowIndicatorStyle.DOTS,
                showAmbientGlow = false,
            )
        }
    }

    private inner class TrackVH(
        private val binding: ItemRankingTrackRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val songBinder = SongListItemBinder(binding.songRow)
        private var highlightAnimator: ValueAnimator? = null
        private var appliedHighlightToken: Int = 0

        fun bind(track: RankingTrackItem) {
            clearHighlight()
            RankingHubAdapter.bindRankBadge(binding.rankingTrackRankText, track.rank)
            songBinder.bind(
                song = track.song,
                liked = isSongLiked(track.song),
                options = SongListItemOptions(showLove = true, showMore = true),
                playbackState = playbackState,
                actions = SongListItemActions(
                    onClick = onSongClick,
                    onLongClick = onSongLongClick,
                    onLoveClick = onLoveClick,
                    onMoreClick = onMoreClick,
                ),
            )
            if (songKey(track.song) == highlightedSongKey && appliedHighlightToken != highlightToken) {
                appliedHighlightToken = highlightToken
                triggerHighlightPulse()
            }
        }

        fun triggerHighlightPulse() {
            highlightAnimator?.cancel()
            appliedHighlightToken = highlightToken
            val brandColor = ContextCompat.getColor(binding.root.context, R.color.mine_refreshed_brand)
            val peakColor = ColorUtils.setAlphaComponent(brandColor, 44)
            highlightAnimator = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
                duration = 900L
                addUpdateListener { anim ->
                    val frac = anim.animatedValue as Float
                    binding.root.setBackgroundColor(ColorUtils.blendARGB(Color.TRANSPARENT, peakColor, frac))
                }
                start()
            }
            highlightedSongKey = null
        }

        fun clearHighlight() {
            highlightAnimator?.cancel()
            highlightAnimator = null
            binding.root.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    private inner class FooterVH(
        private val binding: ItemRankingDetailFooterBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(state: RankingFooterState, totalCount: Int) = with(binding) {
            val ctx = root.context
            when (state) {
                RankingFooterState.HIDDEN -> {
                    footerLoadingView.isVisible = false
                    footerActionText.text = ""
                    root.setOnClickListener(null)
                }
                RankingFooterState.LOAD_MORE -> {
                    footerLoadingView.isVisible = false
                    footerActionText.text = ctx.getString(R.string.ranking_load_more)
                    root.setOnClickListener { onLoadMoreClick() }
                }
                RankingFooterState.LOADING -> {
                    footerLoadingView.isVisible = true
                    footerActionText.text = ctx.getString(R.string.ranking_load_more_loading)
                    root.setOnClickListener(null)
                }
                RankingFooterState.DONE -> {
                    footerLoadingView.isVisible = false
                    footerActionText.text = if (totalCount > 0) {
                        ctx.getString(R.string.ranking_load_more_done, totalCount)
                    } else {
                        ctx.getString(R.string.ranking_load_more_done_plain)
                    }
                    root.setOnClickListener(null)
                }
                RankingFooterState.ERROR -> {
                    footerLoadingView.isVisible = false
                    footerActionText.text = ctx.getString(R.string.ranking_load_more_failed)
                    root.setOnClickListener { onLoadMoreClick() }
                }
            }
        }
    }

    private fun songKey(song: SongInfo): String = "${song.type.name}_${song.id}"

    companion object {
        private const val TYPE_HERO = 0
        private const val TYPE_TRACK = 1
        private const val TYPE_FOOTER = 2
        private const val PAYLOAD_HERO_UPDATE = "payload_hero_update"
        private const val PAYLOAD_HIGHLIGHT = "payload_highlight"
        const val MAX_BANNER_TRACKS = 100
    }
}
