package cn.partialy.pm.ui.dialog

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import cn.partialy.pm.R
import cn.partialy.pm.model.DownloadQualityOption
import com.google.android.material.card.MaterialCardView
import kotlin.math.roundToInt

internal class OptionPickerRows private constructor(
    private val rows: List<Row>,
    private val selectedBackgroundColor: Int,
    private val brandColor: Int,
    private val normalTextColor: Int,
    private val summaryTextColor: Int,
    private val disabledTextColor: Int,
    selectedIndex: Int,
) {
    var selectedIndex: Int = selectedIndex
        private set

    fun select(index: Int) {
        if (index !in rows.indices || !rows[index].enabled) return
        selectedIndex = index
        rows.forEachIndexed { rowIndex, row ->
            val selected = row.enabled && rowIndex == selectedIndex
            row.card.setCardBackgroundColor(
                if (selected) selectedBackgroundColor else Color.TRANSPARENT,
            )
            row.label.setTextColor(
                when {
                    !row.enabled -> disabledTextColor
                    selected -> brandColor
                    else -> normalTextColor
                },
            )
            row.label.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            row.summary.setTextColor(if (row.enabled) summaryTextColor else disabledTextColor)
            ImageViewCompat.setImageTintList(
                row.check,
                ColorStateList.valueOf(if (row.enabled) brandColor else disabledTextColor),
            )
            row.label.alpha = if (row.enabled) ENABLED_ALPHA else DISABLED_ALPHA
            row.summary.alpha = if (row.enabled) ENABLED_ALPHA else DISABLED_ALPHA
            row.check.alpha = if (row.enabled) ENABLED_ALPHA else DISABLED_ALPHA
            row.check.visibility = if (selected) View.VISIBLE else View.GONE
        }
    }

    private data class Row(
        val card: MaterialCardView,
        val label: TextView,
        val summary: TextView,
        val check: ImageView,
        val enabled: Boolean,
    )

    private data class PickerOption(
        val label: String,
        val summary: String? = null,
        val enabled: Boolean = true,
        val badge: String? = null,
    )

    companion object {
        private const val ENABLED_ALPHA = 1f
        private const val DISABLED_ALPHA = 0.42f

        fun bind(
            context: Context,
            container: LinearLayout,
            labels: List<CharSequence>,
            selectedIndex: Int,
            allowNoSelection: Boolean = false,
            onOptionClick: ((index: Int, alreadySelected: Boolean) -> Unit)? = null,
        ): OptionPickerRows = bindOptions(
            context = context,
            container = container,
            options = labels.mapIndexed { index, label ->
                SettingsOption(id = index.toString(), label = label.toString())
            },
            selectedIndex = selectedIndex,
            allowNoSelection = allowNoSelection,
            onOptionClick = onOptionClick,
        )

        fun bindQualityOptions(
            context: Context,
            container: LinearLayout,
            options: List<DownloadQualityOption>,
            selectedIndex: Int,
            allowNoSelection: Boolean = false,
            onOptionClick: ((index: Int, alreadySelected: Boolean) -> Unit)? = null,
            onDisabledOptionClick: ((DownloadQualityOption) -> Unit)? = null,
        ): OptionPickerRows = bindRows(
            context = context,
            container = container,
            options = options.map { option ->
                PickerOption(
                    label = option.displayLabel(context),
                    enabled = option.enabled,
                    badge = option.badgeRes?.let { context.getString(it) },
                )
            },
            selectedIndex = selectedIndex,
            allowNoSelection = allowNoSelection,
            onOptionClick = onOptionClick,
            onDisabledOptionClick = onDisabledOptionClick?.let { callback ->
                { index -> callback(options[index]) }
            },
        )

        fun bindOptions(
            context: Context,
            container: LinearLayout,
            options: List<SettingsOption>,
            selectedIndex: Int,
            allowNoSelection: Boolean = false,
            onOptionClick: ((index: Int, alreadySelected: Boolean) -> Unit)? = null,
            onDisabledOptionClick: ((SettingsOption) -> Unit)? = null,
        ): OptionPickerRows = bindRows(
            context = context,
            container = container,
            options = options.map { option ->
                PickerOption(
                    label = option.label,
                    summary = option.summary,
                    enabled = option.enabled,
                    badge = option.badge,
                )
            },
            selectedIndex = selectedIndex,
            allowNoSelection = allowNoSelection,
            onOptionClick = onOptionClick,
            onDisabledOptionClick = onDisabledOptionClick?.let { callback ->
                { index -> callback(options[index]) }
            },
        )

        private fun bindRows(
            context: Context,
            container: LinearLayout,
            options: List<PickerOption>,
            selectedIndex: Int,
            allowNoSelection: Boolean,
            onOptionClick: ((index: Int, alreadySelected: Boolean) -> Unit)?,
            onDisabledOptionClick: ((Int) -> Unit)?,
        ): OptionPickerRows {
            val brandColor = ContextCompat.getColor(context, R.color.search_brand)
            val selectedBgColor = ContextCompat.getColor(context, R.color.search_brand_soft)
            val normalTextColor = ContextCompat.getColor(context, R.color.search_text_primary)
            val summaryTextColor = ContextCompat.getColor(context, R.color.search_text_secondary)
            val disabledTextColor = summaryTextColor
            val mutedBadgeBgColor = ContextCompat.getColor(context, R.color.pm_sheet_secondary_button_bg)
            val mutedBadgeTextColor = ContextCompat.getColor(context, R.color.pm_sheet_secondary_button_text)
            val rowGapPx = (2f * context.resources.displayMetrics.density).roundToInt()

            val rows = options.mapIndexed { index, option ->
                val card = LayoutInflater.from(context).inflate(
                    R.layout.item_settings_option_sheet_row,
                    container,
                    false,
                ) as MaterialCardView
                val label = card.findViewById<TextView>(R.id.optionLabel)
                val summary = card.findViewById<TextView>(R.id.optionSummary)
                val badge = card.findViewById<TextView>(R.id.optionBadge)
                val check = card.findViewById<ImageView>(R.id.optionCheck)

                label.text = option.label
                label.setTextColor(if (option.enabled) normalTextColor else disabledTextColor)
                label.setTypeface(null, Typeface.NORMAL)
                label.alpha = if (option.enabled) ENABLED_ALPHA else DISABLED_ALPHA

                summary.text = option.summary.orEmpty()
                summary.visibility = if (option.summary.isNullOrEmpty()) View.GONE else View.VISIBLE
                summary.setTextColor(if (option.enabled) summaryTextColor else disabledTextColor)
                summary.alpha = if (option.enabled) ENABLED_ALPHA else DISABLED_ALPHA

                badge.text = option.badge.orEmpty()
                badge.visibility = if (option.badge.isNullOrEmpty()) View.GONE else View.VISIBLE
                badge.setTextColor(if (option.enabled) brandColor else mutedBadgeTextColor)
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(if (option.enabled) selectedBgColor else mutedBadgeBgColor)
                }

                ImageViewCompat.setImageTintList(check, ColorStateList.valueOf(brandColor))
                val handlesClick = option.enabled || onDisabledOptionClick != null
                card.isClickable = handlesClick
                card.isFocusable = handlesClick
                if (!handlesClick) card.foreground = null
                card.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = rowGapPx
                }
                container.addView(card)
                Row(card, label, summary, check, option.enabled)
            }

            val fallbackIndex = if (allowNoSelection) -1 else rows.indexOfFirst { it.enabled }
            val initialIndex = selectedIndex
                .takeIf { it in rows.indices && rows[it].enabled }
                ?: fallbackIndex
            val selection = OptionPickerRows(
                rows = rows,
                selectedBackgroundColor = selectedBgColor,
                brandColor = brandColor,
                normalTextColor = normalTextColor,
                summaryTextColor = summaryTextColor,
                disabledTextColor = disabledTextColor,
                selectedIndex = initialIndex,
            )

            rows.forEachIndexed { index, row ->
                if (row.enabled) {
                    row.card.setOnClickListener {
                        val alreadySelected = index == selection.selectedIndex
                        if (!alreadySelected) {
                            selection.select(index)
                        }
                        onOptionClick?.invoke(index, alreadySelected)
                    }
                } else if (onDisabledOptionClick != null) {
                    row.card.setOnClickListener { onDisabledOptionClick(index) }
                }
            }
            if (selection.selectedIndex >= 0) selection.select(selection.selectedIndex)
            return selection
        }
    }
}
