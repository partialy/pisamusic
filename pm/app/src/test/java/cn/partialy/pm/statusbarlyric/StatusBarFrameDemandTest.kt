package cn.partialy.pm.statusbarlyric

import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfig
import cn.partialy.pm.player.PlaybackClock
import org.junit.Assert.*
import org.junit.Test

class StatusBarFrameDemandTest {
    @Test fun completedShortTypewriterDoesNotKeepDrawing() {
        val cfg = LyricEffectConfig(style = "typewriter")
        assertEquals(1060L, StatusBarFrameDemand.endMs(cfg, 0, 8000, false, 10, 0, 8000, false, true))
        assertEquals(8000L, StatusBarFrameDemand.endMs(cfg, 0, 8000, false, 10, 0, 8000, true, true))
    }
    @Test fun wordEffectsSettleBeforeSleeping() {
        assertEquals(4700L, StatusBarFrameDemand.endMs(LyricEffectConfig(), 0, 4500, true, 4, 4000, 4500, false, true))
        assertEquals(4500L, StatusBarFrameDemand.endMs(LyricEffectConfig(), 0, 4500, true, 4, 4000, 4500, false, false))
    }
    @Test fun nextLineAfterQuietIntervalStillTransitions() {
        assertTrue(StatusBarLineTransition.isNaturalAdvance(2, 3, 1050, 8020, 6970, 1f, 8000, true))
        assertFalse(StatusBarLineTransition.isNaturalAdvance(2, 3, 1050, 9000, 7950, 1f, 8000, true))
    }
    @Test fun seekGenerationChangesWithoutChangingMedia() {
        val clock = PlaybackClock()
        clock.update(100, 1000, 20000, true, 1f, true, newMedia = true)
        val first = clock.snapshot.value
        clock.update(260, 1160, 20000, true, 1f, true)
        assertEquals(first.discontinuityGeneration, clock.snapshot.value.discontinuityGeneration)
        clock.update(350, 1200, 20000, true, 1f, true, resetPosition = true)
        assertEquals(first.mediaGeneration, clock.snapshot.value.mediaGeneration)
        assertEquals(first.discontinuityGeneration + 1L, clock.snapshot.value.discontinuityGeneration)
    }
}
