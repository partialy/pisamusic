package cn.partialy.pm.ui.widget.anchoredmenu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PmAnchoredPopupPlacementTest {

    @Test
    fun `explicit ABOVE and BELOW override auto space calculation`() {
        assertTrue(
            PmAnchoredPopupController.resolvePlaceAbove(
                verticalPlacement = PmAnchoredVerticalPlacement.ABOVE,
                availableBelowPx = 800,
                availableAbovePx = 200,
                minPreferredBelowPx = 140,
            ),
        )
        assertFalse(
            PmAnchoredPopupController.resolvePlaceAbove(
                verticalPlacement = PmAnchoredVerticalPlacement.BELOW,
                availableBelowPx = 20,
                availableAbovePx = 800,
                minPreferredBelowPx = 140,
            ),
        )
    }

    @Test
    fun `AUTO flips above only when below space is insufficient and above is larger`() {
        assertFalse(
            PmAnchoredPopupController.resolvePlaceAbove(
                verticalPlacement = PmAnchoredVerticalPlacement.AUTO,
                availableBelowPx = 200,
                availableAbovePx = 600,
                minPreferredBelowPx = 140,
            ),
        )
        assertTrue(
            PmAnchoredPopupController.resolvePlaceAbove(
                verticalPlacement = PmAnchoredVerticalPlacement.AUTO,
                availableBelowPx = 80,
                availableAbovePx = 500,
                minPreferredBelowPx = 140,
            ),
        )
        assertFalse(
            PmAnchoredPopupController.resolvePlaceAbove(
                verticalPlacement = PmAnchoredVerticalPlacement.AUTO,
                availableBelowPx = 80,
                availableAbovePx = 60,
                minPreferredBelowPx = 140,
            ),
        )
    }

    @Test
    fun `translationY rises upward when placed above and drops downward when placed below`() {
        val density = 3f
        assertEquals(30f, PmAnchoredPopupController.resolveTranslationY(placeAbove = true, density = density, progress = 0f), 0.001f)
        assertEquals(0f, PmAnchoredPopupController.resolveTranslationY(placeAbove = true, density = density, progress = 1f), 0.001f)
        assertEquals(-30f, PmAnchoredPopupController.resolveTranslationY(placeAbove = false, density = density, progress = 0f), 0.001f)
        assertEquals(0f, PmAnchoredPopupController.resolveTranslationY(placeAbove = false, density = density, progress = 1f), 0.001f)
    }
}
