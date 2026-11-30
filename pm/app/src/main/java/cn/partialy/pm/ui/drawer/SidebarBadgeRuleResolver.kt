package cn.partialy.pm.ui.drawer

import cn.partialy.pm.model.SidebarBadgeRuleDto
import cn.partialy.pm.model.SidebarMenuItemDto
import java.util.Calendar
import java.util.TimeZone

/**
 * 侧栏红点定时规则的唯一判定入口，口径与服务端 UTC+8 自然周期一致。
 * 只接收规则、item 与时间，不感知入口的 url、actionKey 或任何业务状态。
 */
object SidebarBadgeRuleResolver {
    const val MODE_OFF = "off"
    const val MODE_ALWAYS = "always"
    const val MODE_SCHEDULED = "scheduled"

    private const val BEIJING_OFFSET_MS = 8 * 3600_000L
    private const val MINUTE_MS = 60_000L
    private const val MAX_RULE_MINUTE = 44_640

    private val PERIODS = setOf("hourly", "daily", "weekly", "monthly")

    /** 规则模式：always 恒显，scheduled 按周期显示且点击后本周期隐藏。 */
    fun isRuleMode(rule: SidebarBadgeRuleDto?): Boolean =
        rule?.mode == MODE_ALWAYS || rule?.mode == MODE_SCHEDULED

    /**
     * 周期消除键：${id}:${badgeVersion}:${period}:${周期起点时间戳}。
     * 跨周期后键自然失效，红点自动重现；always / off 返回 null。
     */
    fun dismissKey(item: SidebarMenuItemDto, nowMs: Long): String? {
        val r = item.badgeRule
        if (r.mode != MODE_SCHEDULED || r.period !in PERIODS) return null
        val (periodStartMs, _) = periodStart(r.period, nowMs) ?: return null
        return "${item.id}:${item.badgeVersion}:${r.period}:$periodStartMs"
    }

    fun isVisible(rule: SidebarBadgeRuleDto?, nowMs: Long): Boolean {
        val r = rule ?: return false
        if (r.mode == MODE_ALWAYS) return true
        if (r.mode != MODE_SCHEDULED || r.period !in PERIODS) return false

        val (periodStartMs, totalMinutes) = periodStart(r.period, nowMs) ?: return false
        val offsetMinute = ((nowMs - periodStartMs) / MINUTE_MS).toInt()
        val start = r.startMinute.coerceIn(0, totalMinutes).coerceAtMost(MAX_RULE_MINUTE)
        val end = if (r.endMinute > 0) {
            r.endMinute.coerceIn(0, totalMinutes).coerceAtMost(MAX_RULE_MINUTE)
        } else {
            totalMinutes
        }
        return end > start && offsetMinute >= start && offsetMinute < end
    }

    /** UTC+8 当前周期起点（epoch ms）与该周期总分钟数，供窗口判定与消除键共用。 */
    private fun periodStart(period: String, nowMs: Long): Pair<Long, Int>? {
        if (period !in PERIODS) return null
        // 用 UTC 日历装载「北京时间」的日历字段，避免设备本地时区与夏令时影响。
        val shifted = utcCalendar(nowMs + BEIJING_OFFSET_MS)
        val year = shifted.get(Calendar.YEAR)
        val month = shifted.get(Calendar.MONTH)
        val day = shifted.get(Calendar.DAY_OF_MONTH)
        val hour = shifted.get(Calendar.HOUR_OF_DAY)
        val dayOfWeek = shifted.get(Calendar.DAY_OF_WEEK) // 1 = 周日，2 = 周一
        val mondayDiff = if (dayOfWeek == Calendar.SUNDAY) 6 else dayOfWeek - Calendar.MONDAY

        val startCal = utcCalendar(0L).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            when (period) {
                "hourly" -> {
                    set(Calendar.DAY_OF_MONTH, day)
                    set(Calendar.HOUR_OF_DAY, hour)
                }
                "daily" -> set(Calendar.DAY_OF_MONTH, day)
                "weekly" -> set(Calendar.DAY_OF_MONTH, day - mondayDiff)
                else -> set(Calendar.DAY_OF_MONTH, 1) // monthly
            }
        }
        val periodStartMs = startCal.timeInMillis - BEIJING_OFFSET_MS
        val totalMinutes = when (period) {
            "hourly" -> 60
            "daily" -> 1_440
            "weekly" -> 10_080
            else -> startCal.getActualMaximum(Calendar.DAY_OF_MONTH) * 1_440
        }
        return periodStartMs to totalMinutes
    }

    private fun utcCalendar(timeMs: Long): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = timeMs }
}
