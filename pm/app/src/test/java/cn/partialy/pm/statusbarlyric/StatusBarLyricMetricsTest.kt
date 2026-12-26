package cn.partialy.pm.statusbarlyric

import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.lyricstyle.LyricVisualInsets
import org.junit.Assert.*
import org.junit.Test

class StatusBarLyricMetricsTest {
    @Test fun preservesBaselineEvenAtTopBoundary() {
        for (y in listOf(0, 5, 22, 160)) {
            for (transition in listOf(false, true)) {
                for (extra in listOf(0f, 20f, 40f)) {
                    val m = StatusBarLyricMetrics.calculate(y, 2f, -24f, 8f,
                        LyricVisualInsets(extra, extra), transition, 2000)
                    assertTrue(m.windowY >= 0)
                    assertEquals(y * 2f + 8f + 24f, m.windowY + m.baseline, 0.01f)
                    assertTrue(m.height > 0)
                    assertNull(m.secondaryBaseline)
                }
            }
        }
    }
    @Test fun transitionAndEffectInsetsAreAdditive() {
        val base = StatusBarLyricMetrics.calculate(100, 2f, -24f, 8f, LyricVisualInsets(20f, 30f), false, 2000)
        val moving = StatusBarLyricMetrics.calculate(100, 2f, -24f, 8f, LyricVisualInsets(20f, 30f), true, 2000)
        assertEquals(base.windowY - 16, moving.windowY)
        assertEquals(base.height + 32, moving.height)
    }
    @Test fun secondaryRowOnlyExpandsDownward() {
        val single = StatusBarLyricMetrics.calculate(22, 2f, -24f, 8f, LyricVisualInsets(10f, 6f), true, 2000)
        val dual = StatusBarLyricMetrics.calculate(
            yDp = 22,
            density = 2f,
            ascent = -24f,
            descent = 8f,
            insets = LyricVisualInsets(10f, 6f),
            transition = true,
            screenHeight = 2000,
            secondaryAscent = -18f,
            secondaryDescent = 6f,
            secondaryGapPx = 4f,
        )
        assertEquals(single.windowY, dual.windowY)
        assertEquals(single.baseline, dual.baseline, 0.01f)
        assertEquals(single.textBottom + 4f, dual.secondaryTop!!, 0.01f)
        assertEquals(dual.height, single.height + 28)
    }
    @Test fun parseSecondaryModeDefaultsToOff() {
        assertEquals(SecondaryLyricMode.OFF, StatusBarLyricPrefs.parseSecondaryMode(null))
        assertEquals(SecondaryLyricMode.OFF, StatusBarLyricPrefs.parseSecondaryMode("unknown"))
        assertEquals(SecondaryLyricMode.OFF, StatusBarLyricPrefs.parseSecondaryMode("off"))
        assertEquals(SecondaryLyricMode.TRANSLATION, StatusBarLyricPrefs.parseSecondaryMode("translation"))
        assertEquals(SecondaryLyricMode.ROMANIZATION, StatusBarLyricPrefs.parseSecondaryMode("romanization"))
    }
}
