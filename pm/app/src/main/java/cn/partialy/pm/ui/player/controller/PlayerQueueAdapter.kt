package cn.partialy.pm.ui.player.controller

import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.MotionEvent
import android.widget.ImageButton
import androidx.core.view.isVisible
import cn.partialy.pm.player.queue.moveByKey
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
    private val readOnly: Boolean = false,
) : RecyclerView.Adapter<PlayerQueueAdapter.ViewHolder>() {

    var onStartDrag: ((RecyclerView.ViewHolder) -> Unit)? = null
    var onEnterSort: (() -> Boolean)? = null
    var sorting = false
        private set
    private var previewing = false

    fun setSortMode(value: Boolean) {
        if (sorting == value) return
        sorting = value
        notifyItemRangeChanged(0, itemCount)
    }

    fun songAt(position: Int): SongInfo? = songs.getOrNull(position)
    fun indexOfKey(key: String): Int = songs.indexOfFirst { songIdentityKey(it) == key }
    fun beginPreview() { previewing = true }
    fun endPreview() { previewing = false }
    fun previewMove(from: Int, to: Int): Boolean {
        val key = songAt(from)?.let(::songIdentityKey) ?: return false
        val updated = moveByKey(songs, key, to, ::songIdentityKey) ?: return false
        if (updated === songs) return false
        songs = updated
        notifyItemMoved(from, to)
        return true
    }

    fun updateSongs(newSongs: List<SongInfo>) {
        if (previewing || songs == newSongs) return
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
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val song = songs[position]
        val isCurrent = songIdentityKey(song) == currentPlayingKey
        holder.bind(song, isCurrent)
        holder.removeButton.isVisible = !readOnly
        holder.removeButton.setImageResource(if (sorting) R.drawable.ic_queue_drag_handle_24 else R.drawable.ic_close_24dp)
        holder.removeButton.contentDescription = holder.itemView.context.getString(if (sorting) R.string.queue_drag_handle else R.string.removeSongFromList)
        holder.removeButton.setOnClickListener {
            if (!sorting && !readOnly) songAt(holder.bindingAdapterPosition)?.let(onRemoveClick)
        }
        holder.removeButton.setOnTouchListener(if (sorting && !readOnly) View.OnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onStartDrag?.invoke(holder)
                true
            } else false
        } else null)
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (!sorting && !readOnly) songAt(pos)?.let(onItemClick)
        }
        val canLongPress = !readOnly && !sorting && onEnterSort != null
        holder.itemView.setOnLongClickListener(if (canLongPress) View.OnLongClickListener {
            // A consumed View long-click already performs LONG_PRESS haptic feedback.
            // Do not vibrate again manually: honor the system touch-feedback setting.
            !sorting && songAt(holder.bindingAdapterPosition) != null &&
                onEnterSort?.invoke() == true
        } else null)
        holder.itemView.isLongClickable = canLongPress
    }

    override fun getItemCount() = songs.size

    class ViewHolder(
        view: View,
    ) : RecyclerView.ViewHolder(view) {
        private val lineText: TextView = view.findViewById(R.id.songLineText)
        private val tagView: TextView = view.findViewById(R.id.songSourceTagTextView)
        val removeButton: ImageButton = view.findViewById(R.id.removeFromPlayList)

        fun bind(song: SongInfo, isCurrent: Boolean) {
            val ctx = itemView.context
            val separator = " - "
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
