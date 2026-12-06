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
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState

internal class NewSongsHolder(
    private val binding: ItemDiscoverNewSongsBinding,
    private val isLiked: (SongInfo) -> Boolean,
    private val onSourceFilterClick: (String) -> Unit,
    private val onPlayAllClick: (List<SongInfo>) -> Unit,
    private val onSongClick: (SongInfo, List<SongInfo>) -> Unit,
    private val onDownloadClick: (SongInfo) -> Unit,
    private val onLoveClick: (SongInfo) -> Unit,
    private val onMoreClick: (SongInfo) -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    private var currentQueue: List<SongInfo> = emptyList()
    private var lastRenderedSource: String? = null

    private val songGridAdapter = HorizontalSongGridAdapter.forSongs(
        isLiked = isLiked,
        onItemClick = { song, _ -> onSongClick(song, currentQueue) },
        onDownloadClick = { song, _ -> onDownloadClick(song) },
        onLoveClick = { song, _ -> onLoveClick(song) },
        onMoreClick = { song, _ -> onMoreClick(song) },
        itemOptions = SongListItemOptions(showDownload = false),
        skeletonCount = GRID_ROW_COUNT * 2,
    )

    init {
        binding.newSongsRecycler.apply {
            layoutManager = GridLayoutManager(context, GRID_ROW_COUNT, RecyclerView.HORIZONTAL, false)
            adapter = songGridAdapter
            itemAnimator = null
        }
    }

    fun bind(item: DiscoverBlockItem.NewSongs, playbackState: SongListPlaybackState) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val brand = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)
        val border = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)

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
        currentQueue = filteredSongs

        binding.btnPlayAllNewSongs.isVisible = filteredSongs.isNotEmpty()
        binding.btnPlayAllNewSongs.setOnClickListener {
            if (filteredSongs.isNotEmpty()) onPlayAllClick(filteredSongs)
        }

        val sourceChanged = lastRenderedSource != null && lastRenderedSource != activeSource
        lastRenderedSource = activeSource

        songGridAdapter.updatePlaybackState(playbackState)
        songGridAdapter.submitList(filteredSongs) {
            if (sourceChanged) {
                binding.newSongsRecycler.scrollToPosition(0)
            }
        }
    }

    fun updatePlaybackState(state: SongListPlaybackState) {
        songGridAdapter.updatePlaybackState(state)
    }

    fun refreshLoveStates() {
        songGridAdapter.refreshLoveStates()
    }

    private companion object {
        const val GRID_ROW_COUNT = 4
    }
}
