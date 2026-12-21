package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverServiceGridBinding
import cn.partialy.pm.model.DiscoverServiceEntryDto
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette

internal class ServiceGridHolder(
    private val binding: ItemDiscoverServiceGridBinding,
    private val isBadgeVisible: (DiscoverServiceEntryDto) -> Boolean,
    private val onEntryClick: (DiscoverServiceEntryDto) -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.ServiceGrid, tabletWideMode: Boolean = false) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val sidePad = if (tabletWideMode) 0 else (16 * density).toInt()
        binding.root.setPadding(sidePad, 0, sidePad, (14 * density).toInt())
        binding.serviceSectionBar.background = DiscoverSemanticPalette.pillBackground(
            ContextCompat.getColor(ctx, R.color.discover_sky_accent),
        )

        val grid = binding.serviceGridContainer
        grid.removeAllViews()
        val entries = item.entries.take(4)
        val cols = if (tabletWideMode && entries.size >= 3) entries.size.coerceAtMost(4) else 2
        grid.columnCount = cols

        val gapPx = ((if (tabletWideMode) 12 else 10) * density).toInt()
        val halfGap = gapPx / 2
        entries.forEachIndexed { index, entry ->
            val col = index % cols
            val row = index / cols
            val card = buildServiceCard(ctx, density, entry)
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(row),
                GridLayout.spec(col, 1f),
            ).apply {
                width = 0
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                leftMargin = if (col == 0) 0 else halfGap
                rightMargin = if (col == cols - 1) 0 else halfGap
                topMargin = if (row > 0) gapPx else 0
            }
            card.layoutParams = lp
            grid.addView(card)
        }
    }

    private fun buildServiceCard(
        ctx: android.content.Context,
        density: Float,
        entry: DiscoverServiceEntryDto,
    ): FrameLayout {
        val toneKey = entry.tone.ifBlank { "sky" }
        val tone = DiscoverSemanticPalette.tone(ctx, toneKey)

        return FrameLayout(ctx).apply {
            background = DiscoverSemanticPalette.cardBackground(ctx, toneKey, 16f)
            setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }

            val icon = ImageView(ctx).apply {
                setImageResource(DiscoverSemanticPalette.serviceIconRes(entry.icon))
                setColorFilter(Color.WHITE)
                background = DiscoverSemanticPalette.iconBackground(ctx, toneKey, 10f)
                val pad = (7 * density).toInt()
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams((34 * density).toInt(), (34 * density).toInt())
            }
            row.addView(icon)

            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (10 * density).toInt()
                }
            }

            val title = TextView(ctx).apply {
                text = entry.title
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
            }
            textCol.addView(title)

            if (entry.subtitle.isNotBlank()) {
                val sub = TextView(ctx).apply {
                    text = entry.subtitle
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = (2 * density).toInt()
                    }
                }
                textCol.addView(sub)
            }
            row.addView(textCol)
            addView(row)

            if (isBadgeVisible(entry)) {
                val badgeView = View(ctx).apply {
                    background = DiscoverSemanticPalette.pillBackground(
                        ContextCompat.getColor(ctx, R.color.mine_card_rose_accent),
                    )
                    layoutParams = FrameLayout.LayoutParams((8 * density).toInt(), (8 * density).toInt()).apply {
                        gravity = Gravity.TOP or Gravity.END
                    }
                }
                addView(badgeView)
            }

            setOnClickListener { onEntryClick(entry) }
        }
    }
}
