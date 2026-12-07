package cn.partialy.pm.ui.widget

import androidx.media3.common.Player
import cn.partialy.pm.player.PlaybackClockSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerProgressRingStateTest {

    @Test
    fun `computeFraction handles zero, normal, and overflow bounds`() {
        assertEquals(0f, MiniPlayerProgressRingState.computeFraction(10_000L, 0L), 0.0001f)
        assertEquals(0f, MiniPlayerProgressRingState.computeFraction(-100L, 1000L), 0.0001f)
        assertEquals(0.5f, MiniPlayerProgressRingState.computeFraction(50_000L, 100_000L), 0.0001f)
        assertEquals(1f, MiniPlayerProgressRingState.computeFraction(120_000L, 100_000L), 0.0001f)
    }

    @Test
    fun `buffering requires playWhenReady and respects 160ms debounce`() {
        val state = MiniPlayerProgressRingState()
        val snap = PlaybackClockSnapshot(
            mediaGeneration = 1L,
            sampledAtElapsedMs = 1000L,
            durationMs = 200_000L,
            isPlaying = false,
            rawPositionMs = 50_000L,
        )

        // t=1000 进入缓冲，未满 160ms 不启动
        state.updateFromSnapshot(snap, Player.STATE_BUFFERING, playWhenReady = true, nowMs = 1000L, reduceMotion = false)
        assertFalse(state.bufferingActive)
        assertEquals(0f, state.shimmerAlpha, 0.001f)

        // t=1150 仍未满 160ms
        state.updateFromSnapshot(snap, Player.STATE_BUFFERING, playWhenReady = true, nowMs = 1150L, reduceMotion = false)
        assertFalse(state.bufferingActive)

        // t=1170 满 160ms 激活流光，推进淡入
        state.updateFromSnapshot(snap, Player.STATE_BUFFERING, playWhenReady = true, nowMs = 1170L, reduceMotion = false)
        assertTrue(state.bufferingActive)
        state.advanceFrame(snap, Player.STATE_BUFFERING, playWhenReady = true, nowMs = 1220L, reduceMotion = false)
        assertTrue(state.shimmerAlpha > 0f)

        // 缓冲中暂停（playWhenReady=false）：退出缓冲并平滑淡出
        state.updateFromSnapshot(snap, Player.STATE_BUFFERING, playWhenReady = false, nowMs = 1230L, reduceMotion = false)
        assertFalse(state.bufferingActive)
        val alphaOnPause = state.shimmerAlpha
        state.advanceFrame(snap, Player.STATE_BUFFERING, playWhenReady = false, nowMs = 1280L, reduceMotion = false)
        assertTrue(state.shimmerAlpha < alphaOnPause)
    }

    @Test
    fun `mediaGeneration change clears shimmer and resets angle throttle`() {
        val state = MiniPlayerProgressRingState()
        val snap1 = PlaybackClockSnapshot(mediaGeneration = 1L, sampledAtElapsedMs = 1000L, durationMs = 100_000L, rawPositionMs = 50_000L)
        state.updateFromSnapshot(snap1, Player.STATE_BUFFERING, playWhenReady = true, nowMs = 1000L, reduceMotion = false)
        state.updateFromSnapshot(snap1, Player.STATE_BUFFERING, playWhenReady = true, nowMs = 1200L, reduceMotion = false)
        state.advanceFrame(snap1, Player.STATE_BUFFERING, playWhenReady = true, nowMs = 1250L, reduceMotion = false)
        assertTrue(state.bufferingActive)
        assertTrue(state.shimmerAlpha > 0f)

        val snap2 = PlaybackClockSnapshot(mediaGeneration = 2L, sampledAtElapsedMs = 1300L, durationMs = 100_000L, rawPositionMs = 0L)
        state.updateFromSnapshot(snap2, Player.STATE_READY, playWhenReady = true, nowMs = 1300L, reduceMotion = false)
        assertFalse(state.bufferingActive)
        assertEquals(0f, state.shimmerAlpha, 0.001f)
        assertEquals(0f, state.fraction, 0.001f)
    }

    @Test
    fun `angle delta throttle skips redundant redraw below 0_15 degrees`() {
        val state = MiniPlayerProgressRingState()
        val snap1 = PlaybackClockSnapshot(
            mediaGeneration = 1L,
            sampledAtElapsedMs = 1000L,
            durationMs = 360_000L,
            rawPositionMs = 100_000L,
            anchorPositionMs = 100_000.0,
            extrapolationLimitMs = 100_000.0,
        )
        state.updateFromSnapshot(snap1, Player.STATE_READY, playWhenReady = true, nowMs = 1000L, reduceMotion = false)
        assertTrue(state.shouldRedraw())
        state.markDrawn()

        // 0.05° 变化小于 0.15° 阈值，不重绘
        val snapTiny = PlaybackClockSnapshot(
            mediaGeneration = 1L,
            sampledAtElapsedMs = 1050L,
            durationMs = 360_000L,
            rawPositionMs = 100_050L,
            anchorPositionMs = 100_050.0,
            extrapolationLimitMs = 100_050.0,
        )
        state.updateFromSnapshot(snapTiny, Player.STATE_READY, playWhenReady = true, nowMs = 1050L, reduceMotion = false)
        assertFalse(state.shouldRedraw())

        // 0.30° 变化大于 0.15° 阈值，触发重绘
        val snapBig = PlaybackClockSnapshot(
            mediaGeneration = 1L,
            sampledAtElapsedMs = 1300L,
            durationMs = 360_000L,
            rawPositionMs = 100_300L,
            anchorPositionMs = 100_300.0,
            extrapolationLimitMs = 100_300.0,
        )
        state.updateFromSnapshot(snapBig, Player.STATE_READY, playWhenReady = true, nowMs = 1300L, reduceMotion = false)
        assertTrue(state.shouldRedraw())
    }
}
