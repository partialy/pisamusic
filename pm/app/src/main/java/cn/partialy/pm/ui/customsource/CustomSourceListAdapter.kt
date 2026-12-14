package cn.partialy.pm.ui.customsource

import android.annotation.SuppressLint
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.databinding.ItemCustomSourceBinding

internal class CustomSourceListAdapter(
    private val onItemClick: (CustomSourceRecord) -> Unit,
    private val onToggleEnabled: (String, Boolean) -> Unit,
) : RecyclerView.Adapter<CustomSourceListAdapter.Holder>() {

    private var items: MutableList<CustomSourceRecord> = mutableListOf()
    private var masterEnabled: Boolean = false
    private var busyScriptId: String? = null
    private var reordering: Boolean = false
    private var previewingDrag: Boolean = false

    var onStartDrag: ((RecyclerView.ViewHolder) -> Unit)? = null

    init {
        setHasStableIds(true)
    }

    fun submit(
        records: List<CustomSourceRecord>,
        masterEnabled: Boolean,
        busyScriptId: String?,
        reordering: Boolean,
    ) {
        if (previewingDrag) return
        val oldList = items.toList()
        val oldMaster = this.masterEnabled
        val oldBusy = this.busyScriptId
        val oldReordering = this.reordering

        this.masterEnabled = masterEnabled
        this.busyScriptId = busyScriptId
        this.reordering = reordering

        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size
            override fun getNewListSize(): Int = records.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldList[oldItemPosition].id == records[newItemPosition].id

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = oldList[oldItemPosition]
                val next = records[newItemPosition]
                return old == next &&
                    oldMaster == masterEnabled &&
                    oldBusy == busyScriptId &&
                    oldReordering == reordering
            }
        })
        items = records.toMutableList()
        diff.dispatchUpdatesTo(this)
    }

    fun beginPreview() {
        previewingDrag = true
    }

    fun previewMove(from: Int, to: Int): Boolean {
        if (!previewingDrag || from !in items.indices || to !in items.indices || from == to) {
            return false
        }
        val moved = items.removeAt(from)
        items.add(to, moved)
        notifyItemMoved(from, to)
        return true
    }

    fun endPreview(): List<String> {
        previewingDrag = false
        return items.map { it.id }
    }

    fun currentIds(): List<String> = items.map { it.id }

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].id.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemCustomSourceBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position], position)
    }

    inner class Holder(
        private val binding: ItemCustomSourceBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(record: CustomSourceRecord, position: Int) {
            val ctx = binding.root.context
            val dimmed = !record.enabled || !masterEnabled
            binding.sourceCard.alpha = if (dimmed) 0.72f else 1f
            binding.priorityText.text = "#${position + 1}"

            val draggable = items.size > 1 && !reordering && busyScriptId == null
            binding.dragHandle.alpha = if (draggable) 1f else 0.35f
            binding.dragHandle.setOnTouchListener { _, event ->
                if (draggable && event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag?.invoke(this)
                }
                false
            }

            binding.sourceName.text = record.metadata.name.ifBlank {
                ctx.getString(R.string.custom_source_unnamed)
            }
            val version = record.metadata.version.trim()
            binding.sourceVersion.isVisible = version.isNotEmpty()
            if (version.isNotEmpty()) {
                binding.sourceVersion.text = if (version.startsWith("v", true)) version else "v$version"
            }

            val author = record.metadata.author.trim()
            binding.sourceAuthor.isVisible = author.isNotEmpty()
            binding.sourceAuthor.text = author

            bindTags(record)

            val switchEnabled = busyScriptId == null && !reordering
            binding.sourceEnableSwitch.setOnCheckedChangeListener(null)
            binding.sourceEnableSwitch.isChecked = record.enabled
            binding.sourceEnableSwitch.isEnabled = switchEnabled
            binding.sourceEnableSwitch.setOnCheckedChangeListener { _, checked ->
                if (checked != record.enabled) {
                    onToggleEnabled(record.id, checked)
                }
            }

            binding.sourceCard.setOnClickListener {
                onItemClick(record)
            }
        }

        private fun bindTags(record: CustomSourceRecord) {
            val ctx = binding.root.context
            val container = binding.tagsContainer
            container.removeAllViews()

            val gapPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                5f,
                ctx.resources.displayMetrics,
            ).toInt()

            val sortedCaps = CustomSourceDisplayMapper.sortCapabilities(record.capabilities)
            sortedCaps.forEachIndexed { idx, cap ->
                val tagView = TextView(ctx)
                CustomSourceDisplayMapper.bindPlatformBadge(tagView, cap.source)
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) marginStart = gapPx
                }
                container.addView(tagView, lp)
            }

            val qualities = CustomSourceDisplayMapper.distinctQualities(record.capabilities)
            if (sortedCaps.isNotEmpty() && qualities.isNotEmpty()) {
                val sep = View(ctx).apply {
                    setBackgroundColor(ContextCompat.getColor(ctx, R.color.settings_card_inset_divider))
                }
                val sepLp = LinearLayout.LayoutParams(
                    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1f, ctx.resources.displayMetrics)
                        .toInt().coerceAtLeast(1),
                    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 11f, ctx.resources.displayMetrics)
                        .toInt(),
                ).apply {
                    marginStart = gapPx + 2
                    marginEnd = gapPx + 2
                }
                container.addView(sep, sepLp)
            }

            qualities.forEachIndexed { idx, q ->
                val pill = CustomSourceDisplayMapper.createQualityPill(ctx, q, detailed = false)
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) marginStart = gapPx
                }
                container.addView(pill, lp)
            }
        }
    }
}
