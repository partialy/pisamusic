package cn.partialy.pm.ui.player.lyricstyle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KaraokeInactiveBlurCacheTest {

    @Test
    fun quantizeBlurHalfPxIsMonotonicAndBounded() {
        assertEquals(1, KaraokeInactiveBlurCache.quantizeBlurHalfPx(0f))
        assertEquals(1, KaraokeInactiveBlurCache.quantizeBlurHalfPx(0.1f))
        assertEquals(2, KaraokeInactiveBlurCache.quantizeBlurHalfPx(1.0f))
        assertEquals(3, KaraokeInactiveBlurCache.quantizeBlurHalfPx(1.4f))
        assertEquals(8, KaraokeInactiveBlurCache.quantizeBlurHalfPx(4.0f))
        assertTrue(
            KaraokeInactiveBlurCache.quantizeBlurHalfPx(6.2f) >=
                KaraokeInactiveBlurCache.quantizeBlurHalfPx(5.9f),
        )
    }

    @Test
    fun computeTightBoundsCoversGlyphsAndBlurMarginWithoutFullscreenBloat() {
        val blurRadius = 8f
        val bounds = KaraokeInactiveBlurCache.computeTightBounds(
            minX = 78f,
            maxX = 620f,
            relTop = -64f,
            relBottom = 22f,
            blurRadiusPx = blurRadius,
        )
        val expectedPad = blurRadius * 2.5f + 2f
        assertTrue(bounds.drawLeft <= 78f - expectedPad)
        assertTrue(bounds.drawLeft + bounds.width >= 620f + expectedPad)
        assertTrue(bounds.drawRelTop <= -64f - expectedPad)
        assertTrue(bounds.drawRelTop + bounds.height >= 22f + expectedPad)

        // 紧致包围盒面积远小于典型全视口（1080 × 1800）
        val viewportArea = 1080L * 1800L
        val tightArea = bounds.width.toLong() * bounds.height.toLong()
        assertTrue(tightArea < viewportArea / 10L)
    }
}
