package cn.partialy.pm.statusbarlyric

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
}
