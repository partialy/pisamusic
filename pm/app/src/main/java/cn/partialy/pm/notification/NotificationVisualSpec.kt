package cn.partialy.pm.notification

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.annotation.DrawableRes
import cn.partialy.pm.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 通知中心视觉与分组规范（对齐 `pm/design-html/通知中心/notification-center.html`）：
 * - 6 套秩序语义色板（sky / emerald / violet / amber / rose / neutral），支持浅/深双主题；
 * - 可扩展类型元数据解析，未知未来 category 自动兜底 neutral + bell；
 * - 「今天 / 更早 / 历史通知」时间分组与设计稿一致的相对/完整时间格式。
 */
internal object NotificationVisualSpec {

    enum class Tone(val dotColor: Int) {
        SKY(Color.parseColor("#0EA5E9")),
        EMERALD(Color.parseColor("#10B981")),
        VIOLET(Color.parseColor("#8B5CF6")),
        AMBER(Color.parseColor("#F59E0B")),
        ROSE(Color.parseColor("#F43F5E")),
        NEUTRAL(Color.parseColor("#64748B")),
    }

    data class TonePalette(
        val bgStart: Int,
        val bgCenter: Int,
        val bgEnd: Int,
        val stroke: Int,
        val fg: Int,
        val chipBg: Int,
    )

    data class CategoryMeta(
        val key: String,
        val label: String,
        val tone: Tone,
        @DrawableRes val iconRes: Int,
    )

    sealed interface ListRow {
        data class GroupHeader(val label: String) : ListRow
        data class NotificationItem(
            val item: NotificationListItemDto,
            val showBottomDivider: Boolean,
        ) : ListRow
        data class Footer(val hasMore: Boolean) : ListRow
    }

    val defaultCategories: List<CategoryMeta> = listOf(
        CategoryMeta(
            key = "benefit",
            label = "权益奖励",
            tone = Tone.EMERALD,
            iconRes = R.drawable.ic_notification_gift_24,
        ),
        CategoryMeta(
            key = "interaction",
            label = "互动反馈",
            tone = Tone.VIOLET,
            iconRes = R.drawable.ic_msg_success_24,
        ),
        CategoryMeta(
            key = "system",
            label = "系统通知",
            tone = Tone.SKY,
            iconRes = R.drawable.ic_sider_announcement_24,
        ),
    )

    fun resolveCategory(category: String): CategoryMeta {
        val normalized = category.trim().lowercase(Locale.US)
        defaultCategories.firstOrNull { it.key == normalized }?.let { return it }
        return when (normalized) {
            "reward" -> CategoryMeta("reward", "奖励发放", Tone.EMERALD, R.drawable.ic_notification_gift_24)
            "service" -> CategoryMeta("service", "业务反馈", Tone.VIOLET, R.drawable.ic_msg_success_24)
            "reminder" -> CategoryMeta("reminder", "到期提醒", Tone.AMBER, R.drawable.ic_alarm_24)
            "activity" -> CategoryMeta("activity", "活动通知", Tone.ROSE, R.drawable.ic_firefly_star)
            else -> CategoryMeta(
                key = normalized.ifBlank { "other" },
                label = if (normalized.isBlank()) "其他通知" else "通知 ($normalized)",
                tone = Tone.NEUTRAL,
                iconRes = R.drawable.ic_notifications_24,
            )
        }
    }

    /** 优先根据单条通知下发的 tone（如 amber/rose 提醒类）呈现语义色，未指定则沿用分类默认色。 */
    fun resolveItemTone(category: String, rawTone: String?): Tone = when (rawTone?.trim()?.lowercase(Locale.US)) {
        "emerald" -> Tone.EMERALD
        "amber" -> Tone.AMBER
        "violet" -> Tone.VIOLET
        "rose" -> Tone.ROSE
        "muted", "neutral" -> Tone.NEUTRAL
        "brand", "sky" -> resolveCategory(category).tone
        else -> resolveCategory(category).tone
    }

