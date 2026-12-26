package cn.partialy.pm.ui.home

import cn.partialy.pm.activity.MainTopLevelDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopLevelPageTransitionPolicyTest {

    @Test
    fun orderMatchesBottomNavigationLeftToRight() {
        assertEquals(0, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.HOME))
        assertEquals(1, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.FM))
        assertEquals(2, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.DISCOVER))
        assertEquals(3, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.MINE))
        assertEquals(-1, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.ROAM))
    }

    @Test
    fun directionResolvesForwardBackwardAndSame() {
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.FM))
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.FM, MainTopLevelDestination.DISCOVER))
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.DISCOVER))
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.MINE))
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.MINE))

        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.MINE, MainTopLevelDestination.DISCOVER))
        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.MINE, MainTopLevelDestination.FM))
        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.FM))
        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.FM, MainTopLevelDestination.HOME))
        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.MINE, MainTopLevelDestination.HOME))
        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.HOME))

        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.HOME))
        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.FM, MainTopLevelDestination.FM))
        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.DISCOVER))
        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.MINE, MainTopLevelDestination.MINE))
        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.ROAM))
        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.ROAM, MainTopLevelDestination.MINE))
    }

    @Test
    fun durationScalesWithRemainingDistanceAndClamps() {
        assertEquals(
            TopLevelPageTransitionPolicy.DURATION_MS,
            TopLevelPageTransitionPolicy.resolveDurationMs(1000f, 1000),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.MIN_DURATION_MS,
            TopLevelPageTransitionPolicy.resolveDurationMs(100f, 1000),
        )
        assertEquals(
            240L,
            TopLevelPageTransitionPolicy.resolveDurationMs(750f, 1000),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.DURATION_MS,
            TopLevelPageTransitionPolicy.resolveDurationMs(500f, 0),
        )
    }

    @Test
    fun modeDistinguishesRoamEnterExitAndHorizontalSlide() {
        assertEquals(
            TopLevelPageTransitionPolicy.TransitionMode.NONE,
            TopLevelPageTransitionPolicy.resolveMode(null, MainTopLevelDestination.HOME),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.TransitionMode.NONE,
            TopLevelPageTransitionPolicy.resolveMode(MainTopLevelDestination.ROAM, MainTopLevelDestination.ROAM),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.TransitionMode.HORIZONTAL_SLIDE,
            TopLevelPageTransitionPolicy.resolveMode(MainTopLevelDestination.HOME, MainTopLevelDestination.DISCOVER),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.TransitionMode.HORIZONTAL_SLIDE,
            TopLevelPageTransitionPolicy.resolveMode(MainTopLevelDestination.HOME, MainTopLevelDestination.FM),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.TransitionMode.ROAM_ENTER,
            TopLevelPageTransitionPolicy.resolveMode(MainTopLevelDestination.HOME, MainTopLevelDestination.ROAM),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.TransitionMode.ROAM_EXIT,
            TopLevelPageTransitionPolicy.resolveMode(MainTopLevelDestination.ROAM, MainTopLevelDestination.MINE),
        )
    }

    @Test
    fun roamDurationScalesForEnterExitAndMidwayReversal() {
        assertEquals(
            TopLevelPageTransitionPolicy.ROAM_ENTER_DURATION_MS,
            TopLevelPageTransitionPolicy.resolveRoamDurationMs(0f, 1f),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.ROAM_EXIT_DURATION_MS,
            TopLevelPageTransitionPolicy.resolveRoamDurationMs(1f, 0f),
        )
        assertEquals(
            260L,
            TopLevelPageTransitionPolicy.resolveRoamDurationMs(0.5f, 0f),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.ROAM_MIN_DURATION_MS,
            TopLevelPageTransitionPolicy.resolveRoamDurationMs(0.9f, 1f),
        )
    }

    @Test
    fun roamFrameEvaluatesBlackHoleEnterAndReverseExitMonotonically() {
        val start = TopLevelPageTransitionPolicy.evaluateRoamFrame(0f)
        assertEquals(1f, start.hostScale, 0.0001f)
        assertEquals(1f, start.hostAlpha, 0.0001f)
        assertEquals(0f, start.backdropAlpha, 0.0001f)
        assertEquals(TopLevelPageTransitionPolicy.ROAM_CONTENT_MIN_SCALE, start.roamContentScale, 0.0001f)
        assertEquals(0f, start.roamContentAlpha, 0.0001f)
        assertEquals(0f, start.bottomMorphProgress, 0.0001f)

        val end = TopLevelPageTransitionPolicy.evaluateRoamFrame(1f)
        assertEquals(TopLevelPageTransitionPolicy.ROAM_HOST_MAX_SCALE, end.hostScale, 0.0001f)
        assertEquals(0f, end.hostAlpha, 0.0001f)
        assertEquals(1f, end.backdropAlpha, 0.0001f)
        assertEquals(1f, end.roamContentScale, 0.0001f)
        assertEquals(1f, end.roamContentAlpha, 0.0001f)
        assertEquals(1f, end.bottomMorphProgress, 0.0001f)

        val early = TopLevelPageTransitionPolicy.evaluateRoamFrame(0.25f)
        assertTrue(early.hostScale > 1f)
        assertTrue(early.hostAlpha in 0.01f..0.99f)
        assertTrue(early.backdropAlpha in 0.01f..0.99f)
        assertEquals(0f, early.roamContentAlpha, 0.0001f)

        val mid = TopLevelPageTransitionPolicy.evaluateRoamFrame(0.50f)
        assertTrue(mid.roamContentAlpha in 0.01f..0.99f)
        assertTrue(mid.roamContentScale > TopLevelPageTransitionPolicy.ROAM_CONTENT_MIN_SCALE)
        assertTrue(mid.roamContentScale < 1f)

        val late = TopLevelPageTransitionPolicy.evaluateRoamFrame(0.75f)
        assertEquals(0f, late.hostAlpha, 0.0001f)
        assertEquals(1f, late.backdropAlpha, 0.0001f)
        assertTrue(late.roamContentAlpha > mid.roamContentAlpha)

        var prev = start
        for (i in 1..20) {
            val cur = TopLevelPageTransitionPolicy.evaluateRoamFrame(i / 20f)
            assertTrue(cur.hostScale >= prev.hostScale)
            assertTrue(cur.hostAlpha <= prev.hostAlpha)
            assertTrue(cur.backdropAlpha >= prev.backdropAlpha)
            assertTrue(cur.roamContentScale >= prev.roamContentScale)
            assertTrue(cur.roamContentAlpha >= prev.roamContentAlpha)
            assertTrue(cur.bottomMorphProgress >= prev.bottomMorphProgress)
            prev = cur
        }
    }
}
