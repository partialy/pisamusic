package cn.partialy.pm.statusbarlyric

import org.junit.Assert.*
import org.junit.Test

class StatusBarLineTransitionTest {
    @Test fun curveUsesSmoothDecelerationAndSeparatedAlpha() {
        val begin = StatusBarLineTransition.frame(0)
        val early = StatusBarLineTransition.frame(100)
        val late = StatusBarLineTransition.frame(240)
        val end = StatusBarLineTransition.frame(StatusBarLineTransition.DURATION_MS)
        assertEquals(0f, begin.old.offsetYDp, 0f)
        assertEquals(1f, begin.old.alpha, 0f)
        assertEquals(1f, begin.old.scale, 0f)
        assertEquals(8f, begin.new.offsetYDp, 0f)
        assertEquals(0f, begin.new.alpha, 0f)
        assertEquals(0.95f, begin.new.scale, 0f)

        // 单调推进且旧行先于新行完全收尾
        assertTrue(early.old.alpha in 0f..1f && early.old.alpha < begin.old.alpha)
        assertTrue(early.new.alpha in 0f..1f && early.new.alpha > begin.new.alpha)
        assertTrue(late.old.alpha <= 0f)
        assertTrue(late.new.alpha >= 1f)
        assertTrue(late.old.offsetYDp < early.old.offsetYDp)
        assertTrue(late.new.offsetYDp < early.new.offsetYDp)

        assertEquals(-8f, end.old.offsetYDp, 0f)
        assertEquals(0f, end.old.alpha, 0f)
        assertEquals(0.97f, end.old.scale, 0.001f)
        assertEquals(0f, end.new.offsetYDp, 0f)
        assertEquals(1f, end.new.alpha, 0f)
        assertEquals(1f, end.new.scale, 0f)
    }
    @Test fun cameraCentersAndClamps() {
        assertEquals(20f, StatusBarLineTransition.cameraTarget(60f, 100f, 20f), 0f)
        assertEquals(0f, StatusBarLineTransition.cameraTarget(300f, 100f, 0f), 0f)
        assertEquals(-200f, StatusBarLineTransition.cameraTarget(300f, 100f, 300f), 0f)
        assertEquals(-100f, StatusBarLineTransition.cameraTarget(300f, 100f, 150f), 0f)
        var current = 0f
        repeat(30) {
            val next = StatusBarLineTransition.smoothCamera(current, -100f, 33L)
            assertTrue(next <= current && next >= -100f)
            current = next
        }
        assertEquals(-100f, current, 0f)
        assertEquals(20f, StatusBarLineTransition.smoothCamera(20f, 60f, 0L), 0f)
    }
    @Test fun onlyNaturalAdjacentTransitions() {
        assertTrue(StatusBarLineTransition.isNaturalAdvance(0, 1, 980, 1020, 40, 1f, 1000, true))
        assertTrue(StatusBarLineTransition.isNaturalAdvance(0, 1, 980, 1060, 40, 2f, 1000, true))
        assertFalse(StatusBarLineTransition.isNaturalAdvance(0, 1, 980, 1020, 40, 1f, 1000, false))
        assertFalse(StatusBarLineTransition.isNaturalAdvance(0, 1, 100, 1000, 30, 1f, 1000, true))
        assertFalse(StatusBarLineTransition.isNaturalAdvance(1, 0, 1000, 0, 30, 1f, 0, true))
        assertTrue(StatusBarLineTransition.isNaturalAdvance(2, 0, 7990, 20, 30, 1f, 0, true, previewWrap = true))
    }
}
