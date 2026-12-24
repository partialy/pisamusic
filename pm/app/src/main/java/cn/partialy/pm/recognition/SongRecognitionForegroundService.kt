package cn.partialy.pm.recognition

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
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 听歌识曲麦克风前台服务（foregroundServiceType="microphone"）：
 * - 在 Android 11+ 允许 App 切到后台或其他 App 播放歌曲时继续保持麦克风录音与识别；
 * - 通知栏静默展示识别状态与一键停止按钮，识别结束后自动释放前台服务；
 * - 若识别完成时用户仍处于后台，推送可点击的结果通知直达 [SongRecognitionActivity]。
 */
@AndroidEntryPoint
class SongRecognitionForegroundService : Service() {

    @Inject lateinit var sessionManager: SongRecognitionSessionManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var foregroundStarted = false
    private var lastSubtitle: String = ""

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        acquireWakeLock()
        promoteForeground(sessionManager.state.value)
        stateJob = serviceScope.launch {
            sessionManager.state.collect { snap ->
                if (snap.phase != RecognitionPhase.LISTENING && foregroundStarted) {
                    // 等 startSession 完成状态切换后再根据需要退出，避免刚启动尚未切入 LISTENING 时被提前 stopSelf
                    if (snap.phase == RecognitionPhase.SUCCESS ||
                        snap.phase == RecognitionPhase.UNMATCHED ||
                        snap.phase == RecognitionPhase.ERROR
                    ) {
                        stopSelf()
                    }
                    return@collect
                }
                if (snap.phase == RecognitionPhase.LISTENING && snap.statusSubtitle != lastSubtitle) {
                    lastSubtitle = snap.statusSubtitle
                    promoteForeground(snap)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_RECOGNITION) {
            sessionManager.cancelSession()
            stopSelf()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        promoteForeground(sessionManager.state.value)
        return START_NOT_STICKY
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

    private fun promoteForeground(snap: SongRecognitionSessionSnapshot) {
        val notification = buildListeningNotification(snap)
        if (!foregroundStarted) {
            runCatching {
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID_LIVE, notification, type)
                foregroundStarted = true
            }.onFailure { err ->
                Log.w(TAG, "startForeground failed for SongRecognitionForegroundService", err)
            }
        } else {
            runCatching {
                getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID_LIVE, notification)
            }
        }
    }

    private fun buildListeningNotification(snap: SongRecognitionSessionSnapshot): Notification {
        val openIntent = buildOpenActivityPendingIntent(this)
        val stopIntent = PendingIntent.getService(
            this,
            REQ_STOP,
            Intent(this, SongRecognitionForegroundService::class.java).apply {
                action = ACTION_STOP_RECOGNITION
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val subtitle = snap.statusSubtitle.ifBlank { "切到其他应用播放歌曲也能继续识别" }
        return NotificationCompat.Builder(this, CHANNEL_ID_LIVE)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle("正在后台听歌识曲")
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openIntent)
            .addAction(0, "停止识曲", stopIntent)
            .build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pm:song_recognition_lock").apply {
            setReferenceCounted(false)
            runCatching { acquire(25_000L) }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "SongRecognitionFGS"
        private const val CHANNEL_ID_LIVE = "song_recognition_live_channel"
        private const val CHANNEL_ID_RESULT = "song_recognition_result_channel"
        private const val NOTIFICATION_ID_LIVE = 29_041
        private const val NOTIFICATION_ID_RESULT = 29_042
        private const val REQ_OPEN = 29_043
        private const val REQ_STOP = 29_044
        private const val ACTION_STOP_RECOGNITION = "cn.partialy.pm.action.STOP_SONG_RECOGNITION"

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SongRecognitionForegroundService::class.java)
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { err ->
                Log.w(TAG, "Failed to start SongRecognitionForegroundService", err)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, SongRecognitionForegroundService::class.java))
            }
        }

        fun notifyResult(context: Context, track: AudioMatchTrackDto) {
            val appCtx = context.applicationContext
            ensureChannels(appCtx)
            val sub = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { "点击查看识别结果并播放" }
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ID_RESULT)
                .setSmallIcon(R.drawable.ic_pm_icon)
                .setContentTitle("已识别：${track.name}")
                .setContentText(sub)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(buildOpenActivityPendingIntent(appCtx))
                .build()
            runCatching {
                appCtx.getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID_RESULT, notification)
            }
        }

        fun notifyUnmatched(context: Context) {
            val appCtx = context.applicationContext
            ensureChannels(appCtx)
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ID_RESULT)
                .setSmallIcon(R.drawable.ic_pm_icon)
                .setContentTitle("暂未识别出这首歌")
                .setContentText("点击返回听歌识曲重新尝试")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(buildOpenActivityPendingIntent(appCtx))
                .build()
            runCatching {
                appCtx.getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID_RESULT, notification)
            }
        }

        fun cancelResultNotification(context: Context) {
            runCatching {
                context.applicationContext
                    .getSystemService(NotificationManager::class.java)
                    ?.cancel(NOTIFICATION_ID_RESULT)
            }
        }

        private fun buildOpenActivityPendingIntent(context: Context): PendingIntent =
            PendingIntent.getActivity(
                context,
                REQ_OPEN,
                Intent(context, SongRecognitionActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID_LIVE) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID_LIVE,
                        "后台听歌识曲",
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "切到其他应用播放歌曲时保持麦克风识曲运行"
                        setShowBadge(false)
                    },
                )
            }
            if (nm.getNotificationChannel(CHANNEL_ID_RESULT) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID_RESULT,
                        "听歌识曲结果",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description = "后台听歌识曲完成后的结果提醒"
                        setShowBadge(false)
                    },
                )
            }
        }
    }
}
