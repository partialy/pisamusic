package cn.partialy.pm.ui.im

import android.content.Context
import cn.partialy.pm.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object ImFormatters {
    private val timeHm = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val monthDay = SimpleDateFormat("MM-dd", Locale.getDefault())
    private val fullDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val monthDayHm = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    private val fullDateHm = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    fun formatBadgeCount(count: Int): String = when {
        count <= 0 -> ""
        count > 99 -> "99+"
        else -> count.toString()
    }

    fun formatConversationTime(context: Context, timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val diff = nowMs - timestampMs
        if (diff in 0 until 60_000L) {
            return context.getString(R.string.im_just_now)
        }
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val targetCal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        return synchronized(this) {
            when {
                isSameDay(nowCal, targetCal) -> timeHm.format(Date(timestampMs))
                isYesterday(nowCal, targetCal) -> "${context.getString(R.string.im_yesterday_prefix)} ${timeHm.format(Date(timestampMs))}"
                nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) -> monthDay.format(Date(timestampMs))
                else -> fullDate.format(Date(timestampMs))
            }
        }
    }

    fun formatChatDividerTime(context: Context, timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val targetCal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        return synchronized(this) {
            when {
                isSameDay(nowCal, targetCal) -> timeHm.format(Date(timestampMs))
                isYesterday(nowCal, targetCal) -> "${context.getString(R.string.im_yesterday_prefix)} ${timeHm.format(Date(timestampMs))}"
                nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) -> monthDayHm.format(Date(timestampMs))
                else -> fullDateHm.format(Date(timestampMs))
            }
        }
    }

    private fun isSameDay(a: Calendar, b: Calendar): Boolean =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    private fun isYesterday(now: Calendar, target: Calendar): Boolean {
        val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        return isSameDay(yesterday, target)
    }
}
