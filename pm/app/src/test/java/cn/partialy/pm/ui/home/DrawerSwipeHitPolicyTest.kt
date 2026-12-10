package cn.partialy.pm.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerSwipeHitPolicyTest {
    @Test
    fun visibleBoundsAreHalfOpen() {
        assertTrue(DrawerSwipeHitPolicy.contains(10f, 20f, 10, 20, 100, 200))
        assertTrue(DrawerSwipeHitPolicy.contains(99.9f, 199.9f, 10, 20, 100, 200))
        assertFalse(DrawerSwipeHitPolicy.contains(100f, 30f, 10, 20, 100, 200))
        assertFalse(DrawerSwipeHitPolicy.contains(20f, 200f, 10, 20, 100, 200))
        assertFalse(DrawerSwipeHitPolicy.contains(9.9f, 30f, 10, 20, 100, 200))
        assertFalse(DrawerSwipeHitPolicy.contains(20f, 19.9f, 10, 20, 100, 200))
    }

    @Test
    fun heroAndFiveCardContainerAcceptSwipeOnlyInsideVisibleAppBar() {
        assertTrue(DrawerSwipeHitPolicy.acceptsMineRegion(true, true, false, false, false))
        assertTrue(DrawerSwipeHitPolicy.acceptsMineRegion(true, false, true, false, false))
        assertTrue(DrawerSwipeHitPolicy.acceptsMineRegion(true, true, true, false, false))
        assertFalse(DrawerSwipeHitPolicy.acceptsMineRegion(false, true, false, false, false))
        assertFalse(DrawerSwipeHitPolicy.acceptsMineRegion(false, false, true, false, false))
        assertFalse(DrawerSwipeHitPolicy.acceptsMineRegion(true, false, false, false, false))
    }

    @Test
    fun overlappingToolbarAndPlaylistControlsKeepTheirOwnGestures() {
        assertFalse(DrawerSwipeHitPolicy.acceptsMineRegion(true, true, false, true, false))
        assertFalse(DrawerSwipeHitPolicy.acceptsMineRegion(true, false, true, false, true))
        assertFalse(DrawerSwipeHitPolicy.acceptsMineRegion(true, true, true, true, true))
    }
}
