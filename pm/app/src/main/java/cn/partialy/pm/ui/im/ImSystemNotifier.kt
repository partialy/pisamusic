package cn.partialy.pm.ui.im

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import cn.partialy.pm.R
import cn.partialy.pm.activity.ImChatActivity
import cn.partialy.pm.im.ImSystemNotificationConfig
import cn.partialy.pm.im.ImSystemNotificationStyle
import java.util.Collections

/**
 * 联系作者 IM 后台系统通知派发器：
 * - 预先注册 4 条独立通道（悬浮/状态栏 × 角标开/关），规避 Android 8+ 通道创建后 importance 与 showBadge 不可动态修改的限制；
 * - 仅在 App 不在前台时由 [ImMessageBannerDispatcher] 触发；
 * - 支持隐私模式（隐藏具体正文内容，仅提示「收到 N 条新消息」）与点击直达对应聊天详情页。
 */
internal class ImSystemNotifier(context: Context) {
    private val app = context.applicationContext
    private val activeIds: MutableSet<Int> = Collections.synchronizedSet(HashSet())

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        val mgr = app.getSystemService(NotificationManager::class.java) ?: return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_HEADS_UP_BADGE,
                "联系作者 · 悬浮消息通知",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "App 在后台时以悬浮横幅与状态栏提醒新消息，并显示未读数字角标"
                setShowBadge(true)
                enableLights(true)
                enableVibration(true)
            },
        )
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_HEADS_UP_NO_BADGE,
                "联系作者 · 悬浮消息通知（无角标）",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "App 在后台时以悬浮横幅与状态栏提醒新消息，不显示桌面角标"
                setShowBadge(false)
                enableLights(true)
                enableVibration(true)
            },
        )
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_STATUS_BAR_BADGE,
                "联系作者 · 状态栏消息通知",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "App 在后台时仅在状态栏与通知抽屉提醒新消息，并显示未读数字角标"
                setShowBadge(true)
            },
        )
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_STATUS_BAR_NO_BADGE,
                "联系作者 · 状态栏消息通知（无角标）",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "App 在后台时仅在状态栏与通知抽屉提醒新消息，不显示桌面角标"
                setShowBadge(false)
            },
        )
    }

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun canPostNotifications(): Boolean =
        hasPermission() && NotificationManagerCompat.from(app).areNotificationsEnabled()

    fun notifyMessage(
        conversationId: String,
        peerUserId: String,
        peerDisplayName: String,
        peerAvatarUrl: String,
        isOfficial: Boolean,
        archived: Boolean,
        peerOnline: Boolean,
        preview: String,
        timestampMs: Long,
        conversationUnreadCount: Int,
        totalUnreadCount: Int,
        config: ImSystemNotificationConfig,
        forceStatusBarOnly: Boolean = false,
    ): Boolean {
        if (!config.enabled || conversationId.isBlank() || !canPostNotifications()) return false

        val effectiveConfig = if (forceStatusBarOnly) {
            config.copy(style = ImSystemNotificationStyle.STATUS_BAR)
        } else {
            config
        }
        val channelId = resolveChannelId(effectiveConfig)
        val notifyId = notificationIdFor(conversationId)
        val isHeadsUp = ImSystemNotificationStyle.normalize(effectiveConfig.style) == ImSystemNotificationStyle.HEADS_UP
        val (title, body) = buildNotificationText(
            peerDisplayName = peerDisplayName,
            preview = preview,
            conversationUnread = conversationUnreadCount,
            hideContent = effectiveConfig.hideContent,
        )

        val chatIntent = Intent(app, ImChatActivity::class.java).apply {
            putExtra(ImChatActivity.EXTRA_CONVERSATION_ID, conversationId)
            putExtra(ImChatActivity.EXTRA_PEER_USER_ID, peerUserId)
            putExtra(ImChatActivity.EXTRA_PEER_NAME, peerDisplayName)
            putExtra(ImChatActivity.EXTRA_PEER_AVATAR, peerAvatarUrl)
            putExtra(ImChatActivity.EXTRA_IS_OFFICIAL, isOfficial)
            putExtra(ImChatActivity.EXTRA_ARCHIVED, archived)
            putExtra(ImChatActivity.EXTRA_PEER_ONLINE, peerOnline)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentIntent = PendingIntent.getActivity(
            app,
            notifyId,
            chatIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setWhen(timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(contentIntent)
            .setPriority(if (isHeadsUp) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setDefaults(if (isHeadsUp) NotificationCompat.DEFAULT_ALL else NotificationCompat.DEFAULT_SOUND)
            .setVisibility(
                if (config.hideContent) NotificationCompat.VISIBILITY_PRIVATE
                else NotificationCompat.VISIBILITY_PUBLIC,
            )

        if (config.badgeEnabled) {
            builder
                .setNumber(totalUnreadCount.coerceAtLeast(1))
                .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
        } else {
            builder
                .setNumber(0)
                .setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
        }

        return runCatching {
            NotificationManagerCompat.from(app).notify(notifyId, builder.build())
            activeIds.add(notifyId)
            true
        }.getOrDefault(false)
    }

    fun cancelConversation(conversationId: String) {
        if (conversationId.isBlank()) return
        val id = notificationIdFor(conversationId)
        activeIds.remove(id)
        runCatching { NotificationManagerCompat.from(app).cancel(id) }
    }

    fun cancelAll() {
        val snapshot = synchronized(activeIds) {
            val copy = activeIds.toList()
            activeIds.clear()
            copy
        }
        val mgr = NotificationManagerCompat.from(app)
        snapshot.forEach { id ->
            runCatching { mgr.cancel(id) }
        }
    }

    companion object {
        const val CHANNEL_HEADS_UP_BADGE = "im_msg_heads_up_badge"
        const val CHANNEL_HEADS_UP_NO_BADGE = "im_msg_heads_up_no_badge"
        const val CHANNEL_STATUS_BAR_BADGE = "im_msg_status_bar_badge"
        const val CHANNEL_STATUS_BAR_NO_BADGE = "im_msg_status_bar_no_badge"
        private const val NOTIFY_ID_BASE = 29_100

        internal fun notificationIdFor(conversationId: String): Int =
            NOTIFY_ID_BASE + (conversationId.hashCode() and 0x0FFF)

        internal fun resolveChannelId(config: ImSystemNotificationConfig): String {
            val headsUp = ImSystemNotificationStyle.normalize(config.style) == ImSystemNotificationStyle.HEADS_UP
            return when {
                headsUp && config.badgeEnabled -> CHANNEL_HEADS_UP_BADGE
                headsUp && !config.badgeEnabled -> CHANNEL_HEADS_UP_NO_BADGE
                !headsUp && config.badgeEnabled -> CHANNEL_STATUS_BAR_BADGE
                else -> CHANNEL_STATUS_BAR_NO_BADGE
            }
        }

        internal fun buildNotificationText(
            peerDisplayName: String,
            preview: String,
            conversationUnread: Int,
            hideContent: Boolean,
        ): Pair<String, String> {
            val safeUnread = conversationUnread.coerceAtLeast(1)
            if (hideContent) {
                return "联系作者" to "收到 $safeUnread 条新消息"
            }
            val title = peerDisplayName.ifBlank { "作者" }
            val cleanPreview = preview.ifBlank { "发来一条新消息" }
            val body = if (safeUnread > 1) "[$safeUnread 条] $cleanPreview" else cleanPreview
            return title to body
        }
    }
}
