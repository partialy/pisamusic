package cn.partialy.pm.ui.player.lyricstyle

import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricIdleFramePolicyTest {

    @Test
    fun findsExactFirstLyricBoundaryAfterZeroSecondMetadataLines() {
        val lines = listOf(
            LyricLine(words = listOf(LyricWord(0L, 0L, "Title")), startTime = 0L, endTime = 0L),
            LyricLine(words = listOf(LyricWord(0L, 0L, "Composed by: Foo")), startTime = 0L, endTime = 0L),
            LyricLine(words = listOf(LyricWord(1000L, 3000L, "First lyric")), startTime = 1000L, endTime = 3000L),
            LyricLine(words = listOf(LyricWord(9000L, 12000L, "Second lyric")), startTime = 9000L, endTime = 12000L),
        )
        assertEquals(
            1000L,
            LyricIdleFramePolicy.findNextWakeBoundaryMs(
                lines = lines,
                interludes = emptyList(),
                outroStartMs = null,
                currentLine = lines[1],
                useWordTiming = false,
                nowMs = 200L,
            ),
        )
        assertEquals(
            9000L,
            LyricIdleFramePolicy.findNextWakeBoundaryMs(
                lines = lines,
                interludes = emptyList(),
                outroStartMs = null,
                currentLine = lines[2],
                useWordTiming = false,
                nowMs = 1000L,
            ),
        )
    }

    @Test
    fun preventsBoundaryWakeTimerStarvationDuringPeriodicBind() {
        // 已有定时器在 1800ms 到期，160ms 校准算得下次是 1802ms：应复用原定时器不重置
        assertTrue(
            LyricIdleFramePolicy.shouldKeepExistingWake(
                nowUptimeMs = 1000L,
                existingDueUptimeMs = 1800L,
                nextDueUptimeMs = 1802L,
                forceReschedule = false,
            ),
        )
        // 新边界明显更早（例如 Seek 后）：必须重排
        assertFalse(
            LyricIdleFramePolicy.shouldKeepExistingWake(
                nowUptimeMs = 1000L,
                existingDueUptimeMs = 1800L,
                nextDueUptimeMs = 1200L,
                forceReschedule = false,
            ),
        )
        // forceReschedule = true 时始终重排
        assertFalse(
            LyricIdleFramePolicy.shouldKeepExistingWake(
                nowUptimeMs = 1000L,
                existingDueUptimeMs = 1800L,
                nextDueUptimeMs = 1802L,
                forceReschedule = true,
            ),
        )
    }

    @Test
    fun stopsContinuousFramesForStaticLrcAndWordGaps() {
        val wordLine = LyricLine(
            words = listOf(
                LyricWord(1000L, 1400L, "你"),
                LyricWord(1400L, 1800L, "好"),
            ),
            startTime = 1000L,
            endTime = 1800L,
        )
        // LRC 纯逐行歌词：静止期彻底停帧
        assertFalse(
            LyricIdleFramePolicy.shouldRunContinuousFrame(
                isPlaying = true,
                isBrowsing = false,
                hasScrollAnimation = false,
                hasActiveInterlude = false,
                isOutroActive = false,
                styleId = LyricEffectStyleId.DEFAULT,
                useWordTiming = false,
                currentLine = wordLine,
                lineEndMs = 4000L,
                positionMs = 1200L,
            ),
        )
        // KRC 逐字歌词：吟唱中与 750ms 浮起余韵内持续渲染，唱完后静止停帧
        assertTrue(
            LyricIdleFramePolicy.shouldRunContinuousFrame(
                isPlaying = true,
                isBrowsing = false,
                hasScrollAnimation = false,
                hasActiveInterlude = false,
                isOutroActive = false,
                styleId = LyricEffectStyleId.DEFAULT,
                useWordTiming = true,
                currentLine = wordLine,
                lineEndMs = 4000L,
                positionMs = 1200L,
            ),
        )
        assertTrue(
            LyricIdleFramePolicy.shouldRunContinuousFrame(
                isPlaying = true,
                isBrowsing = false,
                hasScrollAnimation = false,
                hasActiveInterlude = false,
                isOutroActive = false,
                styleId = LyricEffectStyleId.DEFAULT,
                useWordTiming = true,
                currentLine = wordLine,
                lineEndMs = 4000L,
                positionMs = 2400L,
            ),
        )
        assertFalse(
            LyricIdleFramePolicy.shouldRunContinuousFrame(
                isPlaying = true,
                isBrowsing = false,
                hasScrollAnimation = false,
                hasActiveInterlude = false,
                isOutroActive = false,
                styleId = LyricEffectStyleId.DEFAULT,
                useWordTiming = true,
                currentLine = wordLine,
                lineEndMs = 4000L,
                positionMs = 3000L,
            ),
        )
        // 间奏灯/收尾特效期间保持连续渲染
        assertTrue(
            LyricIdleFramePolicy.shouldRunContinuousFrame(
                isPlaying = true,
                isBrowsing = false,
                hasScrollAnimation = false,
                hasActiveInterlude = true,
                isOutroActive = false,
                styleId = LyricEffectStyleId.DEFAULT,
                useWordTiming = false,
                currentLine = wordLine,
                lineEndMs = 4000L,
                positionMs = 3000L,
            ),
        )
    }

    @Test
    fun computeWakeDelayAddsGuardAndClampsRange() {
        assertEquals(16L, LyricIdleFramePolicy.computeWakeDelayMs(1000L, 1002L))
        assertEquals(204L, LyricIdleFramePolicy.computeWakeDelayMs(1000L, 1200L))
        assertEquals(400L, LyricIdleFramePolicy.computeWakeDelayMs(1000L, 5000L))
        assertEquals(400L, LyricIdleFramePolicy.computeWakeDelayMs(1000L, null))
    }
}
