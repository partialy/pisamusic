package cn.partialy.pm.ui.ranking

import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemRankingLangTabsBinding
import cn.partialy.pm.databinding.ItemRankingSectionHeaderBinding
import cn.partialy.pm.databinding.ItemRankingSquareCardBinding
import cn.partialy.pm.databinding.ItemRankingTrackRowBinding
import cn.partialy.pm.databinding.ItemRankingWideCardBinding
import cn.partialy.pm.databinding.ItemRankingWyAlbumCardBinding
import cn.partialy.pm.databinding.ItemRankingWyAlbumsBinding
import cn.partialy.pm.databinding.ItemRankingWyEntriesBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.ranking.RankingNewAlbumItem
import cn.partialy.pm.model.ranking.RankingPreviewTrack
import cn.partialy.pm.model.ranking.RankingSummaryItem
import cn.partialy.pm.model.ranking.RankingTrackItem
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import coil.load
import kotlin.math.roundToInt

/**
 * 排行 Hub 混排列表行模型，所有行均携带 [sectionKey] 供滚动锚点双向联动推导。
 */
sealed class RankingHubRow(open val sectionKey: String) {
    data class SectionHeader(
        override val sectionKey: String,
        val title: String,
        val dotColorRes: Int,
        val subText: String = "",
    ) : RankingHubRow(sectionKey)

    data class WideCard(
        override val sectionKey: String,
        val item: RankingSummaryItem,
    ) : RankingHubRow(sectionKey)

    data class SquareCard(
        override val sectionKey: String,
        val item: RankingSummaryItem,
        val gridIndex: Int,
    ) : RankingHubRow(sectionKey)

    data class LangTabs(
        override val sectionKey: String,
        val activeTabId: String,
    ) : RankingHubRow(sectionKey)

    data class TrackRow(
        override val sectionKey: String,
        val track: RankingTrackItem,
        val trackIndex: Int = 0,
    ) : RankingHubRow(sectionKey)

    data class WyEntries(
        override val sectionKey: String,
        val artistUpdateText: String,
    ) : RankingHubRow(sectionKey)

    data class WyAlbums(
        override val sectionKey: String,
        val albums: List<RankingNewAlbumItem>,
        val totalCount: Int = albums.size,
    ) : RankingHubRow(sectionKey)
}

/**
 * 排行 Hub 3 列混排适配器：宽卡、分组头、语种条、新歌行、WY 衍生区占 3 列，方形榜卡占 1 列。
 */
