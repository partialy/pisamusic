package cn.partialy.pm.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.statusbarlyric.StatusBarLyricOverlayController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 前台媒体服务：只负责托管 MediaSession、发布系统媒体通知和状态栏歌词。
 *
 * 会话仍由 PlayerEngine 持有，这里通过 addSession 交给 MediaSessionService 托管。
 * 通知、封面、上一首和下一首都由 Media3 默认媒体通知按会话与 Player 状态生成，
 * 不再手写 PlayerNotificationManager，也不再自行 startForeground。
 */
@AndroidEntryPoint
@UnstableApi
class MusicService : MediaSessionService() {

    @Inject
    lateinit var musicController: MusicController

    @Inject
    lateinit var statusBarLyricOverlayController: StatusBarLyricOverlayController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var attachedSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId(CHANNEL_ID)
                .setChannelName(R.string.app_name)
                .build()
                .apply { setSmallIcon(R.drawable.ic_pm_icon) }
        )
        musicController.mediaSession?.let(::attachSession)
        serviceScope.launch {
            // 音频渲染器策略切换会重建播放器与会话，这里同步替换被托管的会话
            musicController.playerEvents.collect {
                musicController.mediaSession?.let(::attachSession)
            }
        }
        statusBarLyricOverlayController.start()
    }

    /** 把 PlayerEngine 当前会话交给 Service 托管，并补上系统媒体卡片的启动意图 */
    private fun attachSession(session: MediaSession) {
        if (attachedSession === session) {
            session.setSessionActivity(createPlayerPendingIntent())
            return
        }
        attachedSession?.let { previous ->
            // 旧会话已被 PlayerEngine 释放，这里仍需按 id 从 Service 侧摘除，避免占用会话 id
            runCatching { removeSession(previous) }
                .onFailure { Log.w(TAG, "Remove previous media session failed", it) }
        }
        attachedSession = session
        addSession(session)
        // 媒体通知控制器接入后才能把启动意图同步到平台会话，必须在 addSession 之后设置
        session.setSessionActivity(createPlayerPendingIntent())
    }

    private fun createPlayerPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            this,
            0,
            PlayerActivity.createLaunchIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** 通知渠道沿用原 id，避免重置用户已调整的通知开关 */
    private fun createNotificationChannel() {
        val name = getString(R.string.app_name)
        val descriptionText = getString(R.string.notification_channel_named_description, name)
        val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_LOW).apply {
            description = descriptionText
        }
        val notificationManager: NotificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        statusBarLyricOverlayController.stop()
        attachedSession?.let { session -> runCatching { removeSession(session) } }
        attachedSession = null
        super.onDestroy()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return musicController.mediaSession
    }

    private companion object {
        private const val TAG = "MusicService"
        private const val NOTIFICATION_ID = 13
        private const val CHANNEL_ID = "music_channel"
    }
}
