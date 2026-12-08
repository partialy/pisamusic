package cn.partialy.pm.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageRingMathTest {

    @Test
    fun emptyOrAllZeroProducesNoArcs() {
        val arcs = StorageRingMath.computeArcs(
            listOf(
                StorageRingMath.SegmentInput("song", 0L, 1),
                StorageRingMath.SegmentInput("dl", 0L, 2),
            ),
        )
        assertTrue(arcs.isEmpty())
    }

    @Test
    fun singleNonZeroSegmentSpansFullCircle() {
        val arcs = StorageRingMath.computeArcs(
            listOf(
                StorageRingMath.SegmentInput("song", 0L, 1),
                StorageRingMath.SegmentInput("dl", 1024L, 2),
            ),
        )
        assertEquals(1, arcs.size)
        assertEquals("dl", arcs.first().id)
        assertEquals(-90f, arcs.first().startAngleDeg, 0.001f)
        assertEquals(360f, arcs.first().sweepAngleDeg, 0.001f)
    }

    @Test
    fun multipleSegmentsRespectMinimumArcAndFitCircleWithGaps() {
        val arcs = StorageRingMath.computeArcs(
            segments = listOf(
                StorageRingMath.SegmentInput("song", 2_000_000_000L, 1),
                StorageRingMath.SegmentInput("dl", 1_500_000_000L, 2),
                StorageRingMath.SegmentInput("req", 100_000L, 3),
                StorageRingMath.SegmentInput("lyric", 1_000L, 4),
            ),
            gapDeg = 15f,
            minSweepDeg = 10f,
        )
        assertEquals(4, arcs.size)
        // 极小占比段受最小弧度保底，缩放后仍明显可见
        assertTrue(arcs[3].sweepAngleDeg >= 8f)
        // 总弧长 + 间隙不超过 360 度
        val totalSpan = arcs.sumOf { it.sweepAngleDeg.toDouble() } + 15.0 * arcs.size
        assertEquals(360.0, totalSpan, 0.5)
        // 相邻段无重叠
        for (i in 1 until arcs.size) {
            val prevEnd = arcs[i - 1].startAngleDeg + arcs[i - 1].sweepAngleDeg
            assertTrue(arcs[i].startAngleDeg > prevEnd)
        }
    }

    @Test
    fun fiveSegmentsIncludingLocalMediaStayNormalized() {
        val arcs = StorageRingMath.computeArcs(
            segments = listOf(
                StorageRingMath.SegmentInput("song", 500L, 1),
                StorageRingMath.SegmentInput("dl", 400L, 2),
                StorageRingMath.SegmentInput("req", 50L, 3),
                StorageRingMath.SegmentInput("lyric", 25L, 4),
                StorageRingMath.SegmentInput("local_media", 25L, 5),
            ),
            gapDeg = 12f,
            minSweepDeg = 10f,
        )
        assertEquals(5, arcs.size)
        val totalSpan = arcs.sumOf { it.sweepAngleDeg.toDouble() } + 12.0 * 5
        assertEquals(360.0, totalSpan, 0.5)
    }
}
