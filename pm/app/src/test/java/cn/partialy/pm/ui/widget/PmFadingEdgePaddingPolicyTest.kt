package cn.partialy.pm.ui.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PmFadingEdgePaddingPolicyTest {

    @Test
    fun clipToPaddingFalseCompensatesAllFourEdgesToViewBounds() {
        assertTrue(PmFadingEdgePaddingPolicy.isPaddingOffsetRequired(clipToPadding = false))
        assertEquals(-36, PmFadingEdgePaddingPolicy.resolveTopPaddingOffset(clipToPadding = false, paddingTop = 36))
        assertEquals(72, PmFadingEdgePaddingPolicy.resolveBottomPaddingOffset(clipToPadding = false, paddingBottom = 72))
        assertEquals(-24, PmFadingEdgePaddingPolicy.resolveLeftPaddingOffset(clipToPadding = false, paddingLeft = 24))
        assertEquals(42, PmFadingEdgePaddingPolicy.resolveRightPaddingOffset(clipToPadding = false, paddingRight = 42))
    }

    @Test
    fun clipToPaddingTrueKeepsZeroPaddingOffsets() {
        assertFalse(PmFadingEdgePaddingPolicy.isPaddingOffsetRequired(clipToPadding = true))
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveTopPaddingOffset(clipToPadding = true, paddingTop = 36))
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveBottomPaddingOffset(clipToPadding = true, paddingBottom = 72))
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveLeftPaddingOffset(clipToPadding = true, paddingLeft = 24))
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveRightPaddingOffset(clipToPadding = true, paddingRight = 42))
    }

    @Test
    fun negativePaddingValuesAreClampedToZero() {
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveTopPaddingOffset(clipToPadding = false, paddingTop = -10))
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveBottomPaddingOffset(clipToPadding = false, paddingBottom = -10))
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveLeftPaddingOffset(clipToPadding = false, paddingLeft = -10))
        assertEquals(0, PmFadingEdgePaddingPolicy.resolveRightPaddingOffset(clipToPadding = false, paddingRight = -10))
    }
}
