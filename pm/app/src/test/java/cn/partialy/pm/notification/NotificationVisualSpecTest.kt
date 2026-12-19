package cn.partialy.pm.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class NotificationVisualSpecTest {

    @Test
    fun resolvesKnownAndUnknownCategoriesSafely() {
        val benefit = NotificationVisualSpec.resolveCategory("benefit")
        assertEquals("权益奖励", benefit.label)
        assertEquals(NotificationVisualSpec.Tone.EMERALD, benefit.tone)

        val interaction = NotificationVisualSpec.resolveCategory("interaction")
        assertEquals("互动反馈", interaction.label)
        assertEquals(NotificationVisualSpec.Tone.VIOLET, interaction.tone)

        val system = NotificationVisualSpec.resolveCategory("system")
        assertEquals("系统通知", system.label)
        assertEquals(NotificationVisualSpec.Tone.SKY, system.tone)

        val unknown = NotificationVisualSpec.resolveCategory("vip_v2")
        assertEquals("通知 (vip_v2)", unknown.label)
        assertEquals(NotificationVisualSpec.Tone.NEUTRAL, unknown.tone)
    }

    @Test
    fun groupsNotificationsIntoTodayAndEarlierWithCleanDividers() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 18, 15, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val twoHoursAgo = now - 2 * 3_600_000L
        val thirtyMinsAgo = now - 30 * 60_000L
        val twoDaysAgo = now - 2 * 86_400_000L

        val items = listOf(
            NotificationListItemDto(id = "n1", title = "最新一条", createdAt = thirtyMinsAgo),
            NotificationListItemDto(id = "n2", title = "今天早些", createdAt = twoHoursAgo),
            NotificationListItemDto(id = "n3", title = "两天前", createdAt = twoDaysAgo),
        )

        val rows = NotificationVisualSpec.buildGroupedRows(items, hasMore = true, nowMillis = now)
        assertEquals(6, rows.size)
        assertEquals("今天", (rows[0] as NotificationVisualSpec.ListRow.GroupHeader).label)
        assertTrue((rows[1] as NotificationVisualSpec.ListRow.NotificationItem).showBottomDivider)
        assertFalse((rows[2] as NotificationVisualSpec.ListRow.NotificationItem).showBottomDivider)
        assertEquals("更早", (rows[3] as NotificationVisualSpec.ListRow.GroupHeader).label)
        assertFalse((rows[4] as NotificationVisualSpec.ListRow.NotificationItem).showBottomDivider)
        assertTrue((rows[5] as NotificationVisualSpec.ListRow.Footer).hasMore)

        val historyOnly = NotificationVisualSpec.buildGroupedRows(
            listOf(NotificationListItemDto(id = "n3", title = "两天前", createdAt = twoDaysAgo)),
            hasMore = false,
            nowMillis = now,
        )
        assertEquals("历史通知", (historyOnly[0] as NotificationVisualSpec.ListRow.GroupHeader).label)
        assertFalse((historyOnly[2] as NotificationVisualSpec.ListRow.Footer).hasMore)
    }

    @Test
    fun formatsRelativeTimeMatchingDesignDraft() {
        val now = 1_766_050_800_000L
        assertEquals("刚刚", NotificationVisualSpec.formatRelativeTime(now - 20_000L, now))
        assertEquals("14 分钟前", NotificationVisualSpec.formatRelativeTime(now - 14 * 60_000L, now))
        assertEquals("3 小时前", NotificationVisualSpec.formatRelativeTime(now - 3 * 3_600_000L, now))
        assertTrue(NotificationVisualSpec.formatRelativeTime(now - 30 * 3_600_000L, now).startsWith("昨天 "))
    }
}
