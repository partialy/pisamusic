package cn.partialy.pm.ui.player.lyricstyle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricSweepMaskTest {

    private fun glyph(
        text: String,
        x: Float,
        width: Float,
        startMs: Long,
        endMs: Long,
    ) = EffectGlyph(
        text = text,
        x = x,
        baselineY = 0f,
        width = width,
        logicalX = x,
        startTimeMs = startMs,
        endTimeMs = endMs,
        rowIndex = 0,
    )

    @Test
    fun endpointsExtendByHalfFadeOnMultiAndSingleGlyphRows() {
        val fadeWidth = 24f
        val single = RowSweepTimeline.build(
            glyphs = listOf(glyph("好", x = 100f, width = 30f, startMs = 1000L, endMs = 1500L)),
            fadeWidth = fadeWidth,
            rowLeft = 100f,
            rowRight = 130f,
        )
        val singleCursor = RowSweepCursor()
        assertEquals(100f - 12f, single.sweepCenter(900L, singleCursor), 0.001f)
        assertEquals(130f + 12f, single.sweepCenter(1600L, singleCursor), 0.001f)

        val multi = RowSweepTimeline.build(
            glyphs = listOf(
                glyph("你", x = 100f, width = 20f, startMs = 1000L, endMs = 1200L),
                glyph("好", x = 120f, width = 20f, startMs = 1200L, endMs = 1500L),
            ),
            fadeWidth = fadeWidth,
            rowLeft = 100f,
            rowRight = 140f,
        )
        val multiCursor = RowSweepCursor()
        assertEquals(88f, multi.sweepCenter(1000L, multiCursor), 0.001f)
        assertEquals(120f, multi.sweepCenter(1200L, multiCursor), 0.001f)
        assertEquals(152f, multi.sweepCenter(1500L, multiCursor), 0.001f)
    }

    @Test
    fun middleGlyphInterpolatesLinearlyAndGapsHoldAtSegmentEnd() {
        val timeline = RowSweepTimeline.build(
            glyphs = listOf(
                glyph("A", x = 90f, width = 30f, startMs = 10000L, endMs = 10100L),
                glyph("B", x = 120f, width = 36f, startMs = 10200L, endMs = 10500L),
                glyph("C", x = 156f, width = 30f, startMs = 10600L, endMs = 10900L),
            ),
            fadeWidth = 20f,
            rowLeft = 90f,
            rowRight = 186f,
        )
        val cursor = RowSweepCursor()

        // 段间空隙 10150ms 停留在首段末端 (120f)
        assertEquals(120f, timeline.sweepCenter(10150L, cursor), 0.001f)
        // 中间字 B (120..156px, 10200..10500ms) 在 10350ms 居中 138f
        assertEquals(138f, timeline.sweepCenter(10350L, cursor), 0.001f)
        // 段间空隙 10550ms 停留在 B 末端 (156f)
        assertEquals(156f, timeline.sweepCenter(10550L, cursor), 0.001f)
    }

    @Test
    fun cursorHandlesForwardStepBackwardSeekAndLargeJump() {
        val timeline = RowSweepTimeline.build(
            glyphs = listOf(
                glyph("1", x = 0f, width = 20f, startMs = 1000L, endMs = 1500L),
                glyph("2", x = 20f, width = 20f, startMs = 1500L, endMs = 2000L),
                glyph("3", x = 40f, width = 20f, startMs = 2500L, endMs = 3500L),
                glyph("4", x = 60f, width = 20f, startMs = 4000L, endMs = 4500L),
            ),
            fadeWidth = 10f,
            rowLeft = 0f,
            rowRight = 80f,
        )
        val cursor = RowSweepCursor()

        // 大跳 (> 1000ms) 直接二分定位到第 4 段中点 (60..85 => 72.5f)
        assertEquals(72.5f, timeline.sweepCenter(4250L, cursor), 0.001f)
        assertEquals(3, cursor.index)

        // 倒退 Seek 回到第 2 段中点 (20..40 => 30f)
        assertEquals(30f, timeline.sweepCenter(1750L, cursor), 0.001f)
        assertEquals(1, cursor.index)

        // 正常前向推进到第 3 段中点 (40..60 => 50f)
        assertEquals(50f, timeline.sweepCenter(3000L, cursor), 0.001f)
        assertEquals(2, cursor.index)
    }

    @Test
    fun glyphLiftStartsAtZeroAndDecaysQuadraticallyOver700ms() {
        val maxLift = 6f
        assertEquals(0f, computeV2GlyphLiftY(999L, 1000L, maxLift), 0.0001f)
        assertEquals(0f, computeV2GlyphLiftY(1000L, 1000L, maxLift), 0.0001f)

        val mid = computeV2GlyphLiftY(1350L, 1000L, maxLift)
        assertEquals(-4.5f, mid, 0.001f)
        assertTrue(mid < 0f && mid > -maxLift)

        assertEquals(-maxLift, computeV2GlyphLiftY(1700L, 1000L, maxLift), 0.0001f)
        assertEquals(-maxLift, computeV2GlyphLiftY(2500L, 1000L, maxLift), 0.0001f)
    }

    @Test
    fun secondarySweepCenterSpansFullWidthWithHalfFadeMargins() {
        val totalW = 200f
        val fadeW = 20f
        assertEquals(-10f, computeSecondarySweepCenter(0f, totalW, fadeW), 0.001f)
        assertEquals(100f, computeSecondarySweepCenter(0.5f, totalW, fadeW), 0.001f)
        assertEquals(210f, computeSecondarySweepCenter(1f, totalW, fadeW), 0.001f)
    }
}