class RankingHubAdapter(
    private val onChartClick: (RankingSummaryItem) -> Unit,
    private val onChartPlayClick: (RankingSummaryItem) -> Unit,
    private val onLangTabClick: (String) -> Unit,
    private val onSongClick: (SongInfo) -> Unit,
    private val isSongLiked: (SongInfo) -> Boolean,
    private val onLoveClick: (SongInfo) -> Unit,
    private val onMoreClick: (SongInfo) -> Unit,
    private val onWyArtistEntryClick: () -> Unit,
    private val onWyNewSongsEntryClick: () -> Unit,
    private val onWyAlbumClick: (RankingNewAlbumItem) -> Unit,
    private val onOpenAllWyAlbums: () -> Unit = {},
) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), SongListPlaybackStateTarget {

    private var rows: List<RankingHubRow> = emptyList()
    private var playbackState: SongListPlaybackState = SongListPlaybackState()

    fun submitRows(next: List<RankingHubRow>) {
        rows = next
        notifyDataSetChanged()
    }

    fun getRowAt(position: Int): RankingHubRow? = rows.getOrNull(position)

    private var squareColumns: Int = 3
    private var twoColumnSongs: Boolean = false

    fun updateLayoutMode(squareCols: Int, twoColSongs: Boolean): Boolean {
        val nextCols = squareCols.coerceIn(3, 4)
        if (squareColumns == nextCols && twoColumnSongs == twoColSongs) return false
        squareColumns = nextCols
        twoColumnSongs = twoColSongs
        return true
    }

    fun spanSizeAt(position: Int): Int = when (rows.getOrNull(position)) {
        is RankingHubRow.SquareCard -> 1
        is RankingHubRow.TrackRow -> if (twoColumnSongs && squareColumns == 4) 2 else squareColumns
        else -> squareColumns
    }

    fun findSectionHeaderPosition(sectionKey: String): Int =
        rows.indexOfFirst { it is RankingHubRow.SectionHeader && it.sectionKey == sectionKey }

    private var edgeLeftPx: Int = 0
    private var edgeRightPx: Int = 0

    fun updateHorizontalEdgePadding(leftPx: Int, rightPx: Int) {
        if (edgeLeftPx == leftPx && edgeRightPx == rightPx) return
        edgeLeftPx = leftPx
        edgeRightPx = rightPx
        val albumsPos = rows.indexOfFirst { it is RankingHubRow.WyAlbums }
        if (albumsPos >= 0) {
            notifyItemChanged(albumsPos)
        }
    }

    fun sectionKeyAt(position: Int): String? = rows.getOrNull(position)?.sectionKey

    fun notifySongChanged(song: SongInfo) {
        rows.forEachIndexed { index, row ->
            if (row is RankingHubRow.TrackRow && row.track.song.id == song.id && row.track.song.type == song.type) {
                notifyItemChanged(index)
            }
        }
    }

    override fun updatePlaybackState(state: SongListPlaybackState) {
        if (playbackState == state) return
        val prev = playbackState.currentSong
        playbackState = state
        rows.forEachIndexed { index, row ->
            if (row is RankingHubRow.TrackRow) {
                val song = row.track.song
                val wasCurrent = prev != null && prev.type == song.type && prev.id == song.id
                val nowCurrent = state.isCurrent(song)
                if (wasCurrent || nowCurrent) {
                    notifyItemChanged(index)
                }
            }
        }
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is RankingHubRow.SectionHeader -> TYPE_HEADER
        is RankingHubRow.WideCard -> TYPE_WIDE
        is RankingHubRow.SquareCard -> TYPE_SQUARE
        is RankingHubRow.LangTabs -> TYPE_LANG_TABS
        is RankingHubRow.TrackRow -> TYPE_TRACK
        is RankingHubRow.WyEntries -> TYPE_WY_ENTRIES
        is RankingHubRow.WyAlbums -> TYPE_WY_ALBUMS
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderVH(ItemRankingSectionHeaderBinding.inflate(inflater, parent, false))
            TYPE_WIDE -> WideVH(ItemRankingWideCardBinding.inflate(inflater, parent, false))
            TYPE_SQUARE -> SquareVH(ItemRankingSquareCardBinding.inflate(inflater, parent, false))
            TYPE_LANG_TABS -> LangTabsVH(ItemRankingLangTabsBinding.inflate(inflater, parent, false))
            TYPE_TRACK -> TrackVH(ItemRankingTrackRowBinding.inflate(inflater, parent, false))
            TYPE_WY_ENTRIES -> WyEntriesVH(ItemRankingWyEntriesBinding.inflate(inflater, parent, false))
            TYPE_WY_ALBUMS -> WyAlbumsVH(ItemRankingWyAlbumsBinding.inflate(inflater, parent, false))
            else -> error("未知排行榜行类型: $viewType")
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is RankingHubRow.SectionHeader -> (holder as HeaderVH).bind(row)
            is RankingHubRow.WideCard -> (holder as WideVH).bind(row.item)
            is RankingHubRow.SquareCard -> (holder as SquareVH).bind(row.item)
            is RankingHubRow.LangTabs -> (holder as LangTabsVH).bind(row.activeTabId)
            is RankingHubRow.TrackRow -> (holder as TrackVH).bind(row.track)
            is RankingHubRow.WyEntries -> (holder as WyEntriesVH).bind(row.artistUpdateText)
            is RankingHubRow.WyAlbums -> (holder as WyAlbumsVH).bind(row.albums, row.totalCount)
        }
    }

    private inner class HeaderVH(
        private val binding: ItemRankingSectionHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: RankingHubRow.SectionHeader) = with(binding) {
            val dotColor = ContextCompat.getColor(root.context, row.dotColorRes)
            sectionDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
            sectionTitleTextView.text = row.title
            sectionSubTextView.text = row.subText
            sectionSubTextView.isVisible = row.subText.isNotBlank()
        }
    }

    private inner class WideVH(
        private val binding: ItemRankingWideCardBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: RankingSummaryItem) = with(binding) {
            wideCardTitle.text = item.name
            wideCardUpdate.text = item.updateText
            wideCardUpdate.isVisible = item.updateText.isNotBlank()
            wideCardPlayCount.text = item.playCountText
            wideCardPlayCount.isVisible = item.playCountText.isNotBlank()
            wideCardCover.load(item.coverUrl.ifBlank { item.cardCoverUrl }) {
                crossfade(true)
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
                fallback(R.drawable.default_music_cover)
            }
            val trackViews = listOf(wideCardTrack1, wideCardTrack2, wideCardTrack3)
            val previews = item.previewTracks.take(3)
            trackViews.forEachIndexed { idx, tv ->
                val p = previews.getOrNull(idx)
                if (p == null) {
                    tv.isVisible = false
                } else {
                    tv.isVisible = true
                    tv.text = formatPreviewTrack(tv, p)
                }
            }
            root.setOnClickListener { onChartClick(item) }
            wideCardPlayBadge.setOnClickListener { onChartPlayClick(item) }
        }
    }

    private inner class SquareVH(
        private val binding: ItemRankingSquareCardBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: RankingSummaryItem) = with(binding) {
            squareCardTitle.text = item.name
            squareCardPlayCount.text = item.playCountText
            squareCardPlayCount.isVisible = item.playCountText.isNotBlank()
            squareCardCover.load(item.cardCoverUrl.ifBlank { item.coverUrl }) {
                crossfade(true)
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
                fallback(R.drawable.default_music_cover)
            }
            root.setOnClickListener { onChartClick(item) }
            squareCardPlayBadge.setOnClickListener { onChartPlayClick(item) }
        }
    }

    private inner class LangTabsVH(
        private val binding: ItemRankingLangTabsBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            binding.langCapsuleStrip.onItemClick = { item ->
                onLangTabClick(item.id)
            }
        }

        fun bind(activeTabId: String) {
            val ctx = binding.root.context
            val items = listOf(
                PmCapsuleItem("all", ctx.getString(R.string.ranking_lang_all)),
                PmCapsuleItem("chinese", ctx.getString(R.string.ranking_lang_zh)),
                PmCapsuleItem("eu", ctx.getString(R.string.ranking_lang_en)),
                PmCapsuleItem("korea", ctx.getString(R.string.ranking_lang_ko)),
                PmCapsuleItem("japan", ctx.getString(R.string.ranking_lang_ja)),
            )
            binding.langCapsuleStrip.submitItems(
                items = items,
                selectedId = activeTabId,
                scrollToSelected = false,
                animateScroll = false,
            )
        }
    }

    private inner class TrackVH(
        private val binding: ItemRankingTrackRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val songBinder = SongListItemBinder(binding.songRow)

        fun bind(track: RankingTrackItem) {
            bindRankBadge(binding.rankingTrackRankText, track.rank)
            songBinder.bind(
                song = track.song,
                liked = isSongLiked(track.song),
                options = SongListItemOptions(showLove = true, showMore = true),
                playbackState = playbackState,
                actions = SongListItemActions(
                    onClick = onSongClick,
                    onLoveClick = onLoveClick,
                    onMoreClick = onMoreClick,
                ),
            )
        }
    }

    private inner class WyEntriesVH(
        private val binding: ItemRankingWyEntriesBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(artistUpdateText: String) = with(binding) {
            wyArtistEntrySub.text = artistUpdateText.ifBlank {
                root.context.getString(R.string.ranking_wy_artist_entry_sub)
            }
            wyArtistEntryCard.setOnClickListener { onWyArtistEntryClick() }
            wyNewSongsEntryCard.setOnClickListener { onWyNewSongsEntryClick() }
        }
    }

    private inner class WyAlbumsVH(
        private val binding: ItemRankingWyAlbumsBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val albumsAdapter = WyNewAlbumAdapter(onWyAlbumClick)

        init {
            binding.wyAlbumsRecyclerView.layoutManager =
                LinearLayoutManager(binding.root.context, LinearLayoutManager.HORIZONTAL, false)
            binding.wyAlbumsRecyclerView.adapter = albumsAdapter
            binding.wyAlbumsViewAll.setOnClickListener { onOpenAllWyAlbums() }
        }

        fun bind(albums: List<RankingNewAlbumItem>, totalCount: Int) {
            val left = edgeLeftPx
            val right = edgeRightPx
            val endPad = (8f * itemView.resources.displayMetrics.density).roundToInt()
            if (left > 0 || right > 0) {
                binding.wyAlbumsHeaderRow.setPaddingRelative(left, 0, right, 0)
                binding.wyAlbumsRecyclerView.setPaddingRelative(left, 0, endPad, 0)
            }
            binding.wyAlbumsViewAllText.text = if (totalCount > albums.size && totalCount > 0) {
                itemView.context.getString(R.string.ranking_wy_new_albums_view_all_count, totalCount)
            } else {
                itemView.context.getString(R.string.ranking_wy_new_albums_view_all)
            }
            albumsAdapter.submit(albums)
        }
    }

    private class WyNewAlbumAdapter(
        private val onClick: (RankingNewAlbumItem) -> Unit,
    ) : RecyclerView.Adapter<WyNewAlbumAdapter.VH>() {

        private var items: List<RankingNewAlbumItem> = emptyList()

        fun submit(next: List<RankingNewAlbumItem>) {
            items = next
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemRankingWyAlbumCardBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(items[position])
        }

        inner class VH(private val binding: ItemRankingWyAlbumCardBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(album: RankingNewAlbumItem) = with(binding) {
                albumName.text = album.name
                albumArtist.text = album.artist
                albumCover.load(album.coverUrl) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
                root.setOnClickListener { onClick(album) }
            }
        }
    }

    companion object {
        private const val TYPE_HEADER = 1
        private const val TYPE_WIDE = 2
        private const val TYPE_SQUARE = 3
        private const val TYPE_LANG_TABS = 4
        private const val TYPE_TRACK = 5
        private const val TYPE_WY_ENTRIES = 6
        private const val TYPE_WY_ALBUMS = 7

        fun bindRankBadge(tv: TextView, rank: Int) {
            tv.text = if (rank > 0) rank.toString() else "-"
            val ctx = tv.context
            val colorRes = when (rank) {
                1 -> R.color.ranking_rank_1
                2 -> R.color.ranking_rank_2
                3 -> R.color.ranking_rank_3
                else -> R.color.ranking_rank_normal
            }
            tv.setTextColor(ContextCompat.getColor(ctx, colorRes))
            tv.setTypeface(Typeface.DEFAULT, if (rank in 1..3) Typeface.BOLD else Typeface.NORMAL)
        }

        private fun formatPreviewTrack(tv: TextView, track: RankingPreviewTrack): CharSequence {
            val ctx = tv.context
            val rankColor = ContextCompat.getColor(
                ctx,
                when (track.rank) {
                    1 -> R.color.ranking_rank_1
                    2 -> R.color.ranking_rank_2
                    3 -> R.color.ranking_rank_3
                    else -> R.color.ranking_rank_normal
                },
            )
            val titleColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
            val artistColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
            return SpannableStringBuilder().apply {
                val rStart = length
                append("${track.rank}  ")
                setSpan(ForegroundColorSpan(rankColor), rStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), rStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val tStart = length
                append(track.title)
                setSpan(ForegroundColorSpan(titleColor), tStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                if (track.artist.isNotBlank()) {
                    val aStart = length
                    append(" - ${track.artist}")
                    setSpan(ForegroundColorSpan(artistColor), aStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
    }
}

/**
 * 排行 Hub 间距与左右边距装饰器：
 * - 新碟横滑（[RankingHubRow.WyAlbums]）通栏铺满宽度，右侧不被外层内边距裁切；
 * - 方形榜单按 [squareColumns]（手机 3 列 / 大屏 4 列）等宽均分 [spacingPx] 列间距，左右外缘严格对齐 [edgeLeftPx] / [edgeRightPx]；
 * - 歌曲行（[RankingHubRow.TrackRow]）在大屏开启 [twoColumnSongs] 时按奇偶双列排布；
 * - 其余全宽行统一应用 [edgeLeftPx] / [edgeRightPx]。
 */
class RankingGridSpacingDecoration(
    private val spacingPx: Int,
    private val trackGapPx: Int = spacingPx,
) : RecyclerView.ItemDecoration() {

    var edgeLeftPx: Int = 0
    var edgeRightPx: Int = 0
    var squareColumns: Int = 3
    var twoColumnSongs: Boolean = false

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        val adapter = parent.adapter as? RankingHubAdapter ?: return
        val pos = parent.getChildAdapterPosition(view)
        if (pos == RecyclerView.NO_POSITION) return
        when (val row = adapter.getRowAt(pos)) {
            is RankingHubRow.WyAlbums -> {
                outRect.left = 0
                outRect.right = 0
            }
            is RankingHubRow.SquareCard -> {
                val cols = squareColumns.coerceAtLeast(1)
                val col = row.gridIndex % cols
                val totalInset = (edgeLeftPx + edgeRightPx + (cols - 1) * spacingPx) / cols.toFloat()
                var left = edgeLeftPx
                var right = 0
                for (i in 0..col) {
                    right = if (i == cols - 1) edgeRightPx else (totalInset - left).roundToInt()
                    if (i < col) {
                        left = spacingPx - right
                    }
                }
                outRect.left = left
                outRect.right = right
            }
            is RankingHubRow.TrackRow -> {
                if (twoColumnSongs) {
                    val halfGap = trackGapPx / 2
                    if (row.trackIndex % 2 == 0) {
                        outRect.left = edgeLeftPx
                        outRect.right = halfGap
                    } else {
                        outRect.left = trackGapPx - halfGap
                        outRect.right = edgeRightPx
                    }
                } else {
                    outRect.left = edgeLeftPx
                    outRect.right = edgeRightPx
                }
            }
            null -> Unit
            else -> {
                outRect.left = edgeLeftPx
                outRect.right = edgeRightPx
            }
        }
    }
}
