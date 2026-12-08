package cn.partialy.pm.ui.player.queue

import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.queue.QueueMoveResult
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.player.controller.PlayerQueueAdapter

internal class QueueDragController(
    private val recycler: RecyclerView,
    private val music: MusicController,
    private val main: PlayerQueueAdapter,
    private val next: PlayerQueueAdapter,
    private val canSort: () -> Boolean,
    private val onDragging: (Boolean) -> Unit,
    private val onFinished: (QueueMoveResult) -> Unit,
) {
    private data class Drag(val adapter: PlayerQueueAdapter, val key: String, val revision: Long, val holder: RecyclerView.ViewHolder)
    private var drag: Drag? = null
    private var cancelled = false
    val dragging get() = drag != null

    private val helper = ItemTouchHelper(object : ItemTouchHelper.Callback() {
        override fun isLongPressDragEnabled() = false
        override fun isItemViewSwipeEnabled() = false
        override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
            val adapter = viewHolder.bindingAdapter
            return if (canSort() && (adapter === main || adapter === next)) {
                makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            } else 0
        }

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null && canSort()) {
                val adapter = viewHolder.bindingAdapter as? PlayerQueueAdapter
                val song = adapter?.songAt(viewHolder.bindingAdapterPosition)
                if (adapter != null && song != null) {
                    drag = Drag(adapter, songIdentityKey(song), music.queueRevision, viewHolder)
                    cancelled = false
                    adapter.beginPreview()
                    onDragging(true)
                }
            }
            super.onSelectedChanged(viewHolder, actionState)
        }

        override fun canDropOver(recyclerView: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean =
            current.bindingAdapter === target.bindingAdapter && drag?.adapter === target.bindingAdapter

        override fun onMove(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val current = drag ?: return false
            if (cancelled || !canSort() || current.revision != music.queueRevision ||
                current.adapter !== target.bindingAdapter) return false
            return current.adapter.previewMove(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            val current = drag?.takeIf { it.holder === viewHolder } ?: return
            drag = null
            val target = current.adapter.indexOfKey(current.key)
            current.adapter.endPreview()
            val result = if (cancelled || !canSort()) QueueMoveResult.Stale
            else if (current.adapter === main) music.moveQueueItem(current.key, target, current.revision)
            else music.movePlayNextItem(current.key, target, current.revision)
            onDragging(false)
            // Adapter diffs must not be dispatched from an ItemTouchHelper layout callback.
            recycler.post { onFinished(result) }
        }
    })

    init {
        helper.attachToRecyclerView(recycler)
        main.onStartDrag = { if (canSort() && !dragging) helper.startDrag(it) }
        next.onStartDrag = { if (canSort() && !dragging) helper.startDrag(it) }
    }

    fun cancel() {
        val active = drag ?: return
        cancelled = true
        drag = null
        active.adapter.endPreview()
        helper.attachToRecyclerView(null)
        onDragging(false)
        helper.attachToRecyclerView(recycler)
    }

    fun release() {
        cancelled = true
        drag?.adapter?.endPreview()
        drag = null
        main.onStartDrag = null
        next.onStartDrag = null
        helper.attachToRecyclerView(null)
        onDragging(false)
    }
}
