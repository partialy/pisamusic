package cn.partialy.pm.ui.dialog

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class PmDateWheelStateTest {

    private val limits = PmDateWheelLimits(
        minDate = LocalDate.of(1900, 1, 1),
        maxDate = LocalDate.of(2026, 6, 15),
    )

    @Test
    fun `initial date defaults to 2000-01-01 when null`() {
        val state = PmDateWheelState.initial(initialDate = null, limits = limits)
        assertEquals(LocalDate.of(2000, 1, 1), state.toLocalDate())
    }

    @Test
    fun `leap year allows feb 29 and switching to non-leap year clamps to feb 28`() {
        val leap = PmDateWheelState.initial(LocalDate.of(2000, 2, 29), limits = limits)
        assertEquals(1..29, leap.dayRange())
        assertEquals(LocalDate.of(2000, 2, 29), leap.toLocalDate())

        val nonLeap = leap.withYear(2001)
        assertEquals(1..28, nonLeap.dayRange())
        assertEquals(LocalDate.of(2001, 2, 28), nonLeap.toLocalDate())
    }

    @Test
    fun `switching month from 31-day to 30-day clamps day to 30`() {
        val jan31 = PmDateWheelState.initial(LocalDate.of(2025, 1, 31), limits = limits)
        val apr30 = jan31.withMonth(4)
        assertEquals(LocalDate.of(2025, 4, 30), apr30.toLocalDate())
    }

    @Test
    fun `max year truncates months and max month truncates days`() {
        val state = PmDateWheelState.initial(LocalDate.of(2025, 12, 31), limits = limits)
        val clamped = state.withYear(2026)
        assertEquals(1..6, clamped.monthRange())
        assertEquals(1..15, clamped.dayRange())
        assertEquals(LocalDate.of(2026, 6, 15), clamped.toLocalDate())
    }
}
