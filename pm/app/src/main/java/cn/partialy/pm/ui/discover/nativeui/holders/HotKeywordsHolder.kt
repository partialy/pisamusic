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

    fun bind(item: DiscoverBlockItem.HotKeywords, tabletWideMode: Boolean = false, paired: Boolean = false) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val rose = DiscoverSemanticPalette.tone(ctx, "rose")
        if (tabletWideMode) {
            val pad = (15 * density).toInt()
            binding.root.setPadding(pad, pad, pad, pad)
            binding.root.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(ContextCompat.getColor(ctx, R.color.pm_sheet_surface))
                setStroke((1f * density).toInt().coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline))
            }
            binding.root.minimumHeight = if (paired) (212 * density).toInt() else 0
        } else {
            val sidePad = (16 * density).toInt()
            binding.root.setPadding(sidePad, 0, sidePad, (14 * density).toInt())
            binding.root.background = null
            binding.root.minimumHeight = 0
        }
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
