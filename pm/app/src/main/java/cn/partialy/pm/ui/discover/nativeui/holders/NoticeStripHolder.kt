package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.databinding.ItemDiscoverNoticesBinding
import cn.partialy.pm.model.DiscoverNoticeDto
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette

internal class NoticeStripHolder(
    private val binding: ItemDiscoverNoticesBinding,
    private val onNoticeClick: (DiscoverNoticeDto) -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.NoticeStrip, tabletWideMode: Boolean = false) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val sidePad = if (tabletWideMode) 0 else (16 * density).toInt()
        val container = binding.noticeListContainer
        container.setPadding(sidePad, 0, sidePad, (10 * density).toInt())
        container.removeAllViews()

        item.notices.take(2).forEachIndexed { index, notice ->
            val row = buildNoticeRow(ctx, density, notice, index > 0)
            container.addView(row)
        }
    }

    private fun buildNoticeRow(
        ctx: android.content.Context,
        density: Float,
        notice: DiscoverNoticeDto,
        addTopMargin: Boolean,
    ): LinearLayout {
        val toneKey = when (notice.tone) {
            "warn" -> "amber"
            "info", "brand" -> "sky"
            "emerald", "amber", "rose", "violet", "sky" -> notice.tone
            else -> "sky"
        }
        val tone = DiscoverSemanticPalette.tone(ctx, toneKey)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = DiscoverSemanticPalette.cardBackground(ctx, toneKey, 12f)
            setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (40 * density).toInt(),
            ).apply {
                if (addTopMargin) topMargin = (6 * density).toInt()
            }

            val badge = TextView(ctx).apply {
                text = notice.badge.ifBlank { if (toneKey == "amber") "提示" else "公告" }
                textSize = 10.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = DiscoverSemanticPalette.pillBackground(tone.accent)
                setPadding((7 * density).toInt(), (2 * density).toInt(), (7 * density).toInt(), (2 * density).toInt())
            }
            addView(badge)

            val title = TextView(ctx).apply {
                text = notice.title
                textSize = 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (8 * density).toInt()
                    marginEnd = (6 * density).toInt()
                }
            }
            addView(title)

            val arrow = ImageView(ctx).apply {
                setImageResource(R.drawable.ic_chevron_right_24)
                setColorFilter(tone.accent)
                layoutParams = LinearLayout.LayoutParams((14 * density).toInt(), (14 * density).toInt())
            }
            addView(arrow)
            setOnClickListener { onNoticeClick(notice) }
        }
    }
}
