package cn.partialy.pm.ui.home.refreshed

import androidx.annotation.ColorInt
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import cn.partialy.pm.R
import java.util.Calendar
import java.util.Locale

internal data class HomeDailyModePalette(
    @ColorInt val weekColor: Int,
    @ColorInt val foregroundColor: Int,
    @ColorInt val mutedColor: Int,
    @ColorInt val buttonStartColor: Int,
    @ColorInt val buttonEndColor: Int,
    @ColorInt val buttonTextColor: Int,
)

internal data class HomeDailyThemeSpec(
    val dayOfWeek: Int,
    @RawRes val lottieRes: Int,
    @StringRes val weekLabelRes: Int,
    @StringRes val lightSubtitleRes: Int,
    @StringRes val darkSubtitleRes: Int,
    @StringRes val playButtonRes: Int,
    val light: HomeDailyModePalette,
    val dark: HomeDailyModePalette,
) {
    fun palette(isNight: Boolean): HomeDailyModePalette = if (isNight) dark else light

    @StringRes
    fun subtitleRes(isNight: Boolean): Int = if (isNight) darkSubtitleRes else lightSubtitleRes
}

/**
 * 焕新首页「每日推荐」7 日星期双模式主题与文案策略。
 */
internal object HomeDailyRecommendTheme {