    fun resolveItemIcon(category: String, rawTone: String?): Int {
        val tone = resolveItemTone(category, rawTone)
        return when {
            tone == Tone.AMBER && category == "system" -> R.drawable.ic_alarm_24
            tone == Tone.ROSE && category == "system" -> R.drawable.ic_warning_24
            else -> resolveCategory(category).iconRes
        }
    }

    fun palette(tone: Tone, isDark: Boolean): TonePalette = if (!isDark) {
        when (tone) {
            Tone.SKY -> TonePalette(
                bgStart = Color.parseColor("#F2F9FF"),
                bgCenter = Color.parseColor("#E1F1FF"),
                bgEnd = Color.parseColor("#CFE8FF"),
                stroke = Color.argb(41, 2, 132, 199),
                fg = Color.parseColor("#0369A1"),
                chipBg = Color.argb(26, 14, 165, 233),
            )
            Tone.EMERALD -> TonePalette(
                bgStart = Color.parseColor("#F0FDF7"),
                bgCenter = Color.parseColor("#DCFCE9"),
                bgEnd = Color.parseColor("#C7F6DC"),
                stroke = Color.argb(41, 5, 150, 105),
                fg = Color.parseColor("#047857"),
                chipBg = Color.argb(26, 16, 185, 129),
            )
            Tone.VIOLET -> TonePalette(
                bgStart = Color.parseColor("#F7F4FF"),
                bgCenter = Color.parseColor("#EDE6FF"),
                bgEnd = Color.parseColor("#E2D8FF"),
                stroke = Color.argb(41, 124, 58, 237),
                fg = Color.parseColor("#6D28D9"),
                chipBg = Color.argb(26, 139, 92, 246),
            )
            Tone.AMBER -> TonePalette(
                bgStart = Color.parseColor("#FFFBF0"),
                bgCenter = Color.parseColor("#FFF2D6"),
                bgEnd = Color.parseColor("#FFE8BA"),
                stroke = Color.argb(41, 217, 119, 6),
                fg = Color.parseColor("#B45309"),
                chipBg = Color.argb(28, 245, 158, 11),
            )
            Tone.ROSE -> TonePalette(
                bgStart = Color.parseColor("#FFF5F7"),
                bgCenter = Color.parseColor("#FFE8EE"),
                bgEnd = Color.parseColor("#FFDCE6"),
                stroke = Color.argb(41, 225, 29, 72),
                fg = Color.parseColor("#E11D48"),
                chipBg = Color.argb(26, 244, 63, 94),
            )
            Tone.NEUTRAL -> TonePalette(
                bgStart = Color.parseColor("#F4F6FA"),
                bgCenter = Color.parseColor("#EFF2F7"),
                bgEnd = Color.parseColor("#EAEDF4"),
                stroke = Color.argb(41, 100, 116, 139),
                fg = Color.parseColor("#475569"),
                chipBg = Color.argb(26, 100, 116, 139),
            )
        }
    } else {
        when (tone) {
            Tone.SKY -> TonePalette(
                bgStart = Color.argb(56, 14, 165, 233),
                bgCenter = Color.argb(38, 2, 132, 199),
                bgEnd = Color.argb(23, 2, 132, 199),
                stroke = Color.argb(61, 125, 211, 252),
                fg = Color.parseColor("#7DD3FC"),
                chipBg = Color.argb(41, 56, 189, 248),
            )
            Tone.EMERALD -> TonePalette(
                bgStart = Color.argb(51, 16, 185, 129),
                bgCenter = Color.argb(35, 5, 150, 105),
                bgEnd = Color.argb(23, 5, 150, 105),
                stroke = Color.argb(61, 110, 231, 183),
                fg = Color.parseColor("#6EE7B7"),
                chipBg = Color.argb(41, 52, 211, 153),
            )
            Tone.VIOLET -> TonePalette(
                bgStart = Color.argb(56, 139, 92, 246),
                bgCenter = Color.argb(38, 109, 40, 217),
                bgEnd = Color.argb(23, 109, 40, 217),
                stroke = Color.argb(61, 196, 181, 253),
                fg = Color.parseColor("#C4B5FD"),
                chipBg = Color.argb(41, 167, 139, 250),
            )
            Tone.AMBER -> TonePalette(
                bgStart = Color.argb(51, 245, 158, 11),
                bgCenter = Color.argb(35, 217, 119, 6),
                bgEnd = Color.argb(23, 217, 119, 6),
                stroke = Color.argb(61, 253, 230, 138),
                fg = Color.parseColor("#FDE68A"),
                chipBg = Color.argb(41, 251, 191, 36),
            )
            Tone.ROSE -> TonePalette(
                bgStart = Color.argb(56, 244, 63, 94),
                bgCenter = Color.argb(40, 225, 29, 72),
                bgEnd = Color.argb(26, 225, 29, 72),
                stroke = Color.argb(61, 253, 164, 175),
                fg = Color.parseColor("#FDA4AF"),
                chipBg = Color.argb(46, 244, 63, 94),
            )
            Tone.NEUTRAL -> TonePalette(
                bgStart = Color.argb(46, 148, 163, 184),
                bgCenter = Color.argb(32, 100, 116, 139),
                bgEnd = Color.argb(20, 100, 116, 139),
                stroke = Color.argb(56, 203, 213, 225),
                fg = Color.parseColor("#CBD5E1"),
                chipBg = Color.argb(41, 148, 163, 184),
            )
        }
    }

