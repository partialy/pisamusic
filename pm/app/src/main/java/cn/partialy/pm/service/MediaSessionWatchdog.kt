package cn.partialy.pm.service

import android.app.NotificationManager
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/** 只在确有播放意图、未被音频焦点抑制且准备中/播放中时恢复；暂停时不强制重弹通知。 */
@UnstableApi
internal class MediaSessionWatchdog(
    private val notificationManager: NotificationManager,
    private val notificationId: Int,
    private val ensureSession: () -> Boolean,
    private val refreshNotification: (allowControllerRebind: Boolean) -> Unit,
    private val channelBlocked: () -> Boolean,
    private val report: (String) -> Unit,
) {
    private val recovery = MediaNotificationRecoveryPolicy()
    private var blockedReported = false

    fun check(player: Player?, periodic: Boolean) {
        val active = player != null && player.mediaItemCount > 0 && player.playWhenReady &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        if (!active) {
            recovery.reset()
            blockedReported = false
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (ensureSession()) {
            report("session_reattached")
            // 给 Media3 异步通知控制器足够的连接时间，不立即拆除刚注册的会话。
            refreshNotification(false)
            recovery.deferAfterAttach(now)
        }

        val posted = runCatching {
            notificationManager.activeNotifications.any { it.id == notificationId }
        }.getOrNull() ?: return
        if (posted) {
            recovery.onPosted()
            blockedReported = false
            return
        }
        if (channelBlocked()) {
            if (!blockedReported) report("notification_channel_blocked")
            blockedReported = true
            return
        }
        blockedReported = false
        // 事件只检查状态；周期检查负责限频恢复。通知丢失后仍会重试，而非只尝试一次。
        val reason = recovery.onMissing(now, periodic) ?: return
        report(reason)
        refreshNotification(true)
    }
}

/** 独立退避策略，使用单调时钟；成功、暂停/抢占后恢复时重新开始。 */
internal class MediaNotificationRecoveryPolicy {
    private var seenNotification = false
    private var nextAttemptAt = 0L
    private var retryDelayMs = MIN_DELAY_MS

    fun reset() {
        seenNotification = false
        nextAttemptAt = 0L
        retryDelayMs = MIN_DELAY_MS
    }

    fun onPosted() {
        seenNotification = true
        nextAttemptAt = 0L
        retryDelayMs = MIN_DELAY_MS
    }

    fun deferAfterAttach(now: Long) {
        nextAttemptAt = now + MIN_DELAY_MS
    }

    fun onMissing(now: Long, periodic: Boolean): String? {
        if (!periodic || now < nextAttemptAt) return null
        nextAttemptAt = now + retryDelayMs
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(MAX_DELAY_MS)
        return if (seenNotification) "notification_disappeared_repair" else "notification_missing_repair"
    }

    private companion object {
        const val MIN_DELAY_MS = 30_000L
        const val MAX_DELAY_MS = 120_000L
    }
}