    private val specs: Map<Int, HomeDailyThemeSpec> = listOf(
        HomeDailyThemeSpec(
            dayOfWeek = Calendar.MONDAY,
            lottieRes = R.raw.pisa_daily_azure,
            weekLabelRes = R.string.home_week_mon,
            lightSubtitleRes = R.string.home_daily_sub_mon_light,
            darkSubtitleRes = R.string.home_daily_sub_mon_dark,
            playButtonRes = R.string.home_daily_btn_mon,
            light = HomeDailyModePalette(
                weekColor = 0xFF2196F3.toInt(),
                foregroundColor = 0xFF16436C.toInt(),
                mutedColor = 0xFF486C88.toInt(),
                buttonStartColor = 0xFF29B6F6.toInt(),
                buttonEndColor = 0xFF1565C0.toInt(),
                buttonTextColor = 0xFFFFFFFF.toInt(),
            ),
            dark = HomeDailyModePalette(
                weekColor = 0xFF64C8FF.toInt(),
                foregroundColor = 0xFFEAF6FF.toInt(),
                mutedColor = 0xFFA9C9E3.toInt(),
                buttonStartColor = 0xFF64C8FF.toInt(),
                buttonEndColor = 0xFF2196F3.toInt(),
                buttonTextColor = 0xFF072136.toInt(),
            ),
        ),
        HomeDailyThemeSpec(
            dayOfWeek = Calendar.TUESDAY,
            lottieRes = R.raw.pisa_daily_mint,
            weekLabelRes = R.string.home_week_tue,
            lightSubtitleRes = R.string.home_daily_sub_tue_light,
            darkSubtitleRes = R.string.home_daily_sub_tue_dark,
            playButtonRes = R.string.home_daily_btn_tue,
            light = HomeDailyModePalette(
                weekColor = 0xFF24AA8C.toInt(),
                foregroundColor = 0xFF184C40.toInt(),
                mutedColor = 0xFF4C796B.toInt(),
                buttonStartColor = 0xFF2EC4A2.toInt(),
                buttonEndColor = 0xFF0F7661.toInt(),
                buttonTextColor = 0xFFFFFFFF.toInt(),
            ),
            dark = HomeDailyModePalette(
                weekColor = 0xFF72E3C0.toInt(),
                foregroundColor = 0xFFE6FFF3.toInt(),
                mutedColor = 0xFFA5D2C1.toInt(),
                buttonStartColor = 0xFF72E3C0.toInt(),
                buttonEndColor = 0xFF24AA8C.toInt(),
                buttonTextColor = 0xFF0B2E23.toInt(),
            ),
        ),
        HomeDailyThemeSpec(
            dayOfWeek = Calendar.WEDNESDAY,
            lottieRes = R.raw.pisa_daily_violet,
            weekLabelRes = R.string.home_week_wed,
            lightSubtitleRes = R.string.home_daily_sub_wed_light,
            darkSubtitleRes = R.string.home_daily_sub_wed_dark,
            playButtonRes = R.string.home_daily_btn_wed,
            light = HomeDailyModePalette(
                weekColor = 0xFF9274DF.toInt(),
                foregroundColor = 0xFF4A356F.toInt(),
                mutedColor = 0xFF75658D.toInt(),
                buttonStartColor = 0xFFA88BF0.toInt(),
                buttonEndColor = 0xFF6C47BC.toInt(),
                buttonTextColor = 0xFFFFFFFF.toInt(),
            ),
            dark = HomeDailyModePalette(
                weekColor = 0xFFCDB6FF.toInt(),
                foregroundColor = 0xFFF5EDFF.toInt(),
                mutedColor = 0xFFC9B8E5.toInt(),
                buttonStartColor = 0xFFCDB6FF.toInt(),
                buttonEndColor = 0xFF8F6CE0.toInt(),
                buttonTextColor = 0xFF261842.toInt(),
            ),
        ),
        HomeDailyThemeSpec(
            dayOfWeek = Calendar.THURSDAY,
            lottieRes = R.raw.pisa_daily_peach,
            weekLabelRes = R.string.home_week_thu,
            lightSubtitleRes = R.string.home_daily_sub_thu_light,
            darkSubtitleRes = R.string.home_daily_sub_thu_dark,
            playButtonRes = R.string.home_daily_btn_thu,
            light = HomeDailyModePalette(
                weekColor = 0xFFEF925E.toInt(),
                foregroundColor = 0xFF743B24.toInt(),
                mutedColor = 0xFF97694D.toInt(),
                buttonStartColor = 0xFFF8A36E.toInt(),
                buttonEndColor = 0xFFB9572A.toInt(),
                buttonTextColor = 0xFFFFFFFF.toInt(),
            ),
            dark = HomeDailyModePalette(
                weekColor = 0xFFFFC194.toInt(),
                foregroundColor = 0xFFFFF0E3.toInt(),
                mutedColor = 0xFFE7BCA0.toInt(),
                buttonStartColor = 0xFFFFC194.toInt(),
                buttonEndColor = 0xFFE87E45.toInt(),
                buttonTextColor = 0xFF3B1E0D.toInt(),
            ),
        ),
        HomeDailyThemeSpec(
            dayOfWeek = Calendar.FRIDAY,
            lottieRes = R.raw.pisa_daily_rose,
            weekLabelRes = R.string.home_week_fri,
            lightSubtitleRes = R.string.home_daily_sub_fri_light,
            darkSubtitleRes = R.string.home_daily_sub_fri_dark,
            playButtonRes = R.string.home_daily_btn_fri,
            light = HomeDailyModePalette(
                weekColor = 0xFFE76B9D.toInt(),
                foregroundColor = 0xFF743450.toInt(),
                mutedColor = 0xFF98647A.toInt(),
                buttonStartColor = 0xFFF47FAF.toInt(),
                buttonEndColor = 0xFFB74677.toInt(),
                buttonTextColor = 0xFFFFFFFF.toInt(),
            ),
            dark = HomeDailyModePalette(
                weekColor = 0xFFFFAED0.toInt(),
                foregroundColor = 0xFFFFEBF5.toInt(),
                mutedColor = 0xFFE2B3CB.toInt(),
                buttonStartColor = 0xFFFFAED0.toInt(),
                buttonEndColor = 0xFFE05E95.toInt(),
                buttonTextColor = 0xFF3E1A2F.toInt(),
            ),
        ),
        HomeDailyThemeSpec(
            dayOfWeek = Calendar.SATURDAY,
            lottieRes = R.raw.pisa_daily_indigo,
            weekLabelRes = R.string.home_week_sat,
            lightSubtitleRes = R.string.home_daily_sub_sat_light,
            darkSubtitleRes = R.string.home_daily_sub_sat_dark,
            playButtonRes = R.string.home_daily_btn_sat,
            light = HomeDailyModePalette(
                weekColor = 0xFF6879E7.toInt(),
                foregroundColor = 0xFF343E80.toInt(),
                mutedColor = 0xFF636F9C.toInt(),
                buttonStartColor = 0xFF7E8FF5.toInt(),
                buttonEndColor = 0xFF4B56BA.toInt(),
                buttonTextColor = 0xFFFFFFFF.toInt(),
            ),
            dark = HomeDailyModePalette(
                weekColor = 0xFFA8BAFF.toInt(),
                foregroundColor = 0xFFEDF0FF.toInt(),
                mutedColor = 0xFFBCC6F1.toInt(),
                buttonStartColor = 0xFFA8BAFF.toInt(),
                buttonEndColor = 0xFF6576E6.toInt(),
                buttonTextColor = 0xFF1A244D.toInt(),
            ),
        ),
        HomeDailyThemeSpec(
            dayOfWeek = Calendar.SUNDAY,
            lottieRes = R.raw.pisa_daily_amber,
            weekLabelRes = R.string.home_week_sun,
            lightSubtitleRes = R.string.home_daily_sub_sun_light,
            darkSubtitleRes = R.string.home_daily_sub_sun_dark,
            playButtonRes = R.string.home_daily_btn_sun,
            light = HomeDailyModePalette(
                weekColor = 0xFFE0A635.toInt(),
                foregroundColor = 0xFF664B16.toInt(),
                mutedColor = 0xFF8A7548.toInt(),
                buttonStartColor = 0xFFEBB746.toInt(),
                buttonEndColor = 0xFF9A6A12.toInt(),
                buttonTextColor = 0xFFFFFFFF.toInt(),
            ),
            dark = HomeDailyModePalette(
                weekColor = 0xFFF8D27A.toInt(),
                foregroundColor = 0xFFFFF4D7.toInt(),
                mutedColor = 0xFFD8C196.toInt(),
                buttonStartColor = 0xFFF8D27A.toInt(),
                buttonEndColor = 0xFFD99A26.toInt(),
                buttonTextColor = 0xFF362508.toInt(),
            ),
        ),
    ).associateBy { it.dayOfWeek }

    fun forCalendar(calendar: Calendar = Calendar.getInstance()): HomeDailyThemeSpec {
        return specs[calendar.get(Calendar.DAY_OF_WEEK)] ?: specs.getValue(Calendar.MONDAY)
    }

    fun formatDayOfMonth(calendar: Calendar = Calendar.getInstance()): String =
        String.format(Locale.US, "%02d", calendar.get(Calendar.DAY_OF_MONTH))

    fun dateKey(calendar: Calendar = Calendar.getInstance()): String = String.format(
        Locale.US,
        "%04d-%02d-%02d",
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH) + 1,
        calendar.get(Calendar.DAY_OF_MONTH),
    )
}
