package cn.partialy.pm.ui.discover.nativeui.holders

import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverFaqBinding
import cn.partialy.pm.model.DiscoverFaqDto
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette

internal class FaqQuickHolder(
    private val binding: ItemDiscoverFaqBinding,
    private val onToggleFaq: (String) -> Unit,
    private val onViewAllClick: () -> Unit,
    private val onOpenFaqClick: (String) -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.FaqQuick) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val amber = DiscoverSemanticPalette.tone(ctx, "amber")
        binding.faqSectionBar.background = DiscoverSemanticPalette.pillBackground(amber.accent)

        binding.faqViewAll.isVisible = true
        binding.faqViewAll.setOnClickListener { onViewAllClick() }

        val container = binding.faqListContainer
        container.removeAllViews()
        item.faqs.take(3).forEachIndexed { idx, faq ->
            val hasSourceFaq = !faq.sourceFaqId.isNullOrBlank()
            val expanded = !hasSourceFaq && item.expandedFaqId == faq.id
            container.addView(buildFaqCard(ctx, density, faq, expanded, idx > 0, amber.accent))
        }
    }

    private fun buildFaqCard(
        ctx: android.content.Context,
        density: Float,
        faq: DiscoverFaqDto,
        expanded: Boolean,
        addTopMargin: Boolean,
        accentColor: Int,
    ): LinearLayout {
        val surface = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)
        val border = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = DiscoverSemanticPalette.pillBackground(
                surface,
                border,
                (1f * density).toInt().coerceAtLeast(1),
            ).apply { cornerRadius = 14f * density }
            setPadding((14 * density).toInt(), (12 * density).toInt(), (14 * density).toInt(), (12 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (addTopMargin) topMargin = (8 * density).toInt()
            }

            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }

            val qText = TextView(ctx).apply {
                text = faq.question
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * density).toInt()
                }
            }
            header.addView(qText)

            val chevron = ImageView(ctx).apply {
                setImageResource(R.drawable.ic_chevron_right_24)
                setColorFilter(accentColor)
                rotation = if (expanded) 90f else 0f
                layoutParams = LinearLayout.LayoutParams((16 * density).toInt(), (16 * density).toInt())
            }
            header.addView(chevron)
            addView(header)

            if (expanded) {
                val aText = TextView(ctx).apply {
                    text = faq.answer
                    textSize = 12.5f
                    setLineSpacing(2f * density, 1f)
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = (8 * density).toInt()
                    }
                }
                addView(aText)
            }

            setOnClickListener {
                val sourceId = faq.sourceFaqId?.trim()
                if (!sourceId.isNullOrEmpty()) {
                    onOpenFaqClick(sourceId)
                } else {
                    onToggleFaq(faq.id)
                }
            }
        }
    }
}
