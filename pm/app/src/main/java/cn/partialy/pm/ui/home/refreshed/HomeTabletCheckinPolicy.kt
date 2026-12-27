package cn.partialy.pm.ui.home.refreshed

import cn.partialy.pm.network.checkin.CheckinStatusDto
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

internal enum class DayCheckinVisualState {
    PAST_SIGNED,
    TODAY_SIGNED,
    TODAY_PENDING,
    PAST_MISSED,
    FUTURE,
    LOGGED_OUT,
}

internal data class TabletCheckinDaySlot(
    val label: String,
    val dayKey: String,
    val isToday: Boolean,
    val state: DayCheckinVisualState,
)

/**
 * 大屏首页签到卡片最近 5 天（当月日数字，今天居中）展示策略与紧凑听歌时长格式化。
 * 统一以 Asia/Shanghai 北京时间为日界线。
 */
internal object HomeTabletCheckinPolicy {

    private val DAY_OFFSETS = intArrayOf(-2, -1, 0, 1, 2)

    fun formatCompactListeningDuration(totalMinutes: Long): String {
        val safe = totalMinutes.coerceAtLeast(0L)
        return if (safe > 999L) "${safe / 60L}h" else "${safe}m"
    }

    fun buildFiveDaySlots(
        status: CheckinStatusDto?,
        loggedIn: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<TabletCheckinDaySlot> {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = tz
            isLenient = false
        }
        val baseCalendar = Calendar.getInstance(tz).apply {
            val serverDay = status?.serverDay?.trim().orEmpty()
            val parsed = if (serverDay.length >= 10) {
                runCatching { fmt.parse(serverDay.take(10)) }.getOrNull()
            } else {
                null
            }
            if (parsed != null) {
                time = parsed
            } else {
                timeInMillis = nowMillis
            }
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val todayKey = fmt.format(baseCalendar.time)
        val signedKeys = HashSet<String>()
        if (loggedIn && status != null) {
            status.monthLogs.forEach { log ->
                val key = log.checkinDay.trim().take(10)
                if (key.length == 10) signedKeys.add(key)
            }
            status.recentLogs.forEach { log ->
                val key = log.checkinDay.trim().take(10)
                if (key.length == 10) signedKeys.add(key)
            }
            if (status.checkedInToday) {
                signedKeys.add(todayKey)
            }
        }

        return DAY_OFFSETS.map { offset ->
            val cal = (baseCalendar.clone() as Calendar).apply {
                add(Calendar.DAY_OF_MONTH, offset)
            }
            val dayKey = fmt.format(cal.time)
            val state = when {
                !loggedIn -> DayCheckinVisualState.LOGGED_OUT
                offset > 0 -> DayCheckinVisualState.FUTURE
                offset == 0 && dayKey in signedKeys -> DayCheckinVisualState.TODAY_SIGNED
                offset == 0 -> DayCheckinVisualState.TODAY_PENDING
                dayKey in signedKeys -> DayCheckinVisualState.PAST_SIGNED
                else -> DayCheckinVisualState.PAST_MISSED
            }
            TabletCheckinDaySlot(
                label = cal.get(Calendar.DAY_OF_MONTH).toString(),
                dayKey = dayKey,
                isToday = offset == 0,
                state = state,
            )
        }
    }
}
