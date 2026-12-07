package cn.partialy.pm.ui.settings

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSubSettingsOptionBinding
import cn.partialy.pm.databinding.ItemSubSettingsSectionBinding
import cn.partialy.pm.databinding.ItemSubSettingsStepperBinding
import cn.partialy.pm.databinding.ItemSubSettingsSwitchBinding
import cn.partialy.pm.ui.player.LyricSettingsStepper
import cn.partialy.pm.ui.widget.SongSourceTagBinder

class SubSettingsAdapter(
    private val onItemClick: (SubSettingsItem) -> Unit,
    private val onSwitchChanged: (SubSettingsItem.Switch, Boolean) -> Unit,
    private val refreshed: Boolean = false,
    private val onStepperChanged: (SubSettingsItem.Stepper, Int) -> Unit = { _, _ -> },
) : ListAdapter<SubSettingsSection, SubSettingsAdapter.SectionViewHolder>(DIFF_CALLBACK) {

    private val attachedSteppers = linkedSetOf<LyricSettingsStepper>()

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SectionViewHolder {
        val binding = ItemSubSettingsSectionBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return SectionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SectionViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: SectionViewHolder) {
        holder.releaseSteppers()
        super.onViewRecycled(holder)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        stopAllSteppers()
        super.onDetachedFromRecyclerView(recyclerView)
    }

    fun commitAllSteppers() {
        attachedSteppers.toList().forEach { it.commit() }
    }

    fun stopAllSteppers() {
        attachedSteppers.toList().forEach { it.stop() }
        attachedSteppers.clear()
    }

    inner class SectionViewHolder(
        private val binding: ItemSubSettingsSectionBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        private val holderSteppers = mutableListOf<LyricSettingsStepper>()

        fun releaseSteppers() {
            holderSteppers.forEach {
                it.stop()
                attachedSteppers.remove(it)
            }
            holderSteppers.clear()
        }

        fun bind(section: SubSettingsSection) {
            releaseSteppers()
            binding.sectionTitle.apply {
                text = section.title
                visibility = if (section.title.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            if (refreshed) {
                val card = binding.sectionItems.parent as? com.google.android.material.card.MaterialCardView
                val density = binding.root.resources.displayMetrics.density
                card?.radius = 16 * density
                binding.sectionTitle.setTextColor(androidx.core.content.ContextCompat.getColor(binding.root.context, R.color.comment_text_secondary))
                binding.sectionTitle.setCompoundDrawablesRelative(
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(androidx.core.content.ContextCompat.getColor(binding.root.context, R.color.search_brand))
                        cornerRadius = 2 * density
                        setBounds(0, 0, (3 * density).toInt(), (14 * density).toInt())
                    }, null, null, null)
                binding.sectionTitle.compoundDrawablePadding = (8 * density).toInt()
            }
            binding.sectionItems.removeAllViews()
            section.items.forEachIndexed { index, item ->
                if (index > 0) binding.sectionItems.addView(createDivider(binding.sectionItems))
                val view = createItemView(binding.sectionItems, item)
                view.tag = item.id
                if (refreshed) {
                    val density = view.resources.displayMetrics.density
                    val pad = (16 * density).toInt()
                    view.setPadding(pad, (14 * density).toInt(), pad, (14 * density).toInt())
                    view.findViewById<android.widget.TextView>(R.id.titleTextView)?.apply {
                        textSize = 15f
                        maxLines = 2
                    }
                    view.findViewById<android.widget.TextView>(R.id.summaryTextView)?.maxLines = Int.MAX_VALUE
                }
                binding.sectionItems.addView(view)
            }
        }

        private fun createItemView(parent: ViewGroup, item: SubSettingsItem): View = when (item) {
            is SubSettingsItem.Option -> createTextRow(parent, item, item.value, showChevron = true, clickable = true)
            is SubSettingsItem.Navigation -> createTextRow(parent, item, item.value, showChevron = true, clickable = true)
            is SubSettingsItem.Info -> createTextRow(parent, item, item.value, showChevron = false, clickable = false)
            is SubSettingsItem.Switch -> createSwitchView(parent, item)
            is SubSettingsItem.Stepper -> createStepperView(parent, item)
        }

        private fun createTextRow(
            parent: ViewGroup,
            item: SubSettingsItem,
            value: CharSequence?,
            showChevron: Boolean,
            clickable: Boolean,
        ): View {
            val row = ItemSubSettingsOptionBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            row.titleTextView.text = item.title
            val sourceTag = (item as? SubSettingsItem.Option)?.sourceTag
            if (sourceTag != null) {
                SongSourceTagBinder.bind(row.sourceTagView, sourceTag)
            } else {
                SongSourceTagBinder.hide(row.sourceTagView)
            }
            if (refreshed && item.id == "download_location" && !value.isNullOrEmpty()) {
                bindOptionalText(row.summaryTextView, listOfNotNull(value, item.summary).joinToString("\n"))
                bindOptionalText(row.valueTextView, null)
            } else {
                bindOptionalText(row.summaryTextView, item.summary)
                bindOptionalText(row.valueTextView, value)
            }
            row.chevronImageView.visibility = if (showChevron) View.VISIBLE else View.GONE
            row.root.isEnabled = item.enabled
            row.root.isClickable = clickable && item.enabled
            row.root.isFocusable = clickable && item.enabled
            row.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            if (clickable) {
                row.root.setOnClickListener {
                    if (item.enabled) onItemClick(item)
                }
            } else {
                row.root.setOnClickListener(null)
            }
            return row.root
        }

        private fun createSwitchView(parent: ViewGroup, item: SubSettingsItem.Switch): View {
            val row = ItemSubSettingsSwitchBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            row.titleTextView.text = item.title
            bindOptionalText(row.summaryTextView, item.summary)
            row.switchView.isChecked = item.checked
            row.switchView.isEnabled = item.enabled
            row.root.isEnabled = item.enabled
            row.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            row.root.setOnClickListener {
                if (item.enabled) row.switchView.toggle()
            }
            row.switchView.setOnCheckedChangeListener { _, checked ->
                if (item.enabled && checked != item.checked) {
                    // 系统权限由系统设置决定，点击只发起操作，不提前显示授权成功。
                    if (item.systemManaged) row.switchView.isChecked = item.checked
                    onSwitchChanged(item, checked)
                }
            }
            return row.root
        }

        private fun createStepperView(parent: ViewGroup, item: SubSettingsItem.Stepper): View {
            val row = ItemSubSettingsStepperBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            row.titleTextView.text = item.title
            bindOptionalText(row.summaryTextView, item.summary)
            bindOptionalText(row.unitTextView, item.unitLabel)
            row.stepperInput.contentDescription = item.inputContentDescription ?: item.title
            row.root.isEnabled = item.enabled
            row.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA

            val stepper = LyricSettingsStepper(
                input = row.stepperInput,
                minus = row.stepperMinus,
                plus = row.stepperPlus,
                range = item.range,
                initialValue = item.value,
                onApply = { applied -> onStepperChanged(item, applied) },
            )
            stepper.setEnabled(item.enabled)
            holderSteppers.add(stepper)
            attachedSteppers.add(stepper)
            return row.root
        }

        private fun bindOptionalText(view: android.widget.TextView, value: CharSequence?) {
            view.text = value ?: ""
            view.visibility = if (value.isNullOrEmpty()) View.GONE else View.VISIBLE
        }

        private fun createDivider(parent: ViewGroup): View = View(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                parent.resources.getDimensionPixelSize(R.dimen.sub_settings_divider_height),
            ).apply {
                marginStart = parent.resources.getDimensionPixelSize(R.dimen.sub_settings_row_horizontal_padding)
            }
            setBackgroundResource(R.color.settings_card_inset_divider)
        }
    }

    private companion object {
        private const val DISABLED_ALPHA = 0.45f

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<SubSettingsSection>() {
            override fun areItemsTheSame(
                oldItem: SubSettingsSection,
                newItem: SubSettingsSection,
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: SubSettingsSection,
                newItem: SubSettingsSection,
            ): Boolean = oldItem == newItem
        }
    }
}
