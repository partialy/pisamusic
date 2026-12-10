package cn.partialy.pm.ui.player.controller

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.queue.moveByKey
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState

/**
 * 播放页底部队列列表适配器。
 */
internal class PlayerQueueAdapter(
    private var songs: List<SongInfo>,
    private var currentPlayingKey: String?,
    private val onItemClick: (SongInfo) -> Unit,
    private val onRemoveClick: (SongInfo) -> Unit,
    private val readOnly: Boolean = false,
    private val onLoveClick: ((SongInfo) -> Unit)? = null,
) : RecyclerView.Adapter<PlayerQueueAdapter.ViewHolder>() {

    var onStartDrag: ((RecyclerView.ViewHolder) -> Unit)? = null
    var onEnterSort: (() -> Boolean)? = null
    var sorting = false
        private set
    private var previewing = false
    private var playing = false
    private var favoriteKeys: Set<String> = emptySet()

    fun updateFavorites(keys: Set<String>) {
        if (favoriteKeys == keys) return
        val changed = (favoriteKeys - keys) + (keys - favoriteKeys)
        favoriteKeys = keys
        songs.forEachIndexed { index, song ->
            if (songIdentityKey(song) in changed) notifyItemChanged(index)
        }
    }

    fun setPlaying(value: Boolean) {
        if (playing == value) return
        playing = value
        currentPlayingKey?.let(::indexOfKey)?.takeIf { it >= 0 }?.let { notifyItemChanged(it) }
    }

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
            old[o] == new[n]
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ItemSongListBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val song = songs[position]
        val isCurrent = songIdentityKey(song) == currentPlayingKey
        holder.bind(
            song,
            isCurrent,
            playing && !readOnly,
            songIdentityKey(song) in favoriteKeys,
            showLove = !readOnly && !sorting && onLoveClick != null,
            showRemove = !readOnly,
            actions = SongListItemActions(
                onClick = if (!sorting && !readOnly) {
                    { songAt(holder.bindingAdapterPosition)?.let(onItemClick) }
                } else null,
                onLoveClick = if (!sorting && !readOnly && onLoveClick != null) {
                    { songAt(holder.bindingAdapterPosition)?.let(onLoveClick) }
                } else null,
                onMoreClick = if (!sorting && !readOnly) {
                    { songAt(holder.bindingAdapterPosition)?.let(onRemoveClick) }
                } else null,
            ),
        )
        val remove = holder.binding.btnMore
        remove.setImageResource(if (sorting) R.drawable.ic_queue_drag_handle_24 else R.drawable.ic_close_24dp)
        remove.contentDescription = holder.itemView.context.getString(
            if (sorting) R.string.queue_drag_handle else R.string.removeSongFromList,
        )
        remove.isEnabled = !readOnly
        remove.alpha = 1f
        remove.setOnTouchListener(if (sorting && !readOnly) View.OnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onStartDrag?.invoke(holder)
                true
            } else false
        } else null)
        val canLongPress = !readOnly && !sorting && onEnterSort != null
        holder.itemView.setOnLongClickListener(if (canLongPress) View.OnLongClickListener {
            !sorting && songAt(holder.bindingAdapterPosition) != null && onEnterSort?.invoke() == true
        } else null)
        holder.itemView.isLongClickable = canLongPress
    }

    override fun getItemCount() = songs.size

    class ViewHolder(val binding: ItemSongListBinding) : RecyclerView.ViewHolder(binding.root) {
        private val binder = SongListItemBinder(binding)

        fun bind(
            song: SongInfo,
            isCurrent: Boolean,
            playing: Boolean,
            liked: Boolean,
            showLove: Boolean,
            showRemove: Boolean,
            actions: SongListItemActions,
        ) {
            binder.bind(
                song = song,
                liked = liked,
                options = SongListItemOptions(showLove = showLove, showMore = showRemove),
                playbackState = SongListPlaybackState(if (isCurrent) song else null, playing),
                actions = actions,
            )
        }
    }
}
