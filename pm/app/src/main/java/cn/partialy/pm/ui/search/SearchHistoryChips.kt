package cn.partialy.pm.ui.search

import android.content.res.ColorStateList
import android.util.TypedValue
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivitySearchBinding
import com.google.android.material.chip.Chip

internal fun ActivitySearchBinding.renderSearchHistoryChips(
    historyList: List<String>,
    onSearch: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val context = root.context
    val resources = root.resources
    recentSearchLayout.isVisible = historyList.isNotEmpty()
    clearHistoryButton.isVisible = historyList.isNotEmpty()
    recentSearchChipGroup.removeAllViews()

    val density = resources.displayMetrics.density
    val chipBg = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.search_surface_muted))
    val chipStroke = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.search_hairline))
    val textColor = ContextCompat.getColor(context, R.color.search_text_primary)
    val closeTint = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.search_text_tertiary))
    val strokePx = resources.getDimensionPixelSize(R.dimen.search_history_chip_stroke_width)

    historyList.forEach { keyword ->
        val chip = Chip(context).apply {
            text = keyword
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            chipMinHeight = 32f * density
            chipCornerRadius = 999f * density
            setEnsureMinTouchTargetSize(false)
            isCloseIconVisible = true
            closeIconSize = 14f * density
            chipStartPadding = 12f * density
            chipEndPadding = 6f * density
            textStartPadding = 0f
            textEndPadding = 4f * density
            chipBackgroundColor = chipBg
            chipStrokeColor = chipStroke
            chipStrokeWidth = strokePx.toFloat()
            closeIconTint = closeTint
            setOnClickListener { onSearch(keyword) }
            setOnCloseIconClickListener { onDelete(keyword) }
        }
        recentSearchChipGroup.addView(chip)
    }
}
