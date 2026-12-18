package cn.partialy.pm.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaybackServiceCoordinator
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEvent
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEventType
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticRecorder
import cn.partialy.pm.player.diagnostic.PlaybackPlayerSnapshot
import cn.partialy.pm.statusbarlyric.StatusBarLyricOverlayController
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Media3 媒体会话服务：
 * - 活跃播放由 Media3 前台服务与 [MediaSessionWatchdog] 保障；
 * - 启动恢复队列后立即广播原始媒体状态，暂停态通过 [PausedMediaKeepAlivePolicy] + [AlarmManager]
 *   执行 60 秒兜底保活（避免 HyperOS 后台挂起普通 Handler/delay 定时）、暂停后 1.5s 拖尾过滤、
 *   其他 App 媒体占位避让（停播 15 秒安静期）、息屏取消/亮屏补检与用户手划尊重（Option A）。
 */
@AndroidEntryPoint
@UnstableApi
class MusicService : MediaLibraryService() {
    @Inject lateinit var musicController: MusicController
    @Inject lateinit var serviceCoordinator: PlaybackServiceCoordinator
    @Inject lateinit var diagnostics: PlaybackDiagnosticRecorder
    @Inject lateinit var statusBarLyricOverlayController: StatusBarLyricOverlayController
    @Inject lateinit var bluetoothLyricController: cn.partialy.pm.bluetoothlyric.BluetoothLyricController

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var attachedSession: MediaSession? = null
    private var observedPlayer: Player? = null
    private lateinit var watchdog: MediaSessionWatchdog
    private val keepAlivePolicy = PausedMediaKeepAlivePolicy()

    private lateinit var audioManager: AudioManager
    private lateinit var powerManager: PowerManager
    private lateinit var alarmManager: AlarmManager
    private var audioPlaybackCallback: AudioManager.AudioPlaybackCallback? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var audioDeviceCallbackReady = false
    private var audioModeListener: AudioManager.OnModeChangedListener? = null
    private var lastReportedSpeed: Float = 1.0f
    private var systemReceiverRegistered = false
    @Volatile private var hasActiveBlockingAudioConfigs = false

    private var scheduledAlarmAtElapsedMs: Long = 0L
    private var scheduledAlarmTrigger: PausedMediaTrigger? = null

