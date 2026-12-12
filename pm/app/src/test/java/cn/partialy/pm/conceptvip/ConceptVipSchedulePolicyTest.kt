package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy as Policy
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

class ConceptVipSchedulePolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun ms(value: String) = Instant.parse(value).toEpochMilli()
    @Test fun disabled() = assertNull(Policy.next(Policy.Settings(), 0, zone))
    @Test fun fixedTimeAndTomorrow() {
        val settings = Policy.Settings(dailyEnabled = true)
        val at = ms("2026-12-12T00:00:00Z")
        assertEquals(at, Policy.next(settings, at - 60_000, zone)?.atMillis)
        assertEquals(at + 86_400_000, Policy.next(settings, at, zone)?.atMillis)
    }
    @Test fun preserveWindowPlan() {
        val settings = Policy.Settings(dailyEnabled = true, mode = Policy.Mode.WINDOW)
        val now = ms("2026-12-11T23:00:00Z")
        val first = requireNotNull(Policy.next(settings, now, zone, random = Random(1)))
        assertSame(first, Policy.next(settings, now, zone, first, Random(2)))
        assertTrue(first.atMillis in ms("2026-12-12T00:00:00Z")..ms("2026-12-12T01:00:00Z"))
    }
    @Test fun businessDate() = assertEquals(LocalDate.of(2026, 12, 13), Policy.businessDay(ms("2026-12-12T16:00:00Z")))
}
