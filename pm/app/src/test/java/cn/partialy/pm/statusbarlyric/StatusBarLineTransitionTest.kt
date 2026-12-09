package cn.partialy.pm.statusbarlyric

import org.junit.Assert.*
import org.junit.Test

class StatusBarLineTransitionTest {
    @Test fun curveMatchesYixi() {
        val begin = StatusBarLineTransition.frame(0)
        val middle = StatusBarLineTransition.frame(120)
        val end = StatusBarLineTransition.frame(240)
        assertEquals(1f, begin.old.alpha, 0f)
        assertEquals(8f, begin.new.offsetYDp, 0f)
        assertEquals(0.94f, begin.new.scale, 0f)
        assertEquals(-7f, middle.old.offsetYDp, 0.001f)
        assertEquals(0.875f, middle.new.alpha, 0.001f)
        assertEquals(-8f, end.old.offsetYDp, 0f)
        assertEquals(0f, end.old.alpha, 0f)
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
