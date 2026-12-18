package cn.partialy.pm.lanlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.activity.LanLinkActivity
import cn.partialy.pm.lanlink.protocol.LanLinkRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 局域网联动前台保活服务（mediaPlayback）：
 * - 当手机作为子设备（CLIENT）或主设备（HOST）运行时拉起前台服务并持有 PARTIAL_WAKE_LOCK；
 * - 防止子设备暂停本地 ExoPlayer 后失去前台状态，在息屏时被 Android Doze / HyperOS 墓碑冻结网络导致自动断连；
 * - 实时同步状态通知，点击返回联动页，支持通知栏一键断开/停止。
 */
class LanLinkForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var foregroundStarted = false
    private var lastSummaryKey: String = ""

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        acquireWakeLock()
        promoteForeground(LanLinkManager.stateFlow.value)
        stateJob = serviceScope.launch {
            LanLinkManager.stateFlow.collect { snap ->
                if (snap.role == LanLinkRole.IDLE) {
                    stopSelf()
                    return@collect
                }
                val summaryKey = buildSummaryKey(snap)
                if (summaryKey != lastSummaryKey) {
                    lastSummaryKey = summaryKey
                    promoteForeground(snap)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_LAN_LINK) {
            LanLinkManager.stopAll()
            stopSelf()
            return START_NOT_STICKY
        }
        val snap = LanLinkManager.stateFlow.value
        if (snap.role == LanLinkRole.IDLE) {
            stopSelf()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        promoteForeground(snap)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stateJob?.cancel()
        stateJob = null
        serviceScope.cancel()
        releaseWakeLock()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
        super.onDestroy()
    }

    private fun promoteForeground(snap: LanLinkUiSnapshot) {
        val notification = buildNotification(snap)
        if (!foregroundStarted) {
            runCatching {
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
                foregroundStarted = true
            }.onFailure { err ->
                Log.w(TAG, "startForeground failed for LanLinkForegroundService", err)
            }
        } else {
            runCatching {
                getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun buildSummaryKey(snap: LanLinkUiSnapshot): String = when (snap.role) {
        LanLinkRole.HOST -> "H:${snap.members.size}:${snap.calibrationTone}:${snap.wsPort}"
        LanLinkRole.CLIENT -> "C:${snap.clientState.connected}:${snap.clientState.reconnecting}:" +
            "${snap.clientState.hostName}:${snap.clientState.track?.title}:${snap.calibrationTone}"
        LanLinkRole.IDLE -> "I"
    }

    private fun buildNotification(snap: LanLinkUiSnapshot): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN,
            Intent(this, LanLinkActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            REQ_STOP,
            Intent(this, LanLinkForegroundService::class.java).apply {
                action = ACTION_STOP_LAN_LINK
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val (title, text, actionLabel) = when (snap.role) {
            LanLinkRole.HOST -> {
                val t = if (snap.calibrationTone) "内网组播节拍校准中" else "内网组播主设备广播中"
                val sub = "已连接 ${snap.members.size} 台子设备 · 息屏保活运行中"
                Triple(t, sub, "停止广播")
            }
            LanLinkRole.CLIENT -> {
                val cs = snap.clientState
                val hostLabel = cs.hostName?.ifBlank { "主设备" } ?: "主设备"
                val trackTitle = cs.track?.title
                val t = when {
                    snap.calibrationTone -> "独立节拍校准模式"
                    !trackTitle.isNullOrBlank() -> trackTitle
                    else -> "内网组播同步播放中"
                }
                val sub = when {
                    cs.reconnecting -> "正在重连 $hostLabel…"
                    cs.connected -> "已连接 $hostLabel · 息屏保活运行中"
                    else -> "正在连接内网组播主设备…"
                }
                Triple(t, sub, "断开连接")
            }
            LanLinkRole.IDLE -> Triple("内网组播", "准备就绪", "关闭")
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openIntent)
            .addAction(0, actionLabel, stopIntent)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "内网组播",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持内网组播多设备音频同步在后台与息屏时不断连"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pm:lan_link_cpu_lock").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "LanLink"
        private const val CHANNEL_ID = "lan_link_channel"
        private const val NOTIFICATION_ID = 29_021
        private const val REQ_OPEN = 29_022
        private const val REQ_STOP = 29_023
        private const val ACTION_STOP_LAN_LINK = "cn.partialy.pm.action.STOP_LAN_LINK"

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, LanLinkForegroundService::class.java)
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { err ->
                Log.w(TAG, "Failed to start LanLinkForegroundService", err)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, LanLinkForegroundService::class.java))
            }
        }
    }
}
