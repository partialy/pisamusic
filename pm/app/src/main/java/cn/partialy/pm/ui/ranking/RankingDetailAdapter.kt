package cn.partialy.pm.ui.ranking

import android.view.LayoutInflater
import android.view.ViewGroup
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
import coil.load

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
 * 榜单详情适配器：Hero（0）+ 歌曲行（复用 `item_song_list.xml` + `SongListItemBinder`）+ 可选分页底栏。
 */
class RankingDetailAdapter(
    private val onPlayAllClick: () -> Unit,
    private val onMultiSelectClick: () -> Unit,
    private val onIssuePillClick: () -> Unit,
    private val onRulePillClick: () -> Unit,
    private val onSongClick: (SongInfo) -> Unit,
    private val onSongLongClick: (SongInfo) -> Unit,
    private val isSongLiked: (SongInfo) -> Boolean,
    private val onLoveClick: (SongInfo) -> Unit,
    private val onMoreClick: (SongInfo) -> Unit,
    private val onLoadMoreClick: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), SongListPlaybackStateTarget {

    private var heroState = RankingHeroState()
    private var tracks: List<RankingTrackItem> = emptyList()
    private var footerState = RankingFooterState.HIDDEN
    private var footerTotalCount = 0
    private var playbackState = SongListPlaybackState()

    val currentSongs: List<SongInfo>
        get() = tracks.map { it.song }

    fun updateHero(next: RankingHeroState) {
        heroState = next
        notifyItemChanged(0)
    }

    fun submitTracks(
        nextTracks: List<RankingTrackItem>,
        nextFooterState: RankingFooterState,
        totalCount: Int,
    ) {
        tracks = nextTracks
        footerState = nextFooterState
        footerTotalCount = totalCount
        notifyDataSetChanged()
    }

    fun notifySongChanged(song: SongInfo) {
        tracks.forEachIndexed { idx, item ->
            if (item.song.id == song.id && item.song.type == song.type) {
                notifyItemChanged(idx + 1)
            }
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

    private inner class HeroVH(
        private val binding: ItemRankingDetailHeroBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(state: RankingHeroState) = with(binding) {
            root.updatePadding(top = state.topPaddingPx)
            heroTitle.text = state.title
            heroMeta.text = state.metaText
            heroMeta.isVisible = state.metaText.isNotBlank()
            heroCover.load(state.coverUrl) {
                crossfade(true)
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
                fallback(R.drawable.default_music_cover)
            }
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
            heroIssuePill.setOnClickListener { onIssuePillClick() }
            heroRulePill.setOnClickListener { onRulePillClick() }
            heroPlayAllBtn.setOnClickListener { onPlayAllClick() }
            heroMultiSelectBtn.setOnClickListener { onMultiSelectClick() }
        }
    }

    private inner class TrackVH(
        private val binding: ItemRankingTrackRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val songBinder = SongListItemBinder(binding.songRow)

        fun bind(track: RankingTrackItem) {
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

    companion object {
        private const val TYPE_HERO = 0
        private const val TYPE_TRACK = 1
        private const val TYPE_FOOTER = 2
    }
}
