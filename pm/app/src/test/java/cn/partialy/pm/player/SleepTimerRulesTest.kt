package cn.partialy.pm.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SleepTimerRulesTest {
    @Test
    fun remainingSecondsRoundsUpPartialSecond() {
        assertEquals(2L, SleepTimerRules.remainingSeconds(2_001L, 1_000L))
        assertEquals(0L, SleepTimerRules.remainingSeconds(1_000L, 1_000L))
    }

    @Test
    fun customTimeStaysWithinSupportedRange() {
        assertEquals(1, SleepTimerRules.toMinutes(0, 0))
        assertEquals(1439, SleepTimerRules.toMinutes(23, 59))
        assertEquals(90, SleepTimerRules.toMinutes(1, 30))
    }

    @Test
    fun remainingTimeUsesCompactClockFormat() {
        assertEquals("09:05", SleepTimerRules.formatRemaining(545L))
        assertEquals("01:02:03", SleepTimerRules.formatRemaining(3_723L))
    }

    @Test
    fun presetSlotsSupportUpToEightSortedUniqueAndAllowEmpty() {
        assertEquals(listOf(5, 15, 30, 60), SleepTimerRules.normalizePresets(emptyList()))
        assertEquals(emptyList<Int>(), SleepTimerRules.normalizePresets(emptyList(), fallbackToDefaultsIfEmpty = false))
        assertEquals(
            listOf(15, 60, 90, 1439),
            SleepTimerRules.normalizePresets(listOf(90, 0, 1439, 15, 60, 15, 1440)),
        )
        assertEquals(
            listOf(5, 15, 20, 30, 60),
            SleepTimerRules.addPreset(listOf(5, 15, 30, 60), 20),
        )
        // 已存在时保持不变
        assertEquals(
            listOf(5, 15, 30, 60),
            SleepTimerRules.addPreset(listOf(5, 15, 30, 60), 30),
        )
        // 超过 8 个上限时不再新增
        val full = listOf(5, 10, 15, 20, 30, 45, 60, 90)
        assertEquals(full, SleepTimerRules.addPreset(full, 120))
        // 支持全部删完
        assertEquals(emptyList<Int>(), SleepTimerRules.removePreset(listOf(15), 15))
    }
}
