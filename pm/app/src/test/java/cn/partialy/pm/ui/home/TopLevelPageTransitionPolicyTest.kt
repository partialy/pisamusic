package cn.partialy.pm.ui.home

import cn.partialy.pm.activity.MainTopLevelDestination
import org.junit.Assert.assertEquals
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
            220L,
            TopLevelPageTransitionPolicy.resolveRoamDurationMs(0.5f, 0f),
        )
        assertEquals(
            TopLevelPageTransitionPolicy.ROAM_MIN_DURATION_MS,
            TopLevelPageTransitionPolicy.resolveRoamDurationMs(0.9f, 1f),
        )
    }
}
