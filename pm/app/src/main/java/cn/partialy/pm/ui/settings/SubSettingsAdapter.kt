package cn.partialy.pm.ui.settings

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSubSettingsOptionBinding
import cn.partialy.pm.databinding.ItemSubSettingsOptionRefreshedBinding
import cn.partialy.pm.databinding.ItemSubSettingsSectionBinding
import cn.partialy.pm.databinding.ItemSubSettingsSectionRefreshedBinding
import cn.partialy.pm.databinding.ItemSubSettingsStepperBinding
import cn.partialy.pm.databinding.ItemSubSettingsStepperRefreshedBinding
import cn.partialy.pm.databinding.ItemSubSettingsSwitchBinding
import cn.partialy.pm.databinding.ItemSubSettingsSwitchRefreshedBinding
import cn.partialy.pm.ui.player.LyricSettingsStepper
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import kotlin.math.roundToInt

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
        val inflater = LayoutInflater.from(parent.context)
        return if (refreshed) {
            RefreshedSectionViewHolder(ItemSubSettingsSectionRefreshedBinding.inflate(inflater, parent, false))
        } else {
            ClassicSectionViewHolder(ItemSubSettingsSectionBinding.inflate(inflater, parent, false))
        }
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

    abstract inner class SectionViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val holderSteppers = mutableListOf<LyricSettingsStepper>()

        internal fun registerStepper(stepper: LyricSettingsStepper) {
            holderSteppers.add(stepper)
            attachedSteppers.add(stepper)
        }

        fun releaseSteppers() {
            holderSteppers.forEach {
                it.stop()
                attachedSteppers.remove(it)
            }
            holderSteppers.clear()
        }

        abstract fun bind(section: SubSettingsSection)

        protected fun bindOptionalText(view: TextView, value: CharSequence?) {
            view.text = value ?: ""
            view.visibility = if (value.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** 经典模式：保持原有卡片分组与视觉零回归。 */
    private inner class ClassicSectionViewHolder(
        private val binding: ItemSubSettingsSectionBinding,
    ) : SectionViewHolder(binding.root) {

        override fun bind(section: SubSettingsSection) {
            releaseSteppers()
            binding.sectionTitle.apply {
                text = section.title
                visibility = if (section.title.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            binding.sectionItems.removeAllViews()
            section.items.forEachIndexed { index, item ->
                if (index > 0) binding.sectionItems.addView(createClassicDivider(binding.sectionItems))
                val view = createClassicItemView(binding.sectionItems, item)
                view.tag = item.id
                binding.sectionItems.addView(view)
            }
        }

        private fun createClassicItemView(parent: ViewGroup, item: SubSettingsItem): View = when (item) {
            is SubSettingsItem.Option -> createClassicTextRow(parent, item, item.value ?: item.pathCode, showChevron = true, clickable = true)
            is SubSettingsItem.Navigation -> createClassicTextRow(parent, item, item.value, showChevron = true, clickable = true)
            is SubSettingsItem.Info -> createClassicTextRow(parent, item, item.value ?: item.pathCode, showChevron = false, clickable = false)
            is SubSettingsItem.Switch -> createClassicSwitchView(parent, item)
            is SubSettingsItem.Stepper -> createClassicStepperView(parent, item)
        }

        private fun createClassicTextRow(
            parent: ViewGroup,
            item: SubSettingsItem,
            value: CharSequence?,
            showChevron: Boolean,
            clickable: Boolean,
        ): View {
            val row = ItemSubSettingsOptionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            row.titleTextView.text = item.title
            val sourceTag = (item as? SubSettingsItem.Option)?.sourceTag
            if (sourceTag != null) {
                SongSourceTagBinder.bind(row.sourceTagView, sourceTag)
            } else {
                SongSourceTagBinder.hide(row.sourceTagView)
            }
            bindOptionalText(row.summaryTextView, item.summary)
            bindOptionalText(row.valueTextView, value)
            row.chevronImageView.visibility = if (showChevron) View.VISIBLE else View.GONE
            row.root.isEnabled = item.enabled
            row.root.isClickable = clickable && item.enabled
            row.root.isFocusable = clickable && item.enabled
            row.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            row.root.setOnClickListener(
                if (clickable) View.OnClickListener { if (item.enabled) onItemClick(item) } else null,
            )
            return row.root
        }

        private fun createClassicSwitchView(parent: ViewGroup, item: SubSettingsItem.Switch): View {
            val row = ItemSubSettingsSwitchBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            row.titleTextView.text = item.title
            bindOptionalText(row.summaryTextView, item.summary)
            row.switchView.isChecked = item.checked
            row.switchView.isEnabled = item.enabled
            row.root.isEnabled = item.enabled
            row.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            row.root.setOnClickListener { if (item.enabled) row.switchView.toggle() }
            row.switchView.setOnCheckedChangeListener { _, checked ->
                if (item.enabled && checked != item.checked) {
                    if (item.systemManaged) row.switchView.isChecked = item.checked
                    onSwitchChanged(item, checked)
                }
            }
            return row.root
        }

        private fun createClassicStepperView(parent: ViewGroup, item: SubSettingsItem.Stepper): View {
            val row = ItemSubSettingsStepperBinding.inflate(LayoutInflater.from(parent.context), parent, false)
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
            registerStepper(stepper)
            return row.root
        }

        private fun createClassicDivider(parent: ViewGroup): View = View(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                parent.resources.getDimensionPixelSize(R.dimen.sub_settings_divider_height),
            ).apply {
                marginStart = parent.resources.getDimensionPixelSize(R.dimen.sub_settings_row_horizontal_padding)
            }
            setBackgroundResource(R.color.settings_card_inset_divider)
        }
    }

    /** 焕新模式（方案 A 无框直铺）：极净画布 + 语义竖标分组头 + 32dp 柔雾语义图标 + 缩进细分隔线。 */
    private inner class RefreshedSectionViewHolder(
        private val binding: ItemSubSettingsSectionRefreshedBinding,
    ) : SectionViewHolder(binding.root) {

        override fun bind(section: SubSettingsSection) {
            releaseSteppers()
            val hasHeader = !section.title.isNullOrEmpty()
            binding.sectionHeaderRow.visibility = if (hasHeader) View.VISIBLE else View.GONE
            if (hasHeader) {
                binding.sectionBar.setBackgroundResource(section.tone.sectionBarDrawableRes)
                binding.sectionTitle.text = section.title
                bindOptionalText(binding.sectionExtra, section.extraLabel)
            }
            bindOptionalText(binding.sectionFootnote, section.footnote)

            binding.sectionItems.removeAllViews()
            section.items.forEachIndexed { index, item ->
                if (index > 0) {
                    val prev = section.items[index - 1]
                    val indentWithIcon = prev.iconRes != 0 && item.iconRes != 0
                    binding.sectionItems.addView(createRefreshedDivider(binding.sectionItems, indentWithIcon))
                }
                val view = createRefreshedItemView(binding.sectionItems, item)
                view.tag = item.id
                binding.sectionItems.addView(view)
            }
        }

        private fun createRefreshedItemView(parent: ViewGroup, item: SubSettingsItem): View = when (item) {
            is SubSettingsItem.Option -> createRefreshedTextRow(
                parent = parent,
                item = item,
                value = item.value,
                pathCode = item.pathCode,
                accentValue = item.accentValue,
                valueTextColorRes = item.valueTextColorRes,
                dangerTitle = false,
                swatches = buildList {
                    item.valueSwatchColor?.let(::add)
                    addAll(item.valueSwatchColors)
                },
                showChevron = true,
                clickable = true,
            )
            is SubSettingsItem.Navigation -> createRefreshedTextRow(
                parent = parent,
                item = item,
                value = item.value,
                pathCode = null,
                accentValue = item.accentValue,
                valueTextColorRes = item.valueTextColorRes,
                dangerTitle = item.dangerTitle,
                swatches = item.valueSwatchColors,
                showChevron = true,
                clickable = true,
            )
            is SubSettingsItem.Info -> createRefreshedTextRow(
                parent = parent,
                item = item,
                value = item.value,
                pathCode = item.pathCode,
                accentValue = false,
                valueTextColorRes = 0,
                dangerTitle = false,
                swatches = emptyList(),
                showChevron = false,
                clickable = false,
            )
            is SubSettingsItem.Switch -> createRefreshedSwitchView(parent, item)
            is SubSettingsItem.Stepper -> createRefreshedStepperView(parent, item)
        }

        private fun createRefreshedTextRow(
            parent: ViewGroup,
            item: SubSettingsItem,
            value: CharSequence?,
            pathCode: CharSequence?,
            accentValue: Boolean,
            @ColorRes valueTextColorRes: Int,
            dangerTitle: Boolean,
            swatches: List<Int>,
            showChevron: Boolean,
            clickable: Boolean,
        ): View {
            val row = ItemSubSettingsOptionRefreshedBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            bindRowIcon(row.iconContainer, row.iconImageView, item.iconRes, item.iconTone)

            row.titleTextView.text = item.title
            if (dangerTitle) {
                row.titleTextView.setTextColor(ContextCompat.getColor(parent.context, R.color.settings_tone_rose_fg))
                row.titleTextView.setTypeface(row.titleTextView.typeface, Typeface.BOLD)
            } else {
                row.titleTextView.setTextColor(ContextCompat.getColor(parent.context, R.color.search_text_primary))
                row.titleTextView.setTypeface(null, Typeface.NORMAL)
            }

            val sourceTag = (item as? SubSettingsItem.Option)?.sourceTag
            if (sourceTag != null) {
                SongSourceTagBinder.bind(row.sourceTagView, sourceTag)
            } else {
                SongSourceTagBinder.hide(row.sourceTagView)
            }

            bindOptionalText(row.pathCodeTextView, pathCode)
            bindOptionalText(row.summaryTextView, item.summary)
            bindOptionalText(row.valueTextView, value)
            bindSwatches(row.valueSwatchesContainer, swatches)

            if (!value.isNullOrEmpty()) {
                val colorRes = when {
                    valueTextColorRes != 0 -> valueTextColorRes
                    accentValue -> R.color.search_brand
                    else -> R.color.search_text_secondary
                }
                row.valueTextView.setTextColor(ContextCompat.getColor(parent.context, colorRes))
                row.valueTextView.setTypeface(
                    null,
                    if (accentValue || valueTextColorRes != 0) Typeface.BOLD else Typeface.NORMAL,
                )
            }

            row.chevronImageView.visibility = if (showChevron) View.VISIBLE else View.GONE
            row.root.isEnabled = item.enabled
            row.root.isClickable = clickable && item.enabled
            row.root.isFocusable = clickable && item.enabled
            row.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            row.root.setOnClickListener(
                if (clickable) View.OnClickListener { if (item.enabled) onItemClick(item) } else null,
            )
            return row.root
        }

        private fun createRefreshedSwitchView(parent: ViewGroup, item: SubSettingsItem.Switch): View {
            val row = ItemSubSettingsSwitchRefreshedBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            bindRowIcon(row.iconContainer, row.iconImageView, item.iconRes, item.iconTone)
            row.titleTextView.text = item.title
            bindOptionalText(row.summaryTextView, item.summary)
            row.switchView.isChecked = item.checked
            row.switchView.isEnabled = item.enabled
            row.root.isEnabled = item.enabled
            row.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            row.root.setOnClickListener { if (item.enabled) row.switchView.toggle() }
            row.switchView.setOnCheckedChangeListener { _, checked ->
                if (item.enabled && checked != item.checked) {
                    if (item.systemManaged) row.switchView.isChecked = item.checked
                    onSwitchChanged(item, checked)
                }
            }
            return row.root
        }

        private fun createRefreshedStepperView(parent: ViewGroup, item: SubSettingsItem.Stepper): View {
            val row = ItemSubSettingsStepperRefreshedBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            bindRowIcon(row.iconContainer, row.iconImageView, item.iconRes, item.iconTone)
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
            registerStepper(stepper)
            return row.root
        }

        private fun bindRowIcon(
            container: View,
            iconView: ImageView,
            iconRes: Int,
            tone: SettingsTone,
        ) {
            if (iconRes == 0) {
                container.visibility = View.GONE
                return
            }
            container.visibility = View.VISIBLE
            container.setBackgroundResource(tone.iconPillBgRes)
            iconView.setImageResource(iconRes)
            ImageViewCompat.setImageTintList(
                iconView,
                ColorStateList.valueOf(ContextCompat.getColor(iconView.context, tone.iconTintColorRes)),
            )
        }

        private fun bindSwatches(container: LinearLayout, colors: List<Int>) {
            container.removeAllViews()
            if (colors.isEmpty()) {
                container.visibility = View.GONE
                return
            }
            container.visibility = View.VISIBLE
            val density = container.resources.displayMetrics.density
            val sizePx = (11f * density).roundToInt()
            val gapPx = (4f * density).roundToInt()
            val strokePx = (1.2f * density).roundToInt().coerceAtLeast(1)
            val strokeColor = ContextCompat.getColor(container.context, R.color.settings_refreshed_swatch_stroke)
            colors.take(4).forEachIndexed { idx, color ->
                val dot = View(container.context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                        setStroke(strokePx, strokeColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        if (idx > 0) marginStart = gapPx
                    }
                }
                container.addView(dot)
            }
        }

        private fun createRefreshedDivider(parent: ViewGroup, indentWithIcon: Boolean): View {
            val density = parent.resources.displayMetrics.density
            val startPx = ((if (indentWithIcon) 62f else 18f) * density).roundToInt()
            val endPx = (18f * density).roundToInt()
            return View(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    parent.resources.getDimensionPixelSize(R.dimen.sub_settings_divider_height),
                ).apply {
                    marginStart = startPx
                    marginEnd = endPx
                }
                setBackgroundResource(R.color.settings_card_inset_divider)
            }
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
