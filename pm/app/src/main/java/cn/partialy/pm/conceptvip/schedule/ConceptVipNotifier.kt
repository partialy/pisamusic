package cn.partialy.pm.conceptvip.schedule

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
import cn.partialy.pm.activity.ConceptVipActivity
import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinOutcome

/**
 * 概念会员领取系统通知（汇总结果 + 定时跳过留痕）。
 * 通知内容不含 token / cookie / 完整敏感凭据。
 */
internal class ConceptVipNotifier(context: Context) {
    private val app = context.applicationContext

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        val mgr = app.getSystemService(NotificationManager::class.java) ?: return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULT,
                "KLAUTO 领取结果",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "KLAUTO 领取完成后的结果提醒"
                enableLights(true)
            }
        )
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULT_STATUS_BAR,
                "KLAUTO 领取结果（通知栏）",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "使用应用悬浮窗展示卡片时，在通知栏保留的 KLAUTO 领取结果"
            }
        )
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_INFO,
                "KLAUTO 定时提醒",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "定时触发但无需执行时的静音留痕提醒"
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun canPostNotifications(): Boolean =
        hasPermission() && NotificationManagerCompat.from(app).areNotificationsEnabled()

    private fun openActivityIntent(): PendingIntent = PendingIntent.getActivity(
        app,
        8611,
        Intent(app, ConceptVipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun detailLine(outcome: ConceptVipCheckinOutcome): String {
        val mark = if (outcome.success) "✓" else "✗"
        val tail = when {
            outcome.error.isNotBlank() -> outcome.error
            outcome.vipEndTime.isNotBlank() -> "VIP 至 ${outcome.vipEndTime}"
            else -> "详见 KLAUTO 页"
        }
        return "$mark ${outcome.nickname}：广告 ${outcome.adClaimCount}/${outcome.adClaimTotal}，$tail"
    }

    fun notifyResult(
        results: List<ConceptVipCheckinOutcome>,
        preferStatusBarOnly: Boolean = false,
    ): Boolean {
        if (!canPostNotifications() || results.isEmpty()) return false
        val ok = results.count { it.success }
        val fail = results.size - ok
        val title = when {
            fail == 0 -> "KLAUTO 领取：全部成功（${results.size} 个账号）"
            ok == 0 -> "KLAUTO 领取：全部失败（${results.size} 个账号）"
            else -> "KLAUTO 领取完成：成功 $ok 个，失败 $fail 个"
        }
        val body = results.joinToString("\n") { detailLine(it) }
        val channelId = if (preferStatusBarOnly) CHANNEL_RESULT_STATUS_BAR else CHANNEL_RESULT
        val priority = if (preferStatusBarOnly) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH
        val notification = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle(title)
            .setContentText(results.firstOrNull()?.let { detailLine(it) } ?: title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openActivityIntent())
            .setAutoCancel(true)
            .setPriority(priority)
            .build()
        return runCatching {
            NotificationManagerCompat.from(app).notify(NOTIFY_RESULT_ID, notification)
            true
        }.getOrDefault(false)
    }

    fun cancelResultNotification() {
        runCatching { NotificationManagerCompat.from(app).cancel(NOTIFY_RESULT_ID) }
    }

    fun notifySkipped(message: String) {
        if (!hasPermission()) return
        val notification = NotificationCompat.Builder(app, CHANNEL_INFO)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle("KLAUTO 定时领取")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openActivityIntent())
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(NOTIFY_INFO_ID, notification) }
    }

    fun notifyReloginNeeded(nickname: String) {
        if (!hasPermission()) return
        val message = "账号「$nickname」登录凭据已失效，自动续票与领取已暂停，请前往 KLAUTO 页面重新登录。"
        val notification = NotificationCompat.Builder(app, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle("KLAUTO 凭据已失效")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openActivityIntent())
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(NOTIFY_RELOGIN_ID, notification) }
    }

    companion object {
        const val CHANNEL_PROGRESS = "concept_vip_checkin_progress"
        private const val CHANNEL_RESULT = "concept_vip_checkin_result"
        private const val CHANNEL_RESULT_STATUS_BAR = "concept_vip_checkin_result_status_bar"
        private const val CHANNEL_INFO = "concept_vip_checkin_info"
        private const val NOTIFY_RESULT_ID = 8612
        private const val NOTIFY_INFO_ID = 8614
        private const val NOTIFY_RELOGIN_ID = 8615
    }
}
