package cn.partialy.pm.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaybackServiceCoordinator
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEvent
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEventType
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticRecorder
import cn.partialy.pm.player.diagnostic.PlaybackPlayerSnapshot
import cn.partialy.pm.statusbarlyric.StatusBarLyricOverlayController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Media3 管理前台服务及通知；PlayerEngine 持有稳定会话。 */
@AndroidEntryPoint
@UnstableApi
class MusicService : MediaLibraryService() {
    @Inject lateinit var musicController: MusicController
    @Inject lateinit var serviceCoordinator: PlaybackServiceCoordinator
    @Inject lateinit var diagnostics: PlaybackDiagnosticRecorder
    @Inject lateinit var statusBarLyricOverlayController: StatusBarLyricOverlayController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var attachedSession: MediaSession? = null
    private var observedPlayer: Player? = null
    private lateinit var watchdog: MediaSessionWatchdog
    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) {
                watchdog.check(player, periodic = false)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        setForegroundServiceTimeoutMs(DEFAULT_FOREGROUND_SERVICE_TIMEOUT_MS)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId(CHANNEL_ID)
                .setChannelName(R.string.app_name)
                .build()
                .apply { setSmallIcon(R.drawable.ic_pm_icon) }
        )
        watchdog = MediaSessionWatchdog(
            notificationManager = getSystemService(NotificationManager::class.java),
            notificationId = NOTIFICATION_ID,
            ensureSession = ::ensureSession,
            refreshNotification = {
                runCatching { triggerNotificationUpdate() }
                    .onFailure { Log.w(TAG, "Media notification update failed", it) }
            },
            report = ::recordHealth,
        )
        ensureSession()
        observePlayer()
        serviceCoordinator.onServiceStarted(this)
        serviceScope.launch {
            musicController.playerEvents.collect {
                ensureSession()
                observePlayer()
            }
        }
        serviceScope.launch {
            while (isActive) {
                delay(HEALTH_CHECK_INTERVAL_MS)
                watchdog.check(musicController.exoPlayer, periodic = true)
            }
        }
        statusBarLyricOverlayController.start()
    }

    /** 检查实际注册状态，而不是只比较本地引用。 */
    private fun ensureSession(): Boolean {
        val session = musicController.mediaSession ?: return false
        if (attachedSession === session && sessions.contains(session)) return false
        attachedSession?.takeIf { it !== session }?.let { previous ->
            runCatching { removeSession(previous) }
                .onFailure { Log.w(TAG, "Remove previous media session failed", it) }
        }
        if (!sessions.contains(session)) addSession(session)
        attachedSession = session
        session.setSessionActivity(createPlayerPendingIntent())
        recordHealth("session_attached")
        return true
    }

    private fun observePlayer() {
        val player = musicController.exoPlayer
        if (observedPlayer !== player) {
            observedPlayer?.removeListener(playerListener)
            observedPlayer = player
            player?.addListener(playerListener)
        }
        watchdog.check(player, periodic = false)
    }

    private fun recordHealth(action: String) {
        val player = musicController.exoPlayer
        diagnostics.record(PlaybackDiagnosticEvent(
            eventType = PlaybackDiagnosticEventType.SESSION_HEALTH,
            action = action,
            snapshot = PlaybackPlayerSnapshot(
                playWhenReady = player?.playWhenReady == true,
                isPlaying = player?.isPlaying == true,
                playbackState = player?.playbackState ?: Player.STATE_IDLE,
            ),
        ))
    }

    private fun createPlayerPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            this, 0, PlayerActivity.createLaunchIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun createNotificationChannel() {
        val name = getString(R.string.app_name)
        val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.notification_channel_named_description, name)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        observedPlayer?.removeListener(playerListener)
        observedPlayer = null
        serviceCoordinator.onServiceDestroyed(this)
        statusBarLyricOverlayController.stop()
        attachedSession?.let { session -> runCatching { removeSession(session) } }
        attachedSession = null
        super.onDestroy()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        musicController.mediaSession

    private companion object {
        const val TAG = "MusicService"
        const val NOTIFICATION_ID = 13
        const val CHANNEL_ID = "music_channel"
        const val HEALTH_CHECK_INTERVAL_MS = 30_000L
    }
}
