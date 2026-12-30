package cn.partialy.pm.ui.playlistdetail

import androidx.core.view.isVisible
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.widget.PmStateKind
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPlaylistDetailStatusBinding
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateDelegate
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PlaylistSortOrder {
    DEFAULT,
    TITLE_ASC,
    ARTIST_ASC,
}

internal class PlaylistDetailSongSnapshot(
    val songs: List<SongInfo>,
    val loading: Boolean,
)

class PlaylistDetailContentAdapter(
    private val onSongClick: (SongInfo) -> Unit,
    private val isSongLiked: (SongInfo) -> Boolean,
    private val onLoveClick: (SongInfo) -> Unit,
    private val onMoreClick: (SongInfo) -> Unit,
    private val onSongLongClick: ((SongInfo) -> Unit)? = null,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), SongListPlaybackStateTarget {

    private val _searchSongs = MutableStateFlow(PlaylistDetailSongSnapshot(emptyList(), loading = true))
    internal val searchSongs = _searchSongs.asStateFlow()

    val currentSongs: List<SongInfo>
        get() = _searchSongs.value.songs

    val visibleSongCount: Int
        get() = visibleRows.size

    var sortOrder: PlaylistSortOrder = PlaylistSortOrder.DEFAULT
        private set

    private var allSongs: List<SongInfo> = emptyList()
    private var lastSortedSource = allSongs
    private var lastSortOrder = sortOrder
    private var visibleRows: List<PlaylistDetailSongRow> = emptyList()
    private var query: String = ""
    private var phase: Phase = Phase.InitialLoading
    private var firstPageError: Throwable? = null
    private var hasMore: Boolean = false
    private var loadingMore: Boolean = false
    private var loadingRemaining: Boolean = false
    private var showEndFooter: Boolean = true
    @StringRes
    private var emptyMessageRes: Int = R.string.no_data

    private val playbackStateDelegate = SongListPlaybackStateDelegate(
        indexOfSong = ::indexOfSong,
        notifyItemChanged = ::notifyItemChanged,
    )

    private val chineseCollator: Collator by lazy {
        Collator.getInstance(Locale.CHINESE).apply {
            strength = Collator.PRIMARY
        }
    }

    private enum class Phase {
        InitialLoading,
        FirstError,
        Empty,
        Content,
    }

    fun setSortOrder(order: PlaylistSortOrder) {
        if (sortOrder == order) return
        sortOrder = order
        rebuildRows()
    }

    fun setSearchQuery(rawQuery: String) {
        val normalized = rawQuery.trim()
        if (query == normalized) return
        query = normalized
        rebuildRows()
    }

    internal fun setSearchResults(query: String, rows: List<PlaylistDetailSongRow>, loading: Boolean) {
        this.query = query
        visibleRows = rows
        phase = when {
            loading -> Phase.InitialLoading
            rows.isEmpty() -> Phase.Empty
            else -> Phase.Content
        }
        notifyDataSetChanged()
    }

    fun setStaticSongs(songs: List<SongInfo>, @StringRes emptyMessageRes: Int) {
        this.emptyMessageRes = emptyMessageRes
        allSongs = songs
        phase = if (songs.isEmpty()) Phase.Empty else Phase.Content
        hasMore = false
        loadingMore = false
        loadingRemaining = false
        showEndFooter = false
        rebuildRows()
    }

    fun showInitialLoading() {
        phase = Phase.InitialLoading
        allSongs = emptyList()
        hasMore = false
        loadingMore = false
        loadingRemaining = false
        showEndFooter = true
        rebuildRows()
    }

    fun setFirstPageFailed(error: Throwable? = null) {
        firstPageError = error
        phase = Phase.FirstError
        allSongs = emptyList()
        hasMore = false
        loadingMore = false
        loadingRemaining = false
        showEndFooter = true
        rebuildRows()
    }

    fun setFirstPageSuccess(
        rows: List<SongInfo>,
        apiTotal: Int,
        apiPage: Int,
        apiPageSize: Int,
    ) {
        allSongs = rows
        phase = if (rows.isEmpty()) Phase.Empty else Phase.Content
        hasMore = hasMoreFromApiPagination(apiTotal, apiPage, apiPageSize, rows.size)
        loadingMore = false
        showEndFooter = true
        rebuildRows()
    }

    fun appendFromApi(
        rows: List<SongInfo>,
        apiTotal: Int,
        apiPage: Int,
        apiPageSize: Int,
    ) {
        loadingMore = false
        if (rows.isEmpty()) {
            hasMore = false
            rebuildRows()
            return
        }
        val existing = allSongs.mapTo(hashSetOf()) { it.type to it.id }
        val appended = rows.filter { (it.type to it.id) !in existing }
        if (appended.isEmpty()) {
            hasMore = false
            rebuildRows()
            return
        }
        allSongs = allSongs + appended
        phase = Phase.Content
        hasMore = hasMoreFromApiPagination(apiTotal, apiPage, apiPageSize, rows.size)
        if (apiTotal > 0 && allSongs.size >= apiTotal) {
            hasMore = false
        }
        showEndFooter = true
        rebuildRows()
    }

    fun replaceAllSongs(songs: List<SongInfo>) {
        allSongs = songs
        phase = if (songs.isEmpty()) Phase.Empty else Phase.Content
        hasMore = false
        loadingMore = false
        loadingRemaining = false
        showEndFooter = true
        rebuildRows()
    }

    fun finishPagination() {
        hasMore = false
        loadingMore = false
        loadingRemaining = false
        rebuildRows()
    }

    fun setLoadingRemaining(loading: Boolean) {
        if (loadingRemaining == loading) return
        loadingRemaining = loading
        rebuildRows()
    }

    fun canLoadMore(): Boolean = phase == Phase.Content && hasMore && !loadingMore

    fun beginLoadMore(): Boolean {
        if (!canLoadMore()) return false
        loadingMore = true
        rebuildRows()
        return true
    }

    fun endLoadMoreWithoutAppend() {
        if (!loadingMore) return
        loadingMore = false
        rebuildRows()
    }

    fun notifySongChanged(song: SongInfo) {
        val index = visibleRows.indexOfFirst { row ->
            row.song.type == song.type && row.song.id == song.id
        }
        if (index >= 0) notifyItemChanged(index)
    }

    private fun getSortedSongs(): List<SongInfo> = when (sortOrder) {
        PlaylistSortOrder.DEFAULT -> allSongs
        PlaylistSortOrder.TITLE_ASC -> allSongs.sortedWith { a, b ->
            chineseCollator.compare(a.name, b.name)
        }
        PlaylistSortOrder.ARTIST_ASC -> allSongs.sortedWith { a, b ->
            chineseCollator.compare(a.artist, b.artist)
        }
    }

    private fun rebuildRows() {
        val previous = _searchSongs.value
        val sorted = if (lastSortedSource !== allSongs || lastSortOrder != sortOrder) {
            lastSortedSource = allSongs
            lastSortOrder = sortOrder
            getSortedSongs()
        } else {
            previous.songs
        }
        visibleRows = if (phase == Phase.Content) {
            filterPlaylistSongRows(sorted, query)
        } else {
            emptyList()
        }
        val loading = phase == Phase.InitialLoading
        if (previous.songs !== sorted || previous.loading != loading) {
            _searchSongs.value = PlaylistDetailSongSnapshot(sorted, loading)
        }
        notifyDataSetChanged()
    }

    private fun hasMoreFromApiPagination(
        apiTotal: Int,
        apiPage: Int,
        apiPageSize: Int,
        rowsReturned: Int,
    ): Boolean {
        if (rowsReturned == 0) return false
        val page = apiPage.coerceAtLeast(1)
        val pageSize = apiPageSize.coerceAtLeast(1)
        return if (apiTotal > 0) {
            page.toLong() * pageSize < apiTotal
        } else {
            rowsReturned >= pageSize
        }
    }

    private val showFooter: Boolean
        get() = query.isEmpty() && phase == Phase.Content &&
            (loadingRemaining || loadingMore || (showEndFooter && !hasMore && allSongs.isNotEmpty()))

    override fun getItemViewType(position: Int): Int =
        if (position < visibleRows.size) VIEW_TYPE_SONG else VIEW_TYPE_STATUS

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_SONG) {
            SongViewHolder(ItemSongListBinding.inflate(inflater, parent, false))
        } else {
            StatusViewHolder(ItemPlaylistDetailStatusBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is SongViewHolder -> holder.bind(visibleRows[position])
            is StatusViewHolder -> holder.bind(
                text = statusText(holder.itemView.context),
                showLoading = isStatusLoading(),
                illustration = statusIllustration(holder.itemView.context),
            )
        }
    }

    override fun getItemCount(): Int {
        if (visibleRows.isNotEmpty()) return visibleRows.size + if (showFooter) 1 else 0
        return 1
    }

    private fun isStatusLoading(): Boolean = when {
        query.isNotEmpty() && phase == Phase.Content -> false
        phase == Phase.InitialLoading -> true
        loadingRemaining -> true
        loadingMore -> true
        else -> false
    }

    private fun statusIllustration(context: Context): PmStateKind? = when {
        phase == Phase.FirstError -> pmPageFailureKind(context, firstPageError)
        isStatusLoading() || visibleRows.isNotEmpty() -> null
        query.isNotEmpty() || emptyMessageRes == R.string.playlist_detail_search_empty -> PmStateKind.SEARCH_EMPTY
        phase == Phase.Empty && emptyMessageRes == R.string.loved_songs_empty_hint -> PmStateKind.FAVORITE_EMPTY
        else -> PmStateKind.LIST_EMPTY
    }

    private fun statusText(context: Context): String = when {
        query.isNotEmpty() && (phase == Phase.Content || phase == Phase.Empty) ->
            context.getString(R.string.playlist_detail_search_empty)
        phase == Phase.InitialLoading -> context.getString(R.string.loading)
        phase == Phase.FirstError -> context.getString(
            if (pmPageFailureKind(context, firstPageError) == PmStateKind.NETWORK) R.string.pm_state_network_title
            else R.string.pm_state_error_title,
        )
        phase == Phase.Empty -> context.getString(emptyMessageRes)
        loadingRemaining -> context.getString(R.string.playlist_loading_remaining_tracks)
        loadingMore -> context.getString(R.string.loading)
        showFooter -> context.getString(R.string.playlist_list_end)
        else -> ""
    }

    private inner class SongViewHolder(
        binding: ItemSongListBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        private val itemBinder = SongListItemBinder(binding)

        fun bind(row: PlaylistDetailSongRow) {
            val song = row.song
            val playbackState = playbackStateDelegate.state
            itemBinder.bind(
                song = song,
                displayTitle = buildSongNameLine(
                    context = itemView.context,
                    indexOneBased = row.originalIndex + 1,
                    title = song.name,
                    isCurrent = playbackState.isCurrent(song),
                ),
                liked = isSongLiked(song),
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

    private class StatusViewHolder(
        private val binding: ItemPlaylistDetailStatusBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(text: String, showLoading: Boolean, illustration: PmStateKind?) {
            binding.statusIllustration.isVisible = illustration != null
            illustration?.let { binding.statusIllustration.stateKind = it }
            binding.statusProgressBar.visibility = if (showLoading) View.VISIBLE else View.GONE
            binding.statusTextView.text = text
        }
    }

    override fun updatePlaybackState(state: SongListPlaybackState) {
        playbackStateDelegate.updatePlaybackState(state)
    }

    private fun indexOfSong(song: SongInfo): Int = visibleRows.indexOfFirst { row ->
        row.song.type == song.type && row.song.id == song.id
    }

    private companion object {
        private const val VIEW_TYPE_SONG = 1
        private const val VIEW_TYPE_STATUS = 2
        private val trailingParentheses = Regex("\\([^)]*\\)\\s*$")

        private fun buildSongNameLine(
            context: Context,
            indexOneBased: Int,
            title: String,
            isCurrent: Boolean,
        ): CharSequence {
            val displayMetrics = context.resources.displayMetrics
            fun sp(value: Float) = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                value,
                displayMetrics,
            ).toInt()

            val decoratedTextColor = ContextCompat.getColor(
                context,
                if (isCurrent) R.color.primary else R.color.text_secondary,
            )
            val builder = SpannableStringBuilder()
            val indexStart = builder.length
            builder.append("$indexOneBased. ")
            builder.setSpan(
                ForegroundColorSpan(decoratedTextColor),
                indexStart,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                AbsoluteSizeSpan(sp(12f), false),
                indexStart,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )

            val trimmed = title.trimEnd()
            val match = trailingParentheses.find(trimmed)
            if (match == null) {
                builder.append(trimmed)
                return builder
            }
            val main = trimmed.substring(0, match.range.first).trimEnd()
            if (main.isEmpty()) {
                builder.append(trimmed)
                return builder
            }
            builder.append(main)
            val parenthesisStart = builder.length
            builder.append(match.value.trim())
            builder.setSpan(
                ForegroundColorSpan(decoratedTextColor),
                parenthesisStart,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                AbsoluteSizeSpan(sp(13f), false),
                parenthesisStart,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            return builder
        }
    }
}