    private val systemEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    Log.i(TAG, "screen_on received -> evaluating paused keep-alive")
                    evaluatePausedKeepAlive(PausedMediaTrigger.SCREEN_ON)
                }
                Intent.ACTION_SCREEN_OFF -> {
                    Log.i(TAG, "screen_off received -> updating paused keep-alive alarm")
                    evaluatePausedKeepAlive(PausedMediaTrigger.SCREEN_OFF)
                }
                ACTION_PAUSED_KEEP_ALIVE_ALARM -> {
                    val triggerName = intent.getStringExtra(EXTRA_ALARM_TRIGGER)
                    val trigger = runCatching {
                        if (triggerName.isNullOrBlank()) PausedMediaTrigger.PERIODIC_CHECK
                        else PausedMediaTrigger.valueOf(triggerName)
                    }.getOrDefault(PausedMediaTrigger.PERIODIC_CHECK)
                    scheduledAlarmAtElapsedMs = 0L
                    scheduledAlarmTrigger = null
                    Log.i(TAG, "keepAlive alarm fired trigger=$trigger")
                    evaluatePausedKeepAlive(trigger)
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
            ) {
                cn.partialy.pm.lanlink.LanLinkManager.notifyStreamReset("SEEK")
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (abs(playbackParameters.speed - lastReportedSpeed) > 0.001f) {
                lastReportedSpeed = playbackParameters.speed
                cn.partialy.pm.lanlink.LanLinkManager.notifyStreamReset("FORMAT_CHANGED")
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                    Player.EVENT_TIMELINE_CHANGED,
                )
            ) {
                val mediaId = player.currentMediaItem?.mediaId
                keepAlivePolicy.onMediaItemChanged(mediaId)
                if (!player.playWhenReady && !player.isPlaying && player.mediaItemCount > 0) {
                    musicController.restoreOriginalMediaMetadata(forceInvalidate = false)
                }
                watchdog.check(player, periodic = false)
                val trigger = if (!keepAlivePolicy.startupBroadcastDone && player.mediaItemCount > 0) {
                    PausedMediaTrigger.STARTUP_QUEUE_READY
                } else {
                    PausedMediaTrigger.STATE_EVENT
                }
                evaluatePausedKeepAlive(trigger)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        powerManager = getSystemService(PowerManager::class.java)
        alarmManager = getSystemService(AlarmManager::class.java)
        createNotificationChannel()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId(CHANNEL_ID)
                .setChannelName(R.string.app_name)
                .build()
                .apply { setSmallIcon(R.drawable.ic_pm_icon) }
        )
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_ALWAYS)
        setForegroundServiceTimeoutMs(DEFAULT_FOREGROUND_SERVICE_TIMEOUT_MS)
        setListener(object : MediaSessionService.Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                recordHealth("foreground_start_not_allowed")
                Log.w(TAG, "Media3 foreground service start not allowed by system")
            }
        })
        recordHealth("notification_environment")
        watchdog = MediaSessionWatchdog(
            notificationManager = getSystemService(NotificationManager::class.java),
            notificationId = NOTIFICATION_ID,
            ensureSession = ::ensureSession,
            refreshNotification = ::refreshMediaNotification,
            channelBlocked = ::isNotificationChannelBlocked,
            report = ::recordHealth,
        )
        registerSystemObservers()
        ensureSession()
        observePlayer()
        cn.partialy.pm.lanlink.LanLinkManager.init(this)
        cn.partialy.pm.lanlink.LanLinkManager.onPauseLocalPlayback = {
            mainHandler.post {
                if (musicController.isPlaying.value) {
                    musicController.pauseCurrent()
                }
            }
        }
        serviceCoordinator.onServiceStarted(this, onForeground = ::onAppForeground)
        serviceScope.launch {
            musicController.playerEvents.collect {
                ensureSession()
                observePlayer()
            }
        }
        serviceScope.launch {
            musicController.currentSong.collect { song ->
                val songKey = song?.let { "${it.type}_${it.id}" }
                keepAlivePolicy.onMediaItemChanged(songKey)
                cn.partialy.pm.lanlink.LanLinkManager.notifyTrackChanged(
                    song?.let {
                        cn.partialy.pm.lanlink.protocol.LanLinkTrackSnapshot(
                            trackId = "${it.type.name.lowercase()}:${it.id}",
                            title = it.name,
                            artist = it.artist,
                            album = it.album.orEmpty(),
                            durationMs = it.durationMs ?: (it.duration?.toLong()?.times(1000L) ?: 0L),
                            sourceBadge = it.type.name,
                            coverPath = null,
                        )
                    },
                )
                val player = musicController.exoPlayer
                if (song != null && player != null && player.mediaItemCount > 0 && !player.playWhenReady) {
                    val trigger = if (!keepAlivePolicy.startupBroadcastDone) {
                        PausedMediaTrigger.STARTUP_QUEUE_READY
                    } else {
                        PausedMediaTrigger.STATE_EVENT
                    }
                    evaluatePausedKeepAlive(trigger)
                }
            }
        }
        serviceScope.launch {
            musicController.isPlaying.collect { playing ->
                val player = musicController.exoPlayer
                cn.partialy.pm.lanlink.LanLinkManager.notifyPlaybackState(
                    status = if (playing) "PLAYING" else "PAUSED",
                    positionMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L,
                    playbackRate = player?.playbackParameters?.speed ?: 1.0f,
                    resetReason = if (playing) "RESUME" else "PAUSE",
                )
            }
        }
        // 活跃播放巡检继续由轻量协程驱动；暂停态保活改由 AlarmManager 独立调度避免后台被 HyperOS 挂起。
        serviceScope.launch {
            while (isActive) {
                delay(HEALTH_CHECK_INTERVAL_MS)
                watchdog.check(musicController.exoPlayer, periodic = true)
            }
        }
        statusBarLyricOverlayController.start()
        bluetoothLyricController.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra(EXTRA_NOTIFICATION_DISMISSED, false) == true) {
            keepAlivePolicy.onUserDismissed()
            cancelPausedKeepAliveAlarm("user_dismissed")
            recordHealth("paused_notification_user_dismissed")
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onUpdateNotificationAsync(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ): ListenableFuture<Void?> {
        if (!startInForegroundRequired && shouldSuppressPausedNotificationUpdate()) {
            return Futures.immediateVoidFuture()
        }
        return super.onUpdateNotificationAsync(session, startInForegroundRequired)
    }

    private fun onAppForeground() {
        keepAlivePolicy.onAppForeground()
        evaluatePausedKeepAlive(PausedMediaTrigger.APP_FOREGROUND)
    }

    private fun shouldSuppressPausedNotificationUpdate(): Boolean {
        val player = musicController.exoPlayer
        val activelyPlaying = player != null && (player.isPlaying || player.playWhenReady)
        if (activelyPlaying) return false
        if (keepAlivePolicy.isDismissedByUser) return true
        // 暂停且当前未显示本应用通知时，若处于宽限期之外且其他应用正在播放音频，避免误抢系统媒体卡片。
        val now = SystemClock.elapsedRealtime()
        if (!isMediaNotificationPosted() && !keepAlivePolicy.isWithinSelfPauseGrace(now) && isOtherMediaActive()) {
            return true
        }
        return false
    }

    private fun evaluatePausedKeepAlive(trigger: PausedMediaTrigger) {
        val player = musicController.exoPlayer
        val isPlaying = player?.isPlaying == true
        val playWhenReady = player?.playWhenReady == true
        val env = PausedMediaEnvironment(
            hasMediaItems = (player?.mediaItemCount ?: 0) > 0,
            isPlaying = isPlaying,
            playWhenReady = playWhenReady,
            isOtherMediaActive = if (isPlaying || playWhenReady) false else isOtherMediaActive(),
            isScreenInteractive = runCatching { powerManager.isInteractive }.getOrDefault(true),
            isBluetoothAudioConnected = isBluetoothAudioOutputConnected(),
            isNotificationPosted = isMediaNotificationPosted(),
            isChannelBlocked = isNotificationChannelBlocked(),
        )
        val now = SystemClock.elapsedRealtime()
        val decision = keepAlivePolicy.evaluate(env, trigger, now)

        val nextDelay = decision.nextCheckDelayMs
        val nextTrigger = decision.nextCheckTrigger
        if (nextDelay != null && nextTrigger != null) {
            schedulePausedKeepAliveAlarm(
                nowElapsedMs = now,
                delayMs = nextDelay,
                trigger = nextTrigger,
            )
        } else {
            cancelPausedKeepAliveAlarm(
                reason = when {
                    !env.hasMediaItems -> "empty_queue"
                    isPlaying || playWhenReady -> "playing"
                    keepAlivePolicy.isDismissedByUser -> "user_dismissed"
                    !env.isScreenInteractive && !env.isBluetoothAudioConnected -> "screen_off"
                    else -> "idle"
                },
            )
        }

        if (decision.shouldBroadcast ||
            trigger in setOf(
                PausedMediaTrigger.PERIODIC_CHECK,
                PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER,
                PausedMediaTrigger.SELF_PAUSE_GRACE_TIMER,
                PausedMediaTrigger.SCREEN_ON,
                PausedMediaTrigger.SCREEN_OFF,
            ) ||
            nextTrigger == PausedMediaTrigger.OTHER_MEDIA_QUIET_TIMER ||
            nextTrigger == PausedMediaTrigger.SELF_PAUSE_GRACE_TIMER
        ) {
            Log.i(
                TAG,
                "keepAlive trigger=$trigger decision=${decision.kind} reason=${decision.reason ?: "-"} " +
                    "nextDelayMs=${nextDelay ?: -1} nextTrigger=${nextTrigger ?: "-"} " +
                    "posted=${env.isNotificationPosted} otherMedia=${env.isOtherMediaActive} " +
                    "screen=${env.isScreenInteractive} bt=${env.isBluetoothAudioConnected} " +
                    "dismissed=${keepAlivePolicy.isDismissedByUser}",
            )
        }

        if (decision.shouldBroadcast) {
            broadcastPausedOriginalMedia(
                reason = decision.reason ?: "paused_media_broadcast",
                resetSession = decision.resetDismissedSession,
            )
        }
    }

    private fun keepAliveAlarmPendingIntent(trigger: PausedMediaTrigger?): PendingIntent {
        val intent = Intent(ACTION_PAUSED_KEEP_ALIVE_ALARM).apply {
            setPackage(packageName)
            if (trigger != null) {
                putExtra(EXTRA_ALARM_TRIGGER, trigger.name)
            }
        }
        return PendingIntent.getBroadcast(
            this,
            KEEP_ALIVE_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun schedulePausedKeepAliveAlarm(
        nowElapsedMs: Long,
        delayMs: Long,
        trigger: PausedMediaTrigger,
    ) {
        val clampedDelay = delayMs.coerceAtLeast(250L)
        val triggerAtElapsedMs = nowElapsedMs + clampedDelay
        if (scheduledAlarmTrigger == trigger &&
            scheduledAlarmAtElapsedMs > 0L &&
            abs(triggerAtElapsedMs - scheduledAlarmAtElapsedMs) < 1_000L
        ) {
            return
        }
        val pi = keepAliveAlarmPendingIntent(trigger)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
        val mode = runCatching {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsedMs,
                    pi,
                )
                "exact_while_idle"
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsedMs,
                    pi,
                )
                "inexact_while_idle"
            }
        }.recoverCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAtElapsedMs,
                pi,
            )
            "fallback_while_idle"
        }.onFailure {
            Log.w(TAG, "Schedule paused keep-alive alarm failed trigger=$trigger delayMs=$clampedDelay", it)
        }.getOrNull() ?: return

        scheduledAlarmAtElapsedMs = triggerAtElapsedMs
        scheduledAlarmTrigger = trigger
        Log.i(TAG, "keepAlive alarm scheduled mode=$mode trigger=$trigger delayMs=$clampedDelay")
    }

    private fun cancelPausedKeepAliveAlarm(reason: String) {
        val hadAlarm = scheduledAlarmTrigger != null || scheduledAlarmAtElapsedMs > 0L
        scheduledAlarmAtElapsedMs = 0L
        scheduledAlarmTrigger = null
        runCatching {
            alarmManager.cancel(keepAliveAlarmPendingIntent(null))
        }.onFailure {
            Log.w(TAG, "Cancel paused keep-alive alarm failed: $reason", it)
        }
        if (hadAlarm) {
            Log.i(TAG, "keepAlive alarm cancelled reason=$reason")
        }
    }

    private fun broadcastPausedOriginalMedia(reason: String, resetSession: Boolean) {
        // 强制撤销歌词覆写，保证暂停保活与启动广播提供的是歌曲原始元数据。
        musicController.restoreOriginalMediaMetadata(forceInvalidate = true)
        val session = musicController.mediaSession ?: return
        val attachedNow = ensureSession()
        if (resetSession || (!attachedNow && session.mediaNotificationControllerInfo == null)) {
            runCatching { removeSession(session) }
                .onFailure { Log.w(TAG, "Rebind media session failed during $reason", it) }
            attachedSession = null
            ensureSession()
        }
        recordHealth(reason)
        runCatching { triggerNotificationUpdate() }
            .onFailure {
                recordHealth("paused_broadcast_failed")
                Log.w(TAG, "Paused media notification broadcast failed: $reason", it)
            }
    }

    private fun registerSystemObservers() {
        val playbackCb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
                hasActiveBlockingAudioConfigs = configs.any { cfg ->
                    PausedMediaKeepAlivePolicy.isBlockingOtherAudioUsage(cfg.audioAttributes.usage)
                }
                val player = musicController.exoPlayer
                if (player != null && !player.isPlaying && !player.playWhenReady) {
                    evaluatePausedKeepAlive(PausedMediaTrigger.STATE_EVENT)
                }
            }
        }
        audioPlaybackCallback = playbackCb
        runCatching {
            audioManager.registerAudioPlaybackCallback(playbackCb, mainHandler)
            hasActiveBlockingAudioConfigs = audioManager.activePlaybackConfigurations.any { cfg ->
                PausedMediaKeepAlivePolicy.isBlockingOtherAudioUsage(cfg.audioAttributes.usage)
            }
        }.onFailure { Log.w(TAG, "Register audio playback callback failed", it) }

        val deviceCb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (!audioDeviceCallbackReady) {
                    audioDeviceCallbackReady = true
                    return
                }
                if (addedDevices.any { it.isSink }) {
                    cn.partialy.pm.lanlink.LanLinkManager.notifyStreamReset("FORMAT_CHANGED")
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (!audioDeviceCallbackReady) return
                if (removedDevices.any { it.isSink }) {
                    cn.partialy.pm.lanlink.LanLinkManager.notifyStreamReset("FORMAT_CHANGED")
                }
            }
        }
        audioDeviceCallback = deviceCb
        audioDeviceCallbackReady = false
        runCatching {
            audioManager.registerAudioDeviceCallback(deviceCb, mainHandler)
        }.onFailure { Log.w(TAG, "Register audio device callback failed", it) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val modeListener = AudioManager.OnModeChangedListener {
                val player = musicController.exoPlayer
                if (player != null && !player.isPlaying && !player.playWhenReady) {
                    evaluatePausedKeepAlive(PausedMediaTrigger.STATE_EVENT)
                }
            }
            audioModeListener = modeListener
            runCatching {
                audioManager.addOnModeChangedListener(Executor { mainHandler.post(it) }, modeListener)
            }.onFailure { Log.w(TAG, "Register audio mode listener failed", it) }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(ACTION_PAUSED_KEEP_ALIVE_ALARM)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                systemEventReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            systemReceiverRegistered = true
        }.onFailure { Log.w(TAG, "Register system event receiver failed", it) }
    }

    private fun unregisterSystemObservers() {
        audioPlaybackCallback?.let { cb ->
            runCatching { audioManager.unregisterAudioPlaybackCallback(cb) }
        }
        audioPlaybackCallback = null

        audioDeviceCallback?.let { cb ->
            runCatching { audioManager.unregisterAudioDeviceCallback(cb) }
        }
        audioDeviceCallback = null
        audioDeviceCallbackReady = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioModeListener?.let { listener ->
                runCatching { audioManager.removeOnModeChangedListener(listener) }
            }
        }
        audioModeListener = null

        if (systemReceiverRegistered) {
            runCatching { unregisterReceiver(systemEventReceiver) }
            systemReceiverRegistered = false
        }
    }

    private fun isOtherMediaActive(): Boolean {
        if (musicController.isVoiceTakeoverActive) return true
        if (runCatching { PausedMediaKeepAlivePolicy.isCallAudioMode(audioManager.mode) }.getOrDefault(false)) {
            return true
        }
        if (runCatching { audioManager.isMusicActive }.getOrDefault(false)) {
            return true
        }
        return hasActiveBlockingAudioConfigs
    }

    private fun isBluetoothAudioOutputConnected(): Boolean = runCatching {
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_HEARING_AID -> true
                else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            device.type == AudioDeviceInfo.TYPE_BLE_BROADCAST)
                    )
            }
        }
    }.getOrDefault(false)

    private fun isMediaNotificationPosted(): Boolean = runCatching {
        getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == NOTIFICATION_ID }
    }.getOrDefault(false)

    private fun isNotificationChannelBlocked(): Boolean = runCatching {
        getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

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

    private fun refreshMediaNotification(allowControllerRebind: Boolean) {
        runCatching {
            val session = musicController.mediaSession ?: return
            // 已注册但内部通知控制器断开时，仅在真实播放的限频恢复中重建服务侧绑定。
            if (allowControllerRebind && sessions.contains(session) && session.mediaNotificationControllerInfo == null) {
                recordHealth("notification_controller_missing")
                removeSession(session)
                attachedSession = null
                ensureSession()
            }
            triggerNotificationUpdate()
        }.onFailure {
            recordHealth("notification_refresh_failed")
            Log.w(TAG, "Media notification update failed", it)
        }
    }

    private fun observePlayer() {
        val player = musicController.exoPlayer
        if (observedPlayer !== player) {
            observedPlayer?.removeListener(playerListener)
            observedPlayer = player
            player?.addListener(playerListener)
        }
        keepAlivePolicy.onMediaItemChanged(player?.currentMediaItem?.mediaId)
        watchdog.check(player, periodic = false)
        val trigger = if (!keepAlivePolicy.startupBroadcastDone && (player?.mediaItemCount ?: 0) > 0) {
            PausedMediaTrigger.STARTUP_QUEUE_READY
        } else {
            PausedMediaTrigger.STATE_EVENT
        }
        evaluatePausedKeepAlive(trigger)
    }

    private fun recordHealth(action: String) {
        val player = musicController.exoPlayer
        val manager = getSystemService(NotificationManager::class.java)
        val posted = isMediaNotificationPosted()
        val pwr = player?.playWhenReady == true
        val playing = player?.isPlaying == true
        val state = player?.playbackState ?: Player.STATE_IDLE
        Log.i(
            TAG,
            "health action=$action pwr=$pwr playing=$playing state=$state fg=$isPlaybackOngoing " +
                "posted=$posted dismissed=${keepAlivePolicy.isDismissedByUser} " +
                "waitingQuiet=${keepAlivePolicy.isWaitingOtherMediaQuiet}",
        )
        diagnostics.record(PlaybackDiagnosticEvent(
            eventType = PlaybackDiagnosticEventType.SESSION_HEALTH,
            action = action,
            snapshot = PlaybackPlayerSnapshot(
                playWhenReady = pwr,
                isPlaying = playing,
                playbackState = state,
                suppressionReason = player?.playbackSuppressionReason ?: Player.PLAYBACK_SUPPRESSION_REASON_NONE,
            ),
            details = mapOf(
                "notification_permission" to (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED).toString(),
                "notifications_enabled" to manager.areNotificationsEnabled().toString(),
                "channel_importance" to (manager.getNotificationChannel(CHANNEL_ID)?.importance ?: -1).toString(),
                "foreground" to isPlaybackOngoing.toString(),
                "notification_posted" to posted.toString(),
                "notification_controller" to (attachedSession?.mediaNotificationControllerInfo != null).toString(),
                "session_registered" to (attachedSession?.let { sessions.contains(it) } == true).toString(),
                "paused_user_dismissed" to keepAlivePolicy.isDismissedByUser.toString(),
                "other_media_waiting_quiet" to keepAlivePolicy.isWaitingOtherMediaQuiet.toString(),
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
        clearListener()
        cancelPausedKeepAliveAlarm("service_destroyed")
        unregisterSystemObservers()
        serviceScope.cancel()
        observedPlayer?.removeListener(playerListener)
        observedPlayer = null
        serviceCoordinator.onServiceDestroyed(this)
        // 副设备同步播放或主机独立校准期间 MusicService 可能因本地 ExoPlayer 暂停而被系统回收，
        // 绝不能在此误调用 LanLinkManager.stopAll() 切断局域网联动；生命周期由 LanLinkForegroundService 独立管理。
        cn.partialy.pm.lanlink.LanLinkManager.onPauseLocalPlayback = null
        bluetoothLyricController.stop()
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
        const val KEEP_ALIVE_ALARM_REQUEST_CODE = 29_013
        const val ACTION_PAUSED_KEEP_ALIVE_ALARM = "cn.partialy.pm.action.PAUSED_MEDIA_KEEP_ALIVE_ALARM"
        const val EXTRA_ALARM_TRIGGER = "extra_alarm_trigger"
        const val EXTRA_NOTIFICATION_DISMISSED = "androidx.media3.session.NOTIFICATION_DISMISSED_EVENT_KEY"
    }
}
