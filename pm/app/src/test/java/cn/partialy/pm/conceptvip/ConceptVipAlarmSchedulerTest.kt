package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.schedule.ConceptVipAlarmScheduler
import cn.partialy.pm.conceptvip.schedule.ConceptVipAutoSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

class ConceptVipAlarmSchedulerTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun epoch(day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun windowAllowTodayBeforeStartPicksToday() {
        val picked = ConceptVipAlarmScheduler.computeNextPick(
            mode = ConceptVipAutoSettings.MODE_WINDOW,
            startMinute = 9 * 60,
            endMinute = 10 * 60,
            allowToday = true,
            nowMillis = epoch(12, 8, 30),
            zone = zone,
            random = Random(42),
        )
        assertTrue(picked in epoch(12, 9, 0) until epoch(12, 10, 0))
    }

    @Test
    fun windowAllowTodayInsideWindowPicksRemainingToday() {
        val picked = ConceptVipAlarmScheduler.computeNextPick(
            mode = ConceptVipAutoSettings.MODE_WINDOW,
            startMinute = 9 * 60,
            endMinute = 10 * 60,
            allowToday = true,
            nowMillis = epoch(12, 9, 50),
            zone = zone,
            random = Random(7),
        )
        assertTrue(picked in epoch(12, 9, 51) until epoch(12, 10, 0))
    }

    @Test
    fun windowAllowTodayAtEndMinuteMovesToTomorrow() {
        val picked = ConceptVipAlarmScheduler.computeNextPick(
            mode = ConceptVipAutoSettings.MODE_WINDOW,
            startMinute = 9 * 60,
            endMinute = 10 * 60,
            allowToday = true,
            nowMillis = epoch(12, 9, 59),
            zone = zone,
            random = Random(3),
        )
        assertTrue(picked in epoch(13, 9, 0) until epoch(13, 10, 0))
    }

    @Test
    fun windowDisallowTodayInsideWindowMovesToTomorrow() {
        val picked = ConceptVipAlarmScheduler.computeNextPick(
            mode = ConceptVipAutoSettings.MODE_WINDOW,
            startMinute = 9 * 60,
            endMinute = 10 * 60,
            allowToday = false,
            nowMillis = epoch(12, 9, 10),
            zone = zone,
            random = Random(11),
        )
        assertTrue(picked in epoch(13, 9, 0) until epoch(13, 10, 0))
    }

    @Test
    fun windowDisallowTodayAfterMidnightBeforeStartPicksToday() {
        val picked = ConceptVipAlarmScheduler.computeNextPick(
            mode = ConceptVipAutoSettings.MODE_WINDOW,
            startMinute = 9 * 60,
            endMinute = 10 * 60,
            allowToday = false,
            nowMillis = epoch(12, 0, 5),
            zone = zone,
            random = Random(19),
        )
        assertTrue(picked in epoch(12, 9, 0) until epoch(12, 10, 0))
    }

    @Test
    fun fixedModePicksExactMinute() {
        val today = ConceptVipAlarmScheduler.computeNextPick(
            mode = ConceptVipAutoSettings.MODE_FIXED,
            startMinute = 8 * 60 + 30,
            endMinute = 9 * 60,
            allowToday = true,
            nowMillis = epoch(12, 8, 0),
            zone = zone,
        )
        assertEquals(epoch(12, 8, 30), today)

        val tomorrow = ConceptVipAlarmScheduler.computeNextPick(
            mode = ConceptVipAutoSettings.MODE_FIXED,
            startMinute = 8 * 60 + 30,
            endMinute = 9 * 60,
            allowToday = true,
            nowMillis = epoch(12, 8, 30),
            zone = zone,
        )
        assertEquals(epoch(13, 8, 30), tomorrow)
    }

    @Test
    fun autoSettingsValidationGuardsBoundaries() {
        ConceptVipAutoSettings().validate()
        ConceptVipAutoSettings(autoEnabled = true, accounts = listOf("12345")).validate()
        assertTrue(runCatching { ConceptVipAutoSettings(autoEnabled = true, accounts = emptyList()).validate() }.isFailure)
        assertTrue(runCatching { ConceptVipAutoSettings(openToCheckin = true, accounts = emptyList()).validate() }.isFailure)
        assertTrue(runCatching { ConceptVipAutoSettings(mode = ConceptVipAutoSettings.MODE_WINDOW, startMinute = 600, endMinute = 600).validate() }.isFailure)
        assertTrue(runCatching { ConceptVipAutoSettings(accounts = listOf("123", "123")).validate() }.isFailure)
        assertTrue(runCatching { ConceptVipAutoSettings(accounts = (1..21).map { it.toString() }).validate() }.isFailure)
        assertTrue(runCatching { ConceptVipAutoSettings(accounts = listOf("0abc")).validate() }.isFailure)
    }
}
