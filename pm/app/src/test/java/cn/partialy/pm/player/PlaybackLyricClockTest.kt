package cn.partialy.pm.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PlaybackLyricClockTest {

    @Test
    fun highRefreshRate120HzAbsorbs10msStepsWithoutStutterOrBacktrack() {
        var nowMs = 1_000L
        val clock = PlaybackLyricClock { nowMs }
        var rawPos = 10_000L

        var prev = clock.sample(rawPos, isPlaying = true)
        assertEquals(10_000L, prev)

        // 模拟 120Hz（8ms/9ms 交替）读取每 10ms 更新一次的播放器位置
        for (frame in 1..60) {
            val dt = if (frame % 2 == 1) 8L else 9L
            nowMs += dt
            val elapsed = nowMs - 1_000L
            rawPos = 10_000L + (elapsed / 10L) * 10L
            val out = clock.sample(rawPos, isPlaying = true)
            assertTrue("Frame $frame should strictly advance: prev=$prev, out=$out", out > prev)
            assertTrue("Drift should remain bounded: out=$out, exact=${10_000L + elapsed}", abs(out - (10_000L + elapsed)) <= 2L)
            prev = out
        }
    }

    @Test
    fun softDeceleratesWhenClockAheadOfPlayerWithinThreshold() {
        var nowMs = 1_000L
        val clock = PlaybackLyricClock { nowMs }
        assertEquals(5_000L, clock.sample(5_000L, isPlaying = true))

        // 播放器停滞（时钟超前 60ms，处于 15ms..150ms 软追赶窗口）
        var prev = 5_000L
        val fixedRaw = 5_000L
        for (i in 1..10) {
            nowMs += 16L
            val out = clock.sample(fixedRaw, isPlaying = true)
            assertTrue("Must remain monotonic non-decreasing: prev=$prev, out=$out", out >= prev)
            prev = out
        }
        // 之后播放器恢复按实际流逝推进并保持落后 60ms，时钟应逐步软追赶收敛
        var targetRaw = 5_100L
        for (i in 1..40) {
            nowMs += 16L
            targetRaw += 16L
            val out = clock.sample(targetRaw, isPlaying = true)
            assertTrue("Must remain monotonic non-decreasing: prev=$prev, out=$out", out >= prev)
            prev = out
        }
        assertTrue("Should converge close to raw within 20ms: out=$prev, raw=$targetRaw", abs(prev - targetRaw) <= 20L)
    }

    @Test
    fun softAcceleratesWhenClockBehindPlayerWithinThreshold() {
        var nowMs = 1_000L
        val clock = PlaybackLyricClock { nowMs }
        assertEquals(5_000L, clock.sample(5_000L, isPlaying = true))

        // 播放器突然领先 60ms（如音频缓冲纠正）
        var raw = 5_060L
        var prev = 5_000L
        for (i in 1..40) {
            nowMs += 16L
            raw += 16L
            val out = clock.sample(raw, isPlaying = true)
            assertTrue("Must remain monotonic non-decreasing: prev=$prev, out=$out", out >= prev)
            prev = out
        }
        assertTrue("Should catch up within 20ms: out=$prev, raw=$raw", abs(prev - raw) <= 20L)
    }

    @Test
    fun hardResyncsOnLargeJumpOver150ms() {
        var nowMs = 1_000L
        val clock = PlaybackLyricClock { nowMs }
        assertEquals(10_000L, clock.sample(10_000L, isPlaying = true))

        nowMs += 16L
        assertEquals(25_000L, clock.sample(25_000L, isPlaying = true))

        nowMs += 16L
        assertEquals(3_000L, clock.sample(3_000L, isPlaying = true))
    }

    @Test
    fun idempotentWithinSameMillisecond() {
        var nowMs = 2_000L
        val clock = PlaybackLyricClock { nowMs }
        assertEquals(1_000L, clock.sample(1_000L, isPlaying = true))

        nowMs += 16L
        val first = clock.sample(1_016L, isPlaying = true)
        val second = clock.sample(1_016L, isPlaying = true)
        val third = clock.sample(1_010L, isPlaying = true)
        assertEquals(1_016L, first)
        assertEquals(first, second)
        assertEquals(first, third)
    }

    @Test
    fun explicitResetJumpsImmediatelyEvenForSmallBackwardSeek() {
        var nowMs = 1_000L
        val clock = PlaybackLyricClock { nowMs }
        assertEquals(10_000L, clock.sample(10_000L, isPlaying = true))

        nowMs += 16L
        assertEquals(10_016L, clock.sample(10_016L, isPlaying = true))

        // 小幅回退 40ms（小于 150ms 阈值），显式 reset 必须立即跳转
        clock.reset(9_976L)
        assertEquals(9_976L, clock.sample(9_976L, isPlaying = true))
    }

    @Test
    fun pausesFollowSeekAndResumesFromNewPosition() {
        var nowMs = 1_000L
        val clock = PlaybackLyricClock { nowMs }
        assertEquals(4_000L, clock.sample(4_000L, isPlaying = true))

        // 暂停后时间流逝不应外推
        nowMs += 100L
        assertEquals(4_000L, clock.sample(4_000L, isPlaying = false))
        nowMs += 200L
        assertEquals(4_000L, clock.sample(4_000L, isPlaying = false))

        // 暂停态 Seek 立即跟随
        assertEquals(8_500L, clock.sample(8_500L, isPlaying = false))

        // 恢复播放从新位置外推
        assertEquals(8_500L, clock.sample(8_500L, isPlaying = true))
        nowMs += 16L
        assertEquals(8_516L, clock.sample(8_516L, isPlaying = true))
    }

    @Test
    fun alignsDirectlyToRawAfterLongSamplingGap() {
        var nowMs = 1_000L
        val clock = PlaybackLyricClock { nowMs }
        assertEquals(1_000L, clock.sample(1_000L, isPlaying = true))

        // 超过 500ms 未采样（如从后台切回前台），直接对齐 raw 不凭空外推
        nowMs += 2_000L
        assertEquals(2_800L, clock.sample(2_800L, isPlaying = true))
    }
}
