package cn.partialy.pm.ui.player.apple

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleCoverGalleryMathTest {

    @Test
    fun computePageTransform_centerIsFlatFullScaleAndHighestZ() {
        val center = AppleCoverGalleryMath.computePageTransform(0f)
        assertEquals(1f, center.scale, 0.0001f)
        assertEquals(0f, center.rotationYDeg, 0.0001f)
        assertEquals(0f, center.translationXFactor, 0.0001f)
        assertEquals(1f, center.alpha, 0.0001f)
        assertEquals(1f, center.translationZFactor, 0.0001f)
    }

    @Test
    fun computePageTransform_sidesFoldGentlyWithHalfOverlapBehindCenter() {
        val left = AppleCoverGalleryMath.computePageTransform(-1f)
        val right = AppleCoverGalleryMath.computePageTransform(1f)
        val midRight = AppleCoverGalleryMath.computePageTransform(0.5f)

        // 温和内凹倾斜（约 24°）而非极端尖锐梯形
        assertTrue(left.rotationYDeg in 20f..28f)
        assertEquals(-left.rotationYDeg, right.rotationYDeg, 0.0001f)
        assertEquals(left.scale, right.scale, 0.0001f)
        assertTrue(left.scale in 0.86f..0.94f)
        // 向中心适度收拢约 0.18*cardW，保持零间隔同时将遮挡量缩减至原先一半
        assertTrue(left.translationXFactor in 0.16f..0.20f)
        assertEquals(-left.translationXFactor, right.translationXFactor, 0.0001f)
        assertTrue(-midRight.translationXFactor in 0.06f..0.10f)
        assertEquals(0f, left.translationZFactor, 0.0001f)
    }

    @Test
    fun computeCameraDistancePx_normalizesWithDensityForGentlePerspective() {
        val distance = AppleCoverGalleryMath.computeCameraDistancePx(cardWidthPx = 700f, density = 3f)
        assertTrue(distance in 8500f..11000f)
    }

    @Test
    fun computeGalleryCardCenterOffsetYPx_shiftsUpwardByHalfGapAndReflection() {
        val offset = AppleCoverGalleryMath.computeGalleryCardCenterOffsetYPx(
            reflectionGapPx = 21f,
            reflectionHeightPx = 179f,
        )
        assertEquals(-100f, offset, 0.0001f)
    }

    @Test
    fun formatCounterText_clampsAndFormatsOneBasedIndex() {
        assertEquals("", AppleCoverGalleryMath.formatCounterText(0, 0))
        assertEquals("1 / 12", AppleCoverGalleryMath.formatCounterText(0, 12))
        assertEquals("11 / 12", AppleCoverGalleryMath.formatCounterText(10, 12))
        assertEquals("12 / 12", AppleCoverGalleryMath.formatCounterText(99, 12))
        assertEquals("1 / 12", AppleCoverGalleryMath.formatCounterText(-5, 12))
    }

    @Test
    fun resolveCurrentIndex_prefersKeyMatchThenSafeFallback() {
        val keys = listOf("a", "b", "c")
        assertEquals(1, AppleCoverGalleryMath.resolveCurrentIndex(keys, "b", 0))
        assertEquals(2, AppleCoverGalleryMath.resolveCurrentIndex(keys, "missing", 2))
        assertEquals(2, AppleCoverGalleryMath.resolveCurrentIndex(keys, null, 99))
        assertEquals(-1, AppleCoverGalleryMath.resolveCurrentIndex(emptyList(), "a", 0))
    }
}
