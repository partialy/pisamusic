package cn.partialy.pm.ui.discover.nativeui.holders

import android.content.res.ColorStateList
import android.graphics.Color
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverHotKeywordsBinding
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import com.google.android.material.chip.Chip

internal class HotKeywordsHolder(
    private val binding: ItemDiscoverHotKeywordsBinding,
    private val onKeywordClick: (String) -> Unit,
    private val onSearchClick: () -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.HotKeywords) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val rose = DiscoverSemanticPalette.tone(ctx, "rose")
        binding.hotSectionBar.background = DiscoverSemanticPalette.pillBackground(rose.accent)
        binding.hotGoSearch.setOnClickListener { onSearchClick() }

        val group = binding.hotChipGroup
        group.removeAllViews()
        group.chipSpacingHorizontal = (8 * density).toInt()
        group.chipSpacingVertical = (4 * density).toInt()

        val primaryText = ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary)
        val neutralFill = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)
        val neutralStroke = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)

        item.keywords.take(12).forEachIndexed { index, hot ->
            val isTop = index < 3
            val chip = Chip(ctx).apply {
                text = if (isTop) "${index + 1}. ${hot.keyword}" else hot.keyword
                isCheckable = false
                isClickable = true
                textSize = 12.5f
                chipCornerRadius = 999f * density
                chipStrokeWidth = 1f * density
                chipMinHeight = 32f * density
                if (isTop) {
                    chipBackgroundColor = ColorStateList.valueOf(
                        DiscoverSemanticPalette.withAlpha(rose.accent, 28),
                    )
                    chipStrokeColor = ColorStateList.valueOf(rose.stroke)
                    setTextColor(rose.accent)
                } else {
                    chipBackgroundColor = ColorStateList.valueOf(neutralFill)
                    chipStrokeColor = ColorStateList.valueOf(neutralStroke)
                    setTextColor(primaryText)
                }
                setEnsureMinTouchTargetSize(false)
                setOnClickListener { onKeywordClick(hot.keyword) }
            }
            group.addView(chip)
        }
    }
}
