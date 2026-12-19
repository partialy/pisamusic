package cn.partialy.pm.ui.drawer

import cn.partialy.pm.model.SidebarListSectionDto
import cn.partialy.pm.model.SidebarMenuItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarMenuBadgePriorityTest {

    private fun stateWithRuleDot(
        isLocalMode: Boolean = false,
        imShowEntryBubble: Boolean = false,
        imUnreadCount: Int = 0,
        notificationUnreadCount: Int = 0,
        hasRuleDot: Boolean = false,
    ): SidebarMenuUiState {
        val sections = if (hasRuleDot) {
            listOf(
                SidebarListSectionDto(
                    id = "sec-1",
                    enabled = true,
                    items = listOf(
                        SidebarMenuItemDto(
                            id = "item-1",
                            name = "活动",
                            badgeType = SidebarMenuUiState.BADGE_DOT_ALWAYS,
                        ),
                    ),
                ),
            )
        } else {
            emptyList()
        }
        return SidebarMenuUiState(
            isLocalMode = isLocalMode,
            listSections = sections,
            imShowEntryBubble = imShowEntryBubble,
            imUnreadCount = imUnreadCount,
            notificationUnreadCount = notificationUnreadCount,
        )
    }

    @Test
    fun messageBadgeTakesPriorityOverRuleRedDotAndCapsAt99Plus() {
        val both = stateWithRuleDot(
            imShowEntryBubble = true,
            imUnreadCount = 3,
            notificationUnreadCount = 4,
            hasRuleDot = true,
        )
        assertEquals(7, both.messageBadgeCount)
        assertTrue(both.hasRuleRedDot)
        assertEquals(SidebarMenuBadgeBinder.Display.Number("7"), SidebarMenuBadgeBinder.resolve(both))

        val overflow = stateWithRuleDot(
            imShowEntryBubble = true,
            imUnreadCount = 60,
            notificationUnreadCount = 50,
            hasRuleDot = true,
        )
        assertEquals(110, overflow.messageBadgeCount)
        assertEquals(SidebarMenuBadgeBinder.Display.Number("99+"), SidebarMenuBadgeBinder.resolve(overflow))
    }

    @Test
    fun fallsBackToRedDotWhenNoUnreadMessagesAndNoneWhenNothing() {
        val imBubbleDismissedWithRuleDot = stateWithRuleDot(
            imShowEntryBubble = false,
            imUnreadCount = 5,
            notificationUnreadCount = 0,
            hasRuleDot = true,
        )
        assertEquals(0, imBubbleDismissedWithRuleDot.messageBadgeCount)
        assertEquals(SidebarMenuBadgeBinder.Display.RedDot, SidebarMenuBadgeBinder.resolve(imBubbleDismissedWithRuleDot))

        val nothing = stateWithRuleDot(
            imShowEntryBubble = false,
            imUnreadCount = 0,
            notificationUnreadCount = 0,
            hasRuleDot = false,
        )
        assertEquals(SidebarMenuBadgeBinder.Display.None, SidebarMenuBadgeBinder.resolve(nothing))
    }

    @Test
    fun localModeHidesBothCountBadgeAndRedDot() {
        val local = stateWithRuleDot(
            isLocalMode = true,
            imShowEntryBubble = true,
            imUnreadCount = 9,
            notificationUnreadCount = 8,
            hasRuleDot = true,
        )
        assertEquals(0, local.messageBadgeCount)
        assertFalse(local.hasRuleRedDot)
        assertEquals(SidebarMenuBadgeBinder.Display.None, SidebarMenuBadgeBinder.resolve(local))
    }

    @Test
    fun repositoryAggregatesImAndNotificationUnreadCounts() {
        val repo = SidebarMenuRepository(NoOpSidebarMenuCache())
        repo.setImEntryUnread(showBubble = true, unreadCount = 2)
        repo.setNotificationUnreadCount(5)
        assertEquals(7, repo.state.value.messageBadgeCount)

        repo.setImEntryUnread(showBubble = false, unreadCount = 2)
        assertEquals(5, repo.state.value.messageBadgeCount)

        repo.setNotificationUnreadCount(0)
        assertEquals(0, repo.state.value.messageBadgeCount)
    }
}
