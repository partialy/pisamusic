package cn.partialy.pm.player

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import cn.partialy.pm.service.MusicService
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEvent
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEventType
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticRecorder
import cn.partialy.pm.player.diagnostic.PlaybackPlayerSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** 只协调服务生命周期与前后台信号，不持有 Player 或 Activity。所有状态在主线程更新。 */
@Singleton
class PlaybackServiceCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val diagnostics: PlaybackDiagnosticRecorder,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var runningToken: Any? = null
    private var onForegroundCallback: (() -> Unit)? = null
    private var lastStartAt = -START_RETRY_MS

    fun ensureStarted(reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { ensureStarted(reason) }
            return
        }
        if (runningToken != null) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastStartAt < START_RETRY_MS) return
        lastStartAt = now
        // 仅响应真实播放或界面进入事件；后台受限时不强行启动 FGS。
        runCatching { context.startService(Intent(context, MusicService::class.java)) }
            .onSuccess { record("start_requested", reason) }
            .onFailure {
                Log.w(TAG, "Media service start rejected: $reason", it)
                record("start_failed", it.javaClass.simpleName)
            }
    }

    /** App 首次启动或从后台切回前台时通知运行中的媒体服务复位手划抑制并补检媒体广播。 */
    fun notifyAppForeground() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { notifyAppForeground() }
            return
        }
        onForegroundCallback?.invoke()
    }

    internal fun onServiceStarted(token: Any, onForeground: (() -> Unit)? = null) {
        runningToken = token
        onForegroundCallback = onForeground
        record("started")
    }

    internal fun onServiceDestroyed(token: Any) {
        if (runningToken !== token) return
        runningToken = null
        onForegroundCallback = null
        lastStartAt = -START_RETRY_MS
        record("destroyed")
    }

    private fun record(action: String, reason: String = "") {
        diagnostics.record(PlaybackDiagnosticEvent(
            eventType = PlaybackDiagnosticEventType.SERVICE_LIFECYCLE,
            action = action,
            reason = reason,
            snapshot = PlaybackPlayerSnapshot(),
        ))
    }

    private companion object {
        const val TAG = "PlaybackService"
        const val START_RETRY_MS = 5_000L
    }
}
