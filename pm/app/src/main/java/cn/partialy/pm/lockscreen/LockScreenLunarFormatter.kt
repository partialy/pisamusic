package cn.partialy.pm.lockscreen

import android.icu.util.ChineseCalendar
import java.util.Calendar
import java.util.Date

/**
 * 基于 Android API 29+ 内置 ICU ChineseCalendar 换算传统农历日期（干支年 + 农历月日）。
 */
object LockScreenLunarFormatter {
    private val HEAVENLY_STEMS = arrayOf("甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸")
    private val EARTHLY_BRANCHES = arrayOf("子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥")
    private val LUNAR_MONTHS = arrayOf("正月", "二月", "三月", "四月", "五月", "六月", "七月", "八月", "九月", "十月", "冬月", "腊月")
    private val LUNAR_DAYS = arrayOf(
        "", "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十",
    )
    private val WEEKDAYS = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")

    fun formatSolarDate(calendar: Calendar): String {
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        val weekday = WEEKDAYS.getOrElse(calendar.get(Calendar.DAY_OF_WEEK) - 1) { "" }
        return "${month}月${day}日 $weekday"
    }

    fun formatLunarDate(date: Date = Date()): String = runCatching {
        val cal = ChineseCalendar(date)
        val yearIndex = (cal.get(ChineseCalendar.YEAR) - 1).coerceAtLeast(0)
        val stem = HEAVENLY_STEMS[yearIndex % 10]
        val branch = EARTHLY_BRANCHES[yearIndex % 12]
        val monthIndex = cal.get(ChineseCalendar.MONTH).coerceIn(0, 11)
        val isLeap = cal.get(ChineseCalendar.IS_LEAP_MONTH) == 1
        val dayIndex = cal.get(ChineseCalendar.DAY_OF_MONTH).coerceIn(1, 30)
        val leapPrefix = if (isLeap) "闰" else ""
        "${stem}${branch}年${leapPrefix}${LUNAR_MONTHS[monthIndex]}${LUNAR_DAYS[dayIndex]}"
    }.getOrDefault("")
}
