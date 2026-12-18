package cn.partialy.pm.librarysort

import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongAdapter
import cn.partialy.pm.ui.widget.batchselection.PmBatchSongItem

/** 单行拖动。位置以完整列表为准，显示窗口只负责渲染。 */
internal class BatchSongDrag(
    private val activity: ComponentActivity,
    private val binding: LayoutPmBatchSelectionBinding,
    private val adapter: PmBatchSongAdapter,
    private val sorting: LibrarySortController,
    private val keys: () -> List<String>,
    private val render: () -> Unit,
) {
    private val list = binding.batchRecyclerView
    private var original = emptyList<String>()
    private var snapshot: LibrarySort? = null
    private var from = -1
    private var to = -1
    private var enabled = false
    private var ready = false
    private var deferred = false
    private var released = false
    private fun canDrag() = !released && enabled && !sorting.saving && binding.searchInput.text.isNullOrBlank()
    private val helper = ItemTouchHelper(object : ItemTouchHelper.Callback() {
        override fun isLongPressDragEnabled() = false
        override fun isItemViewSwipeEnabled() = false
        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
        override fun getMovementFlags(rv: RecyclerView, holder: RecyclerView.ViewHolder) =
            if (canDrag()) makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) else 0

        override fun onMove(rv: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            if (!canDrag() || !adapter.dragging || snapshot != sorting.current) return false
            val dest = target.bindingAdapterPosition
            if (!adapter.movePreview(holder.bindingAdapterPosition, dest)) return false
            to = dest
            return true
        }

        override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(rv, holder)
            if (!adapter.dragging || released) return
            val start = from
            val end = to
            val state = snapshot
            val before = original
            rv.post {
                if (released || !adapter.dragging) return@post
                adapter.dragging = false
                val invalid = !canDrag() || state != sorting.current || keys() != before
                if (invalid || state == null || start == end) {
                    if (invalid) PmMessage.warning(activity, R.string.library_sort_changed)
                    if (deferred || invalid) render()
                } else {
                    val after = before.toMutableList().apply { add(end, removeAt(start)) }
                    sorting.save(state, LibrarySortMode.MANUAL, after, render)
                }
                deferred = false
                original = emptyList()
            }
        }
    })

    init {
        list.itemAnimator = DefaultItemAnimator().apply {
            supportsChangeAnimations = false
        }
        helper.attachToRecyclerView(list)
        binding.headerActionButton.apply {
            isVisible = true
            setImageResource(R.drawable.ic_sort_24)
            contentDescription = activity.getString(R.string.playlist_sort_title)
            setOnClickListener { if (!adapter.dragging) sorting.show(this) { keys() } }
        }
        adapter.onStartDrag = start@{ holder ->
            if (!ready || !canDrag() || adapter.dragging || list.isComputingLayout) return@start
            snapshot = sorting.current ?: return@start
            original = keys()
            from = holder.bindingAdapterPosition
            if (from !in original.indices) return@start
            to = from
            adapter.dragging = true
            helper.startDrag(holder)
        }
    }

    fun submit(items: List<PmBatchSongItem>, ready: Boolean, after: () -> Unit) {
        this.ready = ready
        enabled = ready && items.size > 1
        sorting.syncButton(binding.headerActionButton, R.color.search_text_primary, enabled = ready)
        if (adapter.dragging) {
            deferred = true
            if (items.size > adapter.itemCount && canDrag() && keys() == original) {
                val rows = items.toMutableList().apply { add(to, removeAt(from)) }
                adapter.submitSortable(rows, true)
            }
            return
        }
        adapter.submitSortable(items, enabled && binding.searchInput.text.isNullOrBlank())
        after()
    }

    fun release() {
        released = true
        adapter.onStartDrag = null
        helper.attachToRecyclerView(null)
        sorting.dismiss()
    }
}
