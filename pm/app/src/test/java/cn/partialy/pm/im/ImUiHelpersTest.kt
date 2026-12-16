package cn.partialy.pm.im

import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.im.ImMessageBannerDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImUiHelpersTest {

    @Test
    fun formatBadgeCount_capsAt99Plus() {
        assertEquals("", ImFormatters.formatBadgeCount(0))
        assertEquals("", ImFormatters.formatBadgeCount(-3))
        assertEquals("1", ImFormatters.formatBadgeCount(1))
        assertEquals("99", ImFormatters.formatBadgeCount(99))
        assertEquals("99+", ImFormatters.formatBadgeCount(100))
        assertEquals("99+", ImFormatters.formatBadgeCount(999))
    }

    @Test
    fun bannerDispatcher_suppressesSelfOrCurrentChatOrBackground() {
        // 自己发的消息不弹横幅
        assertFalse(
            ImMessageBannerDispatcher.shouldShowBanner(
                isFromSelf = true,
                conversationId = "conv-1",
                currentActiveChatId = null,
                hasForegroundActivity = true,
            ),
        )
        // 当前正在看该会话的聊天页时不弹横幅
        assertFalse(
            ImMessageBannerDispatcher.shouldShowBanner(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = "conv-1",
                hasForegroundActivity = true,
            ),
        )
        // 后台无前台 Activity 时不弹横幅
        assertFalse(
            ImMessageBannerDispatcher.shouldShowBanner(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = null,
                hasForegroundActivity = false,
            ),
        )
        // 前台其他页面或正在看另一个会话时允许弹出
        assertTrue(
            ImMessageBannerDispatcher.shouldShowBanner(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = "conv-2",
                hasForegroundActivity = true,
            ),
        )
        assertTrue(
            ImMessageBannerDispatcher.shouldShowBanner(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = null,
                hasForegroundActivity = true,
            ),
        )
    }
}
