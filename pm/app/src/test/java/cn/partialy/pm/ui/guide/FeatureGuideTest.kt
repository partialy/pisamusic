package cn.partialy.pm.ui.guide

import cn.partialy.pm.ui.home.FloatingNavBottomBarStateTest.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureGuideTest {

    @Test
    fun prefsRespectsOnceVersionedAndManualPoliciesAndReset() {
        val prefs = InMemorySharedPreferences()

        assertFalse(FeatureGuidePrefs.isCompleted(prefs, "bottom_nav_refresh_v2", GuideShowPolicy.Once))
        FeatureGuidePrefs.markCompleted(prefs, "bottom_nav_refresh_v2", GuideShowPolicy.Once)
        assertTrue(FeatureGuidePrefs.isCompleted(prefs, "bottom_nav_refresh_v2", GuideShowPolicy.Once))

        val v1 = GuideShowPolicy.OncePerVersion("3.3.0")
        val v2 = GuideShowPolicy.OncePerVersion("3.4.0")
        assertFalse(FeatureGuidePrefs.isCompleted(prefs, "player_skin", v1))
        FeatureGuidePrefs.markCompleted(prefs, "player_skin", v1)
        assertTrue(FeatureGuidePrefs.isCompleted(prefs, "player_skin", v1))
        assertFalse(FeatureGuidePrefs.isCompleted(prefs, "player_skin", v2))

        // Manual 模式不读写持久化完成记录
        assertNull(FeatureGuidePrefs.storageKey("dev_preview", GuideShowPolicy.Manual))
        FeatureGuidePrefs.markCompleted(prefs, "dev_preview", GuideShowPolicy.Manual)
        assertFalse(FeatureGuidePrefs.isCompleted(prefs, "dev_preview", GuideShowPolicy.Manual))

        // reset 同时清理普通键与按版本键
        FeatureGuidePrefs.reset(prefs, "player_skin")
        assertFalse(FeatureGuidePrefs.isCompleted(prefs, "player_skin", v1))
        assertTrue(FeatureGuidePrefs.isCompleted(prefs, "bottom_nav_refresh_v2", GuideShowPolicy.Once))
    }

    @Test
    fun dismissReasonCorrectlyDistinguishesCompletionVsTransientInterruption() {
        assertTrue(GuideDismissReason.ConfirmButton.marksCompleted)
        assertTrue(GuideDismissReason.CloseButton.marksCompleted)
        assertTrue(GuideDismissReason.BackPressed.marksCompleted)
        assertTrue(GuideDismissReason.CompletedExternally.marksCompleted)

        assertFalse(GuideDismissReason.HostPaused.marksCompleted)
        assertFalse(GuideDismissReason.HostDestroyed.marksCompleted)
        assertFalse(GuideDismissReason.Replaced.marksCompleted)
        assertFalse(GuideDismissReason.TargetUnavailable.marksCompleted)
    }

    @Test
    fun positionerPlacesAboveBottomBarWithCenteredArrowWithinSafeArea() {
        val safeArea = GuideBounds(left = 48f, top = 120f, right = 1032f, bottom = 2280f)
        val bottomNav = GuideBounds(left = 42f, top = 2050f, right = 1038f, bottom = 2230f)

        val result = FeatureGuidePositioner.compute(
            preferred = GuidePlacement.Above,
            targets = listOf(bottomNav),
            safeArea = safeArea,
            cardWidth = 840f,
            cardHeight = 360f,
            gapPx = 18f,
            arrowEdgeMarginPx = 96f,
        )

        assertEquals(GuidePlacement.Above, result.resolvedPlacement)
        assertEquals(GuideArrowDirection.Bottom, result.arrowDirection)
        assertEquals(2050f - 18f - 360f, result.cardTop, 0.5f)
        assertEquals(540f - 420f, result.cardLeft, 0.5f)
        assertEquals(420f, result.arrowOffsetPx, 0.5f)
    }

    @Test
    fun positionerAutoFlipsBelowWhenTopSpaceInsufficientAndClampsArrowOnEdgeTarget() {
        val safeArea = GuideBounds(left = 32f, top = 100f, right = 1048f, bottom = 2200f)
        val topLeftButton = GuideBounds(left = 40f, top = 120f, right = 160f, bottom = 210f)

        val result = FeatureGuidePositioner.compute(
            preferred = GuidePlacement.Auto,
            targets = listOf(topLeftButton),
            safeArea = safeArea,
            cardWidth = 760f,
            cardHeight = 300f,
            gapPx = 16f,
            arrowEdgeMarginPx = 80f,
        )

        assertEquals(GuidePlacement.Below, result.resolvedPlacement)
        assertEquals(GuideArrowDirection.Top, result.arrowDirection)
        assertEquals(32f, result.cardLeft, 0.5f)
        assertEquals(210f + 16f, result.cardTop, 0.5f)
        // 目标中心 x=100 距离卡片左缘 68 < 80，应被安全钳制到 arrowEdgeMarginPx=80
        assertEquals(80f, result.arrowOffsetPx, 0.5f)
    }

    @Test
    fun positionerUnionsMultipleTargetsCorrectly() {
        val leftIsland = GuideBounds(left = 40f, top = 2060f, right = 820f, bottom = 2220f)
        val rightOrb = GuideBounds(left = 850f, top = 2060f, right = 1010f, bottom = 2220f)

        val union = FeatureGuidePositioner.unionBounds(listOf(leftIsland, rightOrb))
        assertEquals(40f, union.left, 0.01f)
        assertEquals(2060f, union.top, 0.01f)
        assertEquals(1010f, union.right, 0.01f)
        assertEquals(2220f, union.bottom, 0.01f)
        assertEquals(525f, union.centerX, 0.01f)
    }
}
