package cn.partialy.pm.ui.home

import cn.partialy.pm.activity.MainTopLevelDestination
import org.junit.Assert.assertEquals
import org.junit.Test

class TopLevelPageTransitionPolicyTest {

    @Test
    fun orderMatchesBottomNavigationLeftToRight() {
        assertEquals(0, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.HOME))
        assertEquals(1, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.DISCOVER))
        assertEquals(2, TopLevelPageTransitionPolicy.orderIndex(MainTopLevelDestination.MINE))
    }

    @Test
    fun directionResolvesForwardBackwardAndSame() {
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.DISCOVER))
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.MINE))
        assertEquals(1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.MINE))

        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.MINE, MainTopLevelDestination.DISCOVER))
        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.MINE, MainTopLevelDestination.HOME))
        assertEquals(-1, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.HOME))

        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.HOME, MainTopLevelDestination.HOME))
        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.DISCOVER))
        assertEquals(0, TopLevelPageTransitionPolicy.resolveDirection(MainTopLevelDestination.MINE, MainTopLevelDestination.MINE))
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
}
