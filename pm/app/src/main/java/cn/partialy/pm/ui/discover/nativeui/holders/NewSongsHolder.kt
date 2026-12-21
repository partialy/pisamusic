package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverNewSongsBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import cn.partialy.pm.ui.home.adapters.HorizontalSongGridAdapter
import cn.partialy.pm.ui.widget.SongListPlaybackState

internal class NewSongsHolder(
    private val binding: ItemDiscoverNewSongsBinding,
    private val isLiked: (SongInfo) -> Boolean,
    private val onSourceFilterClick: (String) -> Unit,
    private val onPlayAllClick: (List<SongInfo>) -> Unit,
    private val onSongClick: (SongInfo, List<SongInfo>) -> Unit,
    private val onLoveClick: (SongInfo) -> Unit,
    private val onMoreClick: (SongInfo) -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    private var currentQueue: List<SongInfo> = emptyList()
    private var lastRenderedSource: String? = null
    private var appliedTabletWide: Boolean? = null

    private val songGridAdapter = HorizontalSongGridAdapter.forSongs(
        isLiked = isLiked,
        onItemClick = { song, _ -> onSongClick(song, currentQueue) },
        onLoveClick = { song, _ -> onLoveClick(song) },
        onMoreClick = { song, _ -> onMoreClick(song) },
        skeletonCount = GRID_ROW_COUNT * 2,
    )

    init {
        binding.newSongsRecycler.apply {
            layoutManager = GridLayoutManager(context, GRID_ROW_COUNT, RecyclerView.HORIZONTAL, false)
            adapter = songGridAdapter
            itemAnimator = null
        }
    }

    fun bind(
        item: DiscoverBlockItem.NewSongs,
        playbackState: SongListPlaybackState,
        tabletWideMode: Boolean = false,
    ) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val brand = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)
        val border = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)

        applyLayoutModeIfNeeded(tabletWideMode, density)

        binding.newSongsSectionBar.background = DiscoverSemanticPalette.pillBackground(brand)

        val availableSources = LinkedHashMap<String, String>()
        availableSources["all"] = "全部"
        item.songs.forEach { song ->
            if (!availableSources.containsKey(song.sourceKey)) {
                availableSources[song.sourceKey] = song.sourceLabel
            }
        }
        val activeSource = if (availableSources.containsKey(item.selectedSource)) item.selectedSource else "all"

        val filterRow = binding.newSongsFilterRow
        filterRow.removeAllViews()
        availableSources.entries.forEachIndexed { idx, (key, label) ->
            val selected = key == activeSource
            val pill = TextView(ctx).apply {
                text = label
                textSize = 11.5f
                setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setTextColor(
                    if (selected) Color.WHITE else ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary),
                )
                background = if (selected) {
                    DiscoverSemanticPalette.pillBackground(brand)
                } else {
                    DiscoverSemanticPalette.pillBackground(
                        ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted),
                        border,
                        (1f * density).toInt().coerceAtLeast(1),
                    )
                }
                setPadding((12 * density).toInt(), (5 * density).toInt(), (12 * density).toInt(), (5 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx < availableSources.size - 1) marginEnd = (7 * density).toInt()
                }
                setOnClickListener { onSourceFilterClick(key) }
            }
            filterRow.addView(pill)
        }

        val filteredSongs = (if (activeSource == "all") {
            item.songs
        } else {
            item.songs.filter { it.sourceKey == activeSource }
        }).map { it.song }
        val displaySongs = if (tabletWideMode) filteredSongs.take(TABLET_GRID_MAX_ITEMS) else filteredSongs
        currentQueue = filteredSongs

        binding.btnPlayAllNewSongs.isVisible = filteredSongs.isNotEmpty()
        binding.btnPlayAllNewSongs.setOnClickListener {
            if (filteredSongs.isNotEmpty()) onPlayAllClick(filteredSongs)
        }

        val sourceChanged = lastRenderedSource != null && lastRenderedSource != activeSource
        lastRenderedSource = activeSource

        songGridAdapter.updatePlaybackState(playbackState)
        songGridAdapter.submitList(displaySongs) {
            if (sourceChanged && !tabletWideMode) {
                binding.newSongsRecycler.scrollToPosition(0)
            }
        }
    }

    private fun applyLayoutModeIfNeeded(tabletWideMode: Boolean, density: Float) {
        if (appliedTabletWide == tabletWideMode) return
        appliedTabletWide = tabletWideMode
        val ctx = binding.root.context
        val headerRow = binding.root.getChildAt(0)
        val filterScroll = binding.root.getChildAt(1)
        val sidePad = if (tabletWideMode) 0 else (16 * density).toInt()
        headerRow?.setPadding(sidePad, 0, sidePad, 0)
        filterScroll?.setPadding(sidePad, 0, sidePad, 0)

        val rv = binding.newSongsRecycler
        val lp = rv.layoutParams
        if (tabletWideMode) {
            rv.layoutManager = GridLayoutManager(ctx, TABLET_GRID_COLUMNS, RecyclerView.VERTICAL, false)
            rv.setPadding(0, 0, 0, 0)
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            rv.layoutParams = lp
            songGridAdapter.setFillParentWidth(true)
        } else {
            rv.layoutManager = GridLayoutManager(ctx, GRID_ROW_COUNT, RecyclerView.HORIZONTAL, false)
            rv.setPadding((4 * density).toInt(), 0, (8 * density).toInt(), 0)
            lp.height = ctx.resources.getDimensionPixelSize(R.dimen.discover_new_songs_rv_height)
            rv.layoutParams = lp
            songGridAdapter.setFillParentWidth(false)
        }
        rv.recycledViewPool.clear()
    }

    fun updatePlaybackState(state: SongListPlaybackState) {
        songGridAdapter.updatePlaybackState(state)
    }

    fun refreshLoveStates() {
        songGridAdapter.refreshLoveStates()
    }

    private companion object {
        const val GRID_ROW_COUNT = 4
        const val TABLET_GRID_COLUMNS = 3
        const val TABLET_GRID_MAX_ITEMS = 9
    }
}
