package cn.partialy.pm.ui.home.refreshed

import cn.partialy.pm.network.checkin.CheckinLogItemDto
import cn.partialy.pm.network.checkin.CheckinStatusDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTabletCheckinPolicyTest {

    @Test
    fun `今天固定居中且跨月记录可从 recentLogs 命中`() {
        val status = CheckinStatusDto(
            enabled = true,
            serverDay = "2026-12-01",
            checkedInToday = true,
            monthLogs = listOf(
                CheckinLogItemDto(checkinDay = "2026-12-01"),
            ),
            recentLogs = listOf(
                CheckinLogItemDto(checkinDay = "2026-11-30"),
            ),
        )

        val slots = HomeTabletCheckinPolicy.buildFiveDaySlots(status = status, loggedIn = true)
        assertEquals(5, slots.size)
        assertEquals(listOf("29", "30", "1", "2", "3"), slots.map { it.label })
        assertEquals(
            listOf("2026-11-29", "2026-11-30", "2026-12-01", "2026-12-02", "2026-12-03"),
            slots.map { it.dayKey },
        )
        assertTrue(slots[2].isToday)
        assertFalse(slots[0].isToday)
        assertEquals(
            listOf(
                DayCheckinVisualState.PAST_MISSED,
                DayCheckinVisualState.PAST_SIGNED,
                DayCheckinVisualState.TODAY_SIGNED,
                DayCheckinVisualState.FUTURE,
                DayCheckinVisualState.FUTURE,
            ),
            slots.map { it.state },
        )
    }

    @Test
    fun `未签到且已登录时今天为待签状态`() {
        val status = CheckinStatusDto(
            enabled = true,
            serverDay = "2026-12-26",
            checkedInToday = false,
            monthLogs = listOf(
                CheckinLogItemDto(checkinDay = "2026-12-24"),
            ),
        )

        val slots = HomeTabletCheckinPolicy.buildFiveDaySlots(status = status, loggedIn = true)
        assertEquals(listOf("24", "25", "26", "27", "28"), slots.map { it.label })
        assertEquals(DayCheckinVisualState.PAST_SIGNED, slots[0].state)
        assertEquals(DayCheckinVisualState.PAST_MISSED, slots[1].state)
        assertEquals(DayCheckinVisualState.TODAY_PENDING, slots[2].state)
        assertEquals(DayCheckinVisualState.FUTURE, slots[3].state)
        assertEquals(DayCheckinVisualState.FUTURE, slots[4].state)
    }

    @Test
    fun `未登录时五天全部为未登录态`() {
        val slots = HomeTabletCheckinPolicy.buildFiveDaySlots(status = null, loggedIn = false)
        assertEquals(5, slots.size)
        assertTrue(slots.all { it.state == DayCheckinVisualState.LOGGED_OUT })
        assertTrue(slots[2].isToday)
    }

    @Test
    fun `听歌时长超过 999 分钟转为小时显示`() {
        assertEquals("0m", HomeTabletCheckinPolicy.formatCompactListeningDuration(0L))
        assertEquals("182m", HomeTabletCheckinPolicy.formatCompactListeningDuration(182L))
        assertEquals("999m", HomeTabletCheckinPolicy.formatCompactListeningDuration(999L))
        assertEquals("16h", HomeTabletCheckinPolicy.formatCompactListeningDuration(1000L))
        assertEquals("123h", HomeTabletCheckinPolicy.formatCompactListeningDuration(7380L))
    }
}
