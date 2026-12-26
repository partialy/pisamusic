package cn.partialy.pm.im

import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.im.ImMessageBannerDispatcher
import cn.partialy.pm.ui.im.ImNotificationDeliveryTarget
import cn.partialy.pm.ui.im.ImSystemNotifier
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

    @Test
    fun decideDelivery_routesForegroundBannerVsBackgroundSystemNotification() {
        // 后台 + 通知开关开 + 无悬浮窗权限 -> 降级发系统通知（含横幅）
        assertEquals(
            ImNotificationDeliveryTarget.BACKGROUND_SYSTEM_NOTIFICATION,
            ImMessageBannerDispatcher.decideDelivery(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = null,
                isAppInForeground = false,
                systemNotificationEnabled = true,
                canDrawOverlays = false,
            ),
        )
        // 后台 + 通知开关开 + 有悬浮窗权限 -> 悬浮窗卡片 + 通知栏留痕
        assertEquals(
            ImNotificationDeliveryTarget.BACKGROUND_OVERLAY_AND_STATUS_NOTIFICATION,
            ImMessageBannerDispatcher.decideDelivery(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = null,
                isAppInForeground = false,
                systemNotificationEnabled = true,
                canDrawOverlays = true,
            ),
        )
        // 后台 + 通知开关关 -> 不打扰
        assertEquals(
            ImNotificationDeliveryTarget.NONE,
            ImMessageBannerDispatcher.decideDelivery(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = null,
                isAppInForeground = false,
                systemNotificationEnabled = false,
            ),
        )
        // 前台（即使系统通知开启）-> 保持既有顶部横幅
        assertEquals(
            ImNotificationDeliveryTarget.FOREGROUND_BANNER,
            ImMessageBannerDispatcher.decideDelivery(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = "conv-2",
                isAppInForeground = true,
                systemNotificationEnabled = true,
            ),
        )
        // 前台且正在看同一会话 -> 不弹横幅也不发系统通知
        assertEquals(
            ImNotificationDeliveryTarget.NONE,
            ImMessageBannerDispatcher.decideDelivery(
                isFromSelf = false,
                conversationId = "conv-1",
                currentActiveChatId = "conv-1",
                isAppInForeground = true,
                systemNotificationEnabled = true,
            ),
        )
    }

    @Test
    fun systemNotifier_routesFourChannelsAndPrivacyContentCorrectly() {
        assertEquals(
            ImSystemNotifier.CHANNEL_HEADS_UP_BADGE,
            ImSystemNotifier.resolveChannelId(
                ImSystemNotificationConfig(enabled = true, style = ImSystemNotificationStyle.HEADS_UP, badgeEnabled = true),
            ),
        )
        assertEquals(
            ImSystemNotifier.CHANNEL_HEADS_UP_NO_BADGE,
            ImSystemNotifier.resolveChannelId(
                ImSystemNotificationConfig(enabled = true, style = ImSystemNotificationStyle.HEADS_UP, badgeEnabled = false),
            ),
        )
        assertEquals(
            ImSystemNotifier.CHANNEL_STATUS_BAR_BADGE,
            ImSystemNotifier.resolveChannelId(
                ImSystemNotificationConfig(enabled = true, style = ImSystemNotificationStyle.STATUS_BAR, badgeEnabled = true),
            ),
        )
        assertEquals(
            ImSystemNotifier.CHANNEL_STATUS_BAR_NO_BADGE,
            ImSystemNotifier.resolveChannelId(
                ImSystemNotificationConfig(enabled = true, style = ImSystemNotificationStyle.STATUS_BAR, badgeEnabled = false),
            ),
        )

        // 普通模式
        assertEquals(
            "官方作者" to "你好，问题已修复",
            ImSystemNotifier.buildNotificationText("官方作者", "你好，问题已修复", 1, hideContent = false),
        )
        assertEquals(
            "官方作者" to "[3 条] 最新回复",
            ImSystemNotifier.buildNotificationText("官方作者", "最新回复", 3, hideContent = false),
        )
        // 隐私隐藏正文模式
        assertEquals(
            "联系作者" to "收到 4 条新消息",
            ImSystemNotifier.buildNotificationText("官方作者", "敏感内容", 4, hideContent = true),
        )
    }
}