    fun createSoftIconBackground(
        tone: Tone,
        isDark: Boolean,
        cornerRadiusPx: Float,
        strokeWidthPx: Int,
    ): GradientDrawable {
        val p = palette(tone, isDark)
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(p.bgStart, p.bgCenter, p.bgEnd),
        ).apply {
            cornerRadius = cornerRadiusPx
            setStroke(strokeWidthPx, p.stroke)
        }
    }

    fun buildGroupedRows(
        items: List<NotificationListItemDto>,
        hasMore: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<ListRow> {
        if (items.isEmpty()) return emptyList()
        val todayStart = startOfDayMillis(nowMillis)
        val todayItems = items.filter { it.createdAt >= todayStart }
        val earlierItems = items.filter { it.createdAt < todayStart }

        val rows = ArrayList<ListRow>(items.size + 3)
        if (todayItems.isNotEmpty()) {
            rows += ListRow.GroupHeader("今天")
            todayItems.forEachIndexed { idx, item ->
                val isLastInGroup = idx == todayItems.lastIndex
                rows += ListRow.NotificationItem(item, showBottomDivider = !isLastInGroup)
            }
        }
        if (earlierItems.isNotEmpty()) {
            rows += ListRow.GroupHeader(if (todayItems.isNotEmpty()) "更早" else "历史通知")
            earlierItems.forEachIndexed { idx, item ->
                val isLastInGroup = idx == earlierItems.lastIndex
                rows += ListRow.NotificationItem(item, showBottomDivider = !isLastInGroup)
            }
        }
        rows += ListRow.Footer(hasMore = hasMore)
        return rows
    }

    fun formatRelativeTime(timestampMs: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val diff = nowMillis - timestampMs
        if (diff < 60_000L) return "刚刚"
        if (diff < 3_600_000L) return "${diff / 60_000L} 分钟前"
        if (diff < 86_400_000L) return "${diff / 3_600_000L} 小时前"
        val date = Date(timestampMs)
        return if (diff < 2 * 86_400_000L) {
            "昨天 ${SimpleDateFormat("HH:mm", Locale.CHINA).format(date)}"
        } else {
            SimpleDateFormat("MM-dd", Locale.CHINA).format(date)
        }
    }

    fun formatFullTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(timestampMs))
    }

    private fun startOfDayMillis(nowMillis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
