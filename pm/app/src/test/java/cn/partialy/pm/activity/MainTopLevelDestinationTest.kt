package cn.partialy.pm.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainTopLevelDestinationTest {

    @Test
    fun `首次启动或无效状态默认恢复首页`() {
        assertEquals(MainTopLevelDestination.HOME, MainTopLevelDestination.restore(null))
        assertEquals(MainTopLevelDestination.HOME, MainTopLevelDestination.restore("unknown"))
    }

    @Test
    fun `保存值恢复对应顶层页面`() {
        MainTopLevelDestination.values().forEach { destination ->
            assertEquals(destination, MainTopLevelDestination.restore(destination.savedValue))
        }
    }

    @Test
    fun `来源落点记忆只保留非随听页面且 ROAM 回退首页`() {
        assertTrue(MainTopLevelDestination.ROAM.isRoam)
        assertFalse(MainTopLevelDestination.HOME.isRoam)
        assertFalse(MainTopLevelDestination.FM.isRoam)

        assertEquals(MainTopLevelDestination.HOME, MainTopLevelDestination.restoreNonRoam("roam"))
        assertEquals(MainTopLevelDestination.HOME, MainTopLevelDestination.restoreNonRoam(null))
        assertEquals(MainTopLevelDestination.FM, MainTopLevelDestination.restoreNonRoam("fm"))
        assertEquals(MainTopLevelDestination.DISCOVER, MainTopLevelDestination.restoreNonRoam("discover"))
        assertEquals(MainTopLevelDestination.MINE, MainTopLevelDestination.restoreNonRoam("mine"))

        assertEquals(
            MainTopLevelDestination.FM,
            MainTopLevelDestination.nextLastNonRoam(
                current = MainTopLevelDestination.FM,
                previousLastNonRoam = MainTopLevelDestination.HOME,
            ),
        )

        assertEquals(
            MainTopLevelDestination.DISCOVER,
            MainTopLevelDestination.nextLastNonRoam(
                current = MainTopLevelDestination.DISCOVER,
                previousLastNonRoam = MainTopLevelDestination.HOME,
            ),
        )
        assertEquals(
            MainTopLevelDestination.MINE,
            MainTopLevelDestination.nextLastNonRoam(
                current = MainTopLevelDestination.ROAM,
                previousLastNonRoam = MainTopLevelDestination.MINE,
            ),
        )
    }
}
