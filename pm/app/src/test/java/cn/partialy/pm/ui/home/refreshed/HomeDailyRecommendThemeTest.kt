package cn.partialy.pm.ui.home.refreshed

import cn.partialy.pm.R
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeDailyRecommendThemeTest {

    @Test
    fun `forCalendar maps all seven weekdays to expected lottie, subtitles, and button labels`() {
        val expectations = listOf(
            Triple(Calendar.MONDAY, R.raw.pisa_daily_azure, R.string.home_daily_btn_mon),
            Triple(Calendar.TUESDAY, R.raw.pisa_daily_mint, R.string.home_daily_btn_tue),
            Triple(Calendar.WEDNESDAY, R.raw.pisa_daily_violet, R.string.home_daily_btn_wed),
            Triple(Calendar.THURSDAY, R.raw.pisa_daily_peach, R.string.home_daily_btn_thu),
            Triple(Calendar.FRIDAY, R.raw.pisa_daily_rose, R.string.home_daily_btn_fri),
            Triple(Calendar.SATURDAY, R.raw.pisa_daily_indigo, R.string.home_daily_btn_sat),
            Triple(Calendar.SUNDAY, R.raw.pisa_daily_amber, R.string.home_daily_btn_sun),
        )
        expectations.forEach { (day, lottieRes, btnRes) ->
            val cal = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, day) }
            val spec = HomeDailyRecommendTheme.forCalendar(cal)
            assertEquals(lottieRes, spec.lottieRes)
            assertEquals(btnRes, spec.playButtonRes)
        }

        val wed = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, Calendar.WEDNESDAY) }
        val wedSpec = HomeDailyRecommendTheme.forCalendar(wed)
        assertEquals(R.string.home_daily_sub_wed_light, wedSpec.subtitleRes(isNight = false))
        assertEquals(R.string.home_daily_sub_wed_dark, wedSpec.subtitleRes(isNight = true))
        assertEquals(wedSpec.light, wedSpec.palette(isNight = false))
        assertEquals(wedSpec.dark, wedSpec.palette(isNight = true))
    }

    @Test
    fun `formatDayOfMonth pads single digit and dateKey formats yyyy-MM-dd`() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 6, 9, 30, 0)
        }
        assertEquals("06", HomeDailyRecommendTheme.formatDayOfMonth(cal))
        assertEquals("2026-12-06", HomeDailyRecommendTheme.dateKey(cal))
    }
}
