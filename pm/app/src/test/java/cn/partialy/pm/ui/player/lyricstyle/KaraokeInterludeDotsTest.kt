package cn.partialy.pm.ui.player.lyricstyle

import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KaraokeInterludeDotsTest {

    @Test
    fun visibilityUsesSmoothstepAndRespectsBounds() {
        val interlude = KaraokeInterlude(startMs = 1_000L, endMs = 10_000L, nextLineIndex = 1)
        assertEquals(0f, interlude.visibility(999L, animate = true), 0.0001f)
        assertEquals(0f, interlude.visibility(10_000L, animate = true), 0.0001f)
        assertEquals(1f, interlude.visibility(1_050L, animate = false), 0.0001f)

        // 入场 480ms：240ms 为中点 0.5；120ms 为 smoothstep(0.25) = 0.15625
        assertEquals(0.15625f, interlude.visibility(1_120L, animate = true), 0.001f)
        assertEquals(0.5f, interlude.visibility(1_240L, animate = true), 0.001f)
        assertEquals(1f, interlude.visibility(1_500L, animate = true), 0.0001f)

        // 退场 420ms：结束前 210ms 为中点 0.5
        assertEquals(0.5f, interlude.visibility(9_790L, animate = true), 0.001f)
    }

    @Test
    fun breathScaleRunsSlowThreeSecondCycleWithProminentAmplitude() {
        assertEquals(1f, KaraokeInterludeDots.breathScale(elapsedMs = 750L, visibility = 1f, animate = false), 0.0001f)

        val minScale = KaraokeInterludeDots.breathScale(elapsedMs = 0L, visibility = 1f, animate = true)
        val peakScale = KaraokeInterludeDots.breathScale(elapsedMs = 1_500L, visibility = 1f, animate = true)
        val cycleEndScale = KaraokeInterludeDots.breathScale(elapsedMs = 3_000L, visibility = 1f, animate = true)

        assertEquals(0.88f, minScale, 0.001f)
        assertEquals(1.22f, peakScale, 0.001f)
        assertEquals(0.88f, cycleEndScale, 0.001f)
        assertTrue(peakScale - minScale >= 0.3f)
    }

    @Test
    fun visualTimelineInsertsInterludesBeforeTargetLinesWithExactMappings() {
        val lines = listOf(
            LyricLine(words = listOf(LyricWord(6_000L, 8_000L, "第一句")), startTime = 6_000L, endTime = 8_000L),
            LyricLine(words = listOf(LyricWord(15_000L, 18_000L, "第二句")), startTime = 15_000L, endTime = 18_000L),
            LyricLine(words = listOf(LyricWord(19_000L, 21_000L, "第三句")), startTime = 19_000L, endTime = 21_000L),
        )
        val interludes = KaraokeInterlude.build(lines, LyricFormat.KRC)
        assertEquals(2, interludes.size)

        val timeline = KaraokeVisualTimeline.build(lines, interludes)
        assertEquals(5, timeline.rows.size)
        assertTrue(timeline.rows[0] is KaraokeVisualRow.Interlude)
        assertTrue(timeline.rows[1] is KaraokeVisualRow.Lyric)
        assertTrue(timeline.rows[2] is KaraokeVisualRow.Interlude)
        assertTrue(timeline.rows[3] is KaraokeVisualRow.Lyric)
        assertTrue(timeline.rows[4] is KaraokeVisualRow.Lyric)

        assertEquals(1, timeline.lyricToVisualIndex[0])
        assertEquals(3, timeline.lyricToVisualIndex[1])
        assertEquals(4, timeline.lyricToVisualIndex[2])
        assertEquals(0, timeline.interludeVisualIndexByInterlude[interludes[0]])
        assertEquals(2, timeline.interludeVisualIndexByInterlude[interludes[1]])
    }
}
