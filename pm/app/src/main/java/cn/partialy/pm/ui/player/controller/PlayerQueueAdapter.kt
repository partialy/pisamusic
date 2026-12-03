package cn.partialy.pm.ui.player.controller

import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import com.google.android.material.color.MaterialColors

/**
 * 播放页底部队列列表适配器。
 */
internal class PlayerQueueAdapter(
    private var songs: List<SongInfo>,
    private var currentPlayingKey: String?,
    private val onItemClick: (SongInfo) -> Unit,
    private val onRemoveClick: (SongInfo) -> Unit,
) : RecyclerView.Adapter<PlayerQueueAdapter.ViewHolder>() {

    fun updateSongs(newSongs: List<SongInfo>) {
        val diff = DiffUtil.calculateDiff(SongDiffCallback(songs, newSongs))
        songs = newSongs
        diff.dispatchUpdatesTo(this)
    }

    fun setCurrentPlayingSong(song: SongInfo?) {
        val key = song?.let(::songIdentityKey)
        if (currentPlayingKey == key) return
        val oldIdx = songs.indexOfFirst { songIdentityKey(it) == currentPlayingKey }
        val newIdx = songs.indexOfFirst { songIdentityKey(it) == key }
        currentPlayingKey = key
        if (oldIdx >= 0) notifyItemChanged(oldIdx)
        if (newIdx >= 0) notifyItemChanged(newIdx)
    }

    private class SongDiffCallback(
        private val old: List<SongInfo>,
        private val new: List<SongInfo>,
    ) : DiffUtil.Callback() {
        override fun getOldListSize() = old.size
        override fun getNewListSize() = new.size
        override fun areItemsTheSame(o: Int, n: Int) =
            old[o].type == new[n].type && old[o].id == new[n].id

        override fun areContentsTheSame(o: Int, n: Int) =
            old[o].name == new[n].name && old[o].artist == new[n].artist
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_playlist_song, parent, false)
        return ViewHolder(view, onRemoveClick)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val song = songs[position]
        val isCurrent = songIdentityKey(song) == currentPlayingKey
        holder.bind(song, isCurrent)
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onItemClick(song)
        }
    }

    override fun getItemCount() = songs.size

    class ViewHolder(
        view: View,
        private val onRemoveClick: (SongInfo) -> Unit,
    ) : RecyclerView.ViewHolder(view) {
        private val lineText: TextView = view.findViewById(R.id.songLineText)
        private val tagView: TextView = view.findViewById(R.id.songSourceTagTextView)
        private val removeButton: View = view.findViewById(R.id.removeFromPlayList)

        fun bind(song: SongInfo, isCurrent: Boolean) {
            val ctx = itemView.context
            val separator = " - "
            removeButton.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onRemoveClick(song)
            }
            SongSourceTagBinder.bind(tagView, song.type)

            if (isCurrent) {
                itemView.setBackgroundColor(
                    ContextCompat.getColor(ctx, R.color.playlist_now_playing_row_bg),
                )
                lineText.text = buildString {
                    append(song.name)
                    append(separator)
                    append(song.artist)
                }
                lineText.setTextColor(ContextCompat.getColor(ctx, R.color.playlist_playing_text))
            } else {
                itemView.setBackgroundColor(Color.TRANSPARENT)
                val onSurface = MaterialColors.getColor(
                    itemView,
                    com.google.android.material.R.attr.colorOnSurface,
                    Color.BLACK,
                )
                val artistColor = ContextCompat.getColor(ctx, R.color.playlist_item_artist)
                val ssb = SpannableStringBuilder().apply {
                    append(song.name)
                    setSpan(
                        ForegroundColorSpan(onSurface),
                        0,
                        song.name.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    append(separator)
                    append(song.artist)
                    setSpan(
                        ForegroundColorSpan(artistColor),
                        song.name.length,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                lineText.text = ssb
            }
        }
    }
}
