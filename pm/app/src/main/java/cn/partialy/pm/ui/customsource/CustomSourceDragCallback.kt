package cn.partialy.pm.ui.customsource

import android.animation.ValueAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

internal class CustomSourceDragCallback(
    private val recyclerView: RecyclerView,
    private val adapter: CustomSourceListAdapter,
    private val canSort: () -> Boolean,
    private val onCommitOrder: (List<String>) -> Unit,
) {
    private var draggingHolder: RecyclerView.ViewHolder? = null
    private var startIds: List<String> = emptyList()
    private var cancelled = false

    private val helper = ItemTouchHelper(object : ItemTouchHelper.Callback() {
        override fun isLongPressDragEnabled(): Boolean = false
        override fun isItemViewSwipeEnabled(): Boolean = false

        override fun getMovementFlags(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
        ): Int {
            return if (canSort() && viewHolder.bindingAdapter === adapter) {
                makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            } else {
                0
            }
        }

        override fun canDropOver(
            recyclerView: RecyclerView,
            current: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
        ): Boolean = current.bindingAdapter === adapter && target.bindingAdapter === adapter

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG &&
                viewHolder != null &&
                viewHolder.bindingAdapter === adapter &&
                canSort()
            ) {
                draggingHolder = viewHolder
                startIds = adapter.currentIds()
                cancelled = false
                adapter.beginPreview()
                if (ValueAnimator.areAnimatorsEnabled()) {
                    viewHolder.itemView.animate()
                        .scaleX(1.015f)
                        .scaleY(1.015f)
                        .translationZ(12f)
                        .setDuration(140L)
                        .start()
                }
            }
            super.onSelectedChanged(viewHolder, actionState)
        }

        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
        ): Boolean {
            if (cancelled || !canSort() || target.bindingAdapter !== adapter) return false
            return adapter.previewMove(
                viewHolder.bindingAdapterPosition,
                target.bindingAdapterPosition,
            )
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            viewHolder.itemView.animate().cancel()
            viewHolder.itemView.scaleX = 1f
            viewHolder.itemView.scaleY = 1f
            viewHolder.itemView.translationZ = 0f

            if (draggingHolder !== viewHolder) return
            draggingHolder = null
            val finalIds = adapter.endPreview()
            val moved = !cancelled && canSort() && finalIds != startIds
            startIds = emptyList()
            if (moved) {
                recyclerView.post { onCommitOrder(finalIds) }
            }
        }
    })

    init {
        helper.attachToRecyclerView(recyclerView)
        adapter.onStartDrag = { holder ->
            if (canSort() && draggingHolder == null) {
                helper.startDrag(holder)
            }
        }
    }

    fun release() {
        cancelled = true
        draggingHolder = null
        adapter.onStartDrag = null
        helper.attachToRecyclerView(null)
    }
}
