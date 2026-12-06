package cn.partialy.pm.ui.dialog

import java.time.LocalDate
import java.time.YearMonth

data class PmDateWheelLimits(
    val minDate: LocalDate = LocalDate.of(1900, 1, 1),
    val maxDate: LocalDate = LocalDate.now(),
) {
    init {
        require(!minDate.isAfter(maxDate)) { "minDate ($minDate) cannot be after maxDate ($maxDate)" }
    }
}

/**
 * 纯函数式的三列日期滚轮状态模型（支持闰年与上下界动态截断，越界自动夹紧至最大值）。
 */
data class PmDateWheelState(
    val year: Int,
    val month: Int,
    val day: Int,
    val limits: PmDateWheelLimits,
) {
    fun yearRange(): IntRange = limits.minDate.year..limits.maxDate.year

    fun monthRange(targetYear: Int = year): IntRange {
        val clampedYear = targetYear.coerceIn(yearRange())
        val minMonth = if (clampedYear == limits.minDate.year) limits.minDate.monthValue else 1
        val maxMonth = if (clampedYear == limits.maxDate.year) limits.maxDate.monthValue else 12
        return minMonth..maxMonth
    }

    fun dayRange(targetYear: Int = year, targetMonth: Int = month): IntRange {
        val clampedYear = targetYear.coerceIn(yearRange())
        val clampedMonth = targetMonth.coerceIn(monthRange(clampedYear))
        val monthLength = YearMonth.of(clampedYear, clampedMonth).lengthOfMonth()
        val minDay =
            if (clampedYear == limits.minDate.year && clampedMonth == limits.minDate.monthValue) {
                limits.minDate.dayOfMonth
            } else {
                1
            }
        val maxDay =
            if (clampedYear == limits.maxDate.year && clampedMonth == limits.maxDate.monthValue) {
                minOf(monthLength, limits.maxDate.dayOfMonth)
            } else {
                monthLength
            }
        return minDay..maxDay
    }

    fun withYear(newYear: Int): PmDateWheelState {
        val clampedYear = newYear.coerceIn(yearRange())
        val clampedMonth = month.coerceIn(monthRange(clampedYear))
        val clampedDay = day.coerceIn(dayRange(clampedYear, clampedMonth))
        return copy(year = clampedYear, month = clampedMonth, day = clampedDay)
    }

    fun withMonth(newMonth: Int): PmDateWheelState {
        val clampedMonth = newMonth.coerceIn(monthRange(year))
        val clampedDay = day.coerceIn(dayRange(year, clampedMonth))
        return copy(month = clampedMonth, day = clampedDay)
    }

    fun withDay(newDay: Int): PmDateWheelState {
        val clampedDay = newDay.coerceIn(dayRange(year, month))
        return copy(day = clampedDay)
    }

    fun toLocalDate(): LocalDate = LocalDate.of(year, month, day)

    companion object {
        val DEFAULT_BIRTHDAY: LocalDate = LocalDate.of(2000, 1, 1)

        fun initial(
            initialDate: LocalDate?,
            defaultDate: LocalDate = DEFAULT_BIRTHDAY,
            limits: PmDateWheelLimits = PmDateWheelLimits(),
        ): PmDateWheelState {
            val seed = initialDate ?: defaultDate
            val clamped = when {
                seed.isBefore(limits.minDate) -> limits.minDate
                seed.isAfter(limits.maxDate) -> limits.maxDate
                else -> seed
            }
            return PmDateWheelState(
                year = clamped.year,
                month = clamped.monthValue,
                day = clamped.dayOfMonth,
                limits = limits,
            )
        }
    }
}
