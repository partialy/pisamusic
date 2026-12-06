package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverNewSongRowBinding
import cn.partialy.pm.databinding.ItemDiscoverNewSongsBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverNewSongItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import cn.partialy.pm.utils.SongCoverUrl
import coil.load

internal class NewSongsHolder(
    private val binding: ItemDiscoverNewSongsBinding,
    private val onSourceFilterClick: (String) -> Unit,
    private val onPlayAllClick: (List<SongInfo>) -> Unit,
    private val onSongClick: (SongInfo, List<SongInfo>) -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.NewSongs) {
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

        val filteredItems = if (activeSource == "all") {
            item.songs
        } else {
            item.songs.filter { it.sourceKey == activeSource }
        }.take(10)
        val filteredSongs = filteredItems.map { it.song }

        binding.btnPlayAllNewSongs.isVisible = filteredSongs.isNotEmpty()
        binding.btnPlayAllNewSongs.setOnClickListener {
            if (filteredSongs.isNotEmpty()) onPlayAllClick(filteredSongs)
        }

        val listContainer = binding.newSongsListContainer
        val inflater = LayoutInflater.from(ctx)
        listContainer.removeAllViews()
        filteredItems.forEachIndexed { idx, entry ->
            val rowBinding = ItemDiscoverNewSongRowBinding.inflate(inflater, listContainer, false)
            bindSongRow(rowBinding, entry, idx > 0, filteredSongs)
            listContainer.addView(rowBinding.root)
        }
    }

    private fun bindSongRow(
        row: ItemDiscoverNewSongRowBinding,
        entry: DiscoverNewSongItem,
        addTopMargin: Boolean,
        queue: List<SongInfo>,
    ) {
        val ctx = row.root.context
        val density = ctx.resources.displayMetrics.density
        val song = entry.song
        val surface = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)
        val border = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)

        row.root.background = DiscoverSemanticPalette.pillBackground(
            surface,
            border,
            (1f * density).toInt().coerceAtLeast(1),
        ).apply {
            cornerRadius = 14f * density
        }
        row.root.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            if (addTopMargin) topMargin = (8 * density).toInt()
        }

        val coverData = SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_SMALL)
        row.songCover.load(coverData) {
            crossfade(true)
            placeholder(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
        }

        row.songTitle.text = song.name
        row.songArtist.text = song.artist.ifBlank { "未知歌手" }

        val (tagBorder, tagFill, tagText) = if (entry.sourceKey == "wy") {
            Triple(
                ContextCompat.getColor(ctx, R.color.song_tag_wy_border),
                ContextCompat.getColor(ctx, R.color.song_tag_wy_fill),
                ContextCompat.getColor(ctx, R.color.song_tag_wy_text),
            )
        } else {
            Triple(
                ContextCompat.getColor(ctx, R.color.song_tag_kg_border),
                ContextCompat.getColor(ctx, R.color.song_tag_kg_fill),
                ContextCompat.getColor(ctx, R.color.song_tag_kg_text),
            )
        }
        row.songSourceTag.text = entry.sourceLabel
        row.songSourceTag.setTextColor(tagText)
        row.songSourceTag.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 4f * density
            setStroke((0.5f * density).toInt().coerceAtLeast(1), tagBorder)
            setColor(tagFill)
        }

        row.root.setOnClickListener { onSongClick(song, queue) }
        row.btnPlaySong.setOnClickListener { onSongClick(song, queue) }
    }
}
