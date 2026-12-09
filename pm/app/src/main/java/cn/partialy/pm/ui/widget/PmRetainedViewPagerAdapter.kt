package cn.partialy.pm.ui.widget

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView

/** Fixed, small page sets retain the original views, adapters and scroll state. */
internal class PmRetainedViewPagerAdapter(private val pages: List<View>) :
    RecyclerView.Adapter<PmRetainedViewPagerAdapter.Holder>() {
    class Holder(val host: FrameLayout) : RecyclerView.ViewHolder(host)

    private var visibleCount = pages.size
    override fun getItemCount() = visibleCount
    fun setVisiblePageCount(count: Int) {
        val next = count.coerceIn(0, pages.size)
        if (next == visibleCount) return
        val old = visibleCount
        visibleCount = next
        if (next > old) notifyItemRangeInserted(old, next - old)
        else notifyItemRangeRemoved(next, old - next)
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        FrameLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -1)
        }
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val page = pages[position]
        (page.parent as? ViewGroup)?.removeView(page)
        holder.host.removeAllViews()
        holder.host.addView(page, FrameLayout.LayoutParams(-1, -1))
    }

    override fun onViewRecycled(holder: Holder) {
        holder.host.removeAllViews()
        super.onViewRecycled(holder)
    }
}