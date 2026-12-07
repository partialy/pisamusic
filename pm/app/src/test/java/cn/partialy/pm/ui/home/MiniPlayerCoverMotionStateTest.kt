package cn.partialy.pm.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerCoverMotionStateTest {

    @Test
    fun `seamless track switch starts new song spinning immediately when already playing`() {
        val state = MiniPlayerCoverMotionState()
        state.reconcile(songKey = "KG_1", isPlaying = true, active = true, reduceMotion = false)
        repeat(40) { state.step(0.02f) }
        assertTrue(state.angleDeg > 0f)
        assertEquals(MiniPlayerCoverMotionState.Phase.RUNNING, state.phase)

        // 无缝切歌到 KG_2，isPlaying 始终为 true
        val changed = state.reconcile(songKey = "KG_2", isPlaying = true, active = true, reduceMotion = false)
        assertTrue(changed)
        assertEquals(0f, state.angleDeg, 0.001f)
        assertEquals(0f, state.angularVelocityDegPerSec, 0.001f)
        assertEquals(MiniPlayerCoverMotionState.Phase.ACCELERATING, state.phase)
        assertTrue(state.needsNextFrame())
    }

    @Test
    fun `metadata refresh on same song does not reset angle`() {
        val state = MiniPlayerCoverMotionState()
        state.reconcile(songKey = "WY_99", isPlaying = true, active = true, reduceMotion = false)
        repeat(60) { state.step(0.02f) }
        val angleBefore = state.angleDeg
        assertTrue(angleBefore > 10f)

        val changed = state.reconcile(songKey = "WY_99", isPlaying = true, active = true, reduceMotion = false)
        assertFalse(changed)
        assertEquals(angleBefore, state.angleDeg, 0.001f)
    }

    @Test
    fun `pause decelerates smoothly and keeps angle, resume accelerates from current angle`() {
        val state = MiniPlayerCoverMotionState()
        state.reconcile(songKey = "LOCAL_5", isPlaying = true, active = true, reduceMotion = false)
        repeat(30) { state.step(0.02f) }
        assertEquals(MiniPlayerCoverMotionState.Phase.RUNNING, state.phase)

        state.reconcile(songKey = "LOCAL_5", isPlaying = false, active = true, reduceMotion = false)
        assertEquals(MiniPlayerCoverMotionState.Phase.DECELERATING, state.phase)
        val angleAtPause = state.angleDeg
        repeat(30) { state.step(0.02f) }
        assertEquals(MiniPlayerCoverMotionState.Phase.STOPPED, state.phase)
        assertEquals(0f, state.angularVelocityDegPerSec, 0.001f)
        assertTrue(state.angleDeg > angleAtPause)

        val stoppedAngle = state.angleDeg
        state.reconcile(songKey = "LOCAL_5", isPlaying = true, active = true, reduceMotion = false)
        assertEquals(MiniPlayerCoverMotionState.Phase.ACCELERATING, state.phase)
        assertEquals(stoppedAngle, state.angleDeg, 0.001f)
    }

    @Test
    fun `hidden or reduceMotion stops frame scheduling while preserving angle`() {
        val state = MiniPlayerCoverMotionState()
        state.reconcile(songKey = "KG_8", isPlaying = true, active = true, reduceMotion = false)
        repeat(30) { state.step(0.02f) }
        val angle = state.angleDeg

        state.reconcile(songKey = "KG_8", isPlaying = true, active = false, reduceMotion = false)
        assertEquals(MiniPlayerCoverMotionState.Phase.STOPPED, state.phase)
        assertFalse(state.needsNextFrame())
        assertEquals(angle, state.angleDeg, 0.001f)

        // 恢复可见立即继续
        state.reconcile(songKey = "KG_8", isPlaying = true, active = true, reduceMotion = false)
        assertTrue(state.needsNextFrame())

        // 清空歌曲归零
        state.reconcile(songKey = null, isPlaying = false, active = true, reduceMotion = false)
        assertEquals(0f, state.angleDeg, 0.001f)
        assertFalse(state.needsNextFrame())
    }
}
