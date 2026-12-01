package cn.partialy.pm.service

import android.app.NotificationManager
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/** 只修复真实播放期间的会话异常；不以心跳重新弹出已被关闭的通知。 */
@UnstableApi
internal class MediaSessionWatchdog(
    private val notificationManager: NotificationManager,
    private val notificationId: Int,
    private val ensureSession: () -> Boolean,
    private val refreshNotification: () -> Unit,
    private val report: (String) -> Unit,
) {
    private var seenNotification = false
    private var attempted = false
    private var disappearanceReported = false
    private var hadPlayIntent = false

    fun check(player: Player?, periodic: Boolean) {
        val active = player != null && player.mediaItemCount > 0 && player.playWhenReady &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        if (!active) {
            hadPlayIntent = false
            return
        }
        if (!hadPlayIntent) {
            hadPlayIntent = true
            attempted = false
            seenNotification = false
            disappearanceReported = false
        }
        if (ensureSession()) {
            report("session_reattached")
            refreshNotification()
        }
        val posted = runCatching {
            notificationManager.activeNotifications.any { it.id == notificationId }
        }.getOrNull() ?: return
        if (posted) {
            seenNotification = true
            disappearanceReported = false
            return
        }
        // 已出现又消失可能是用户主动关闭，不能仅凭 activeNotifications 强制重发。
        if (periodic && seenNotification && !disappearanceReported) {
            disappearanceReported = true
            report("notification_disappeared")
        }
        if (!periodic || seenNotification || attempted) return
        attempted = true
        report("notification_missing_before_first_post")
        refreshNotification()
    }
}
