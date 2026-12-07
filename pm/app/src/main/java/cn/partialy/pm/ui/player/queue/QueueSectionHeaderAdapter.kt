package cn.partialy.pm.ui.player.queue

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.databinding.ItemQueueSectionHeaderBinding

internal class QueueSectionHeaderAdapter(
    private val onToggle: (() -> Unit)? = null,
    private val onAction: (() -> Unit)? = null,
) : RecyclerView.Adapter<QueueSectionHeaderAdapter.Holder>() {
    private var title: String? = null
    private var toggle: String? = null
    private var action: String? = null

    fun update(title: String?, toggle: String? = null, action: String? = null) {
        val wasVisible = this.title != null
        if (this.title == title && this.toggle == toggle && this.action == action) return
        this.title = title
        this.toggle = toggle
        this.action = action
        when {
            !wasVisible && title != null -> notifyItemInserted(0)
            wasVisible && title == null -> notifyItemRemoved(0)
            title != null -> notifyItemChanged(0)
        }
    }

    override fun getItemCount() = if (title == null) 0 else 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        ItemQueueSectionHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
    )
    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
        sectionTitle.text = title
        sectionToggle.text = toggle
        sectionToggle.isVisible = toggle != null
        sectionAction.text = action
        sectionAction.isVisible = action != null
        root.setOnClickListener(if (onToggle != null) android.view.View.OnClickListener { onToggle.invoke() } else null)
        sectionAction.setOnClickListener { onAction?.invoke() }
    }

    class Holder(val binding: ItemQueueSectionHeaderBinding) : RecyclerView.ViewHolder(binding.root)
}
