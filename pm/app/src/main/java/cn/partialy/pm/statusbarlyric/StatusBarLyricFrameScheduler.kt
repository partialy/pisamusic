package cn.partialy.pm.statusbarlyric

import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import cn.partialy.pm.ui.player.lyricstyle.LyricFrameRateLimiter
import kotlin.math.abs

/** 单一帧回调；静止时由时间边界或外部事件唤醒，统一提供 VSync 单调时基。 */
internal class StatusBarLyricFrameScheduler(private val view: View) {
    private val choreographer = Choreographer.getInstance()
    private val limiter = LyricFrameRateLimiter(StatusBarLyricEffectConfigRepository.DEFAULT_FPS)
    private var posted = false
    private var active = false
    private var pendingFrameTimeNanos = 0L
    private var wakeDueUptimeMs = 0L
    private val wake = Runnable {
        wakeDueUptimeMs = 0L
        request()
    }
    private val callback = Choreographer.FrameCallback { time ->
        posted = false
        if (active && view.isAttachedToWindow) {
            if (limiter.shouldDrawNanos(time)) {
                pendingFrameTimeNanos = time
                view.invalidate()
            } else {
                request()
            }
        }
    }

    fun setFps(fps: Int) { limiter.setTargetFps(fps) }

    /** 消费最近一次 VSync 放行时间（毫秒）；无挂起帧时回退同源 nanoTime。 */
    fun consumeFrameTimeMs(): Long {
        val nanos = pendingFrameTimeNanos
        pendingFrameTimeNanos = 0L
        return (if (nanos > 0L) nanos else System.nanoTime()) / 1_000_000L
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        if (!value) cancel() else { limiter.reset(); request() }
    }

    fun request() {
        if (!active || !view.isAttachedToWindow || posted) return
        posted = true
        choreographer.postFrameCallback(callback)
    }

    fun afterDraw(continuous: Boolean, nextDelayMs: Long? = null) {
        if (!active) {
            view.removeCallbacks(wake)
            wakeDueUptimeMs = 0L
            return
        }
        if (continuous) {
            view.removeCallbacks(wake)
            wakeDueUptimeMs = 0L
            request()
            return
        }
        if (nextDelayMs == null) {
            view.removeCallbacks(wake)
            wakeDueUptimeMs = 0L
            return
        }
        val safeDelay = nextDelayMs.coerceAtLeast(1L)
        val nowUptime = SystemClock.uptimeMillis()
        val targetDue = nowUptime + safeDelay
        // 避免 160ms 进度心跳反复取消并重排几乎相同的唤醒时间
        if (wakeDueUptimeMs > nowUptime && abs(wakeDueUptimeMs - targetDue) <= WAKE_COALESCE_TOLERANCE_MS) {
            return
        }
        view.removeCallbacks(wake)
        wakeDueUptimeMs = targetDue
        view.postDelayed(wake, safeDelay)
    }

    fun cancel() {
        if (posted) choreographer.removeFrameCallback(callback)
        posted = false
        pendingFrameTimeNanos = 0L
        view.removeCallbacks(wake)
        wakeDueUptimeMs = 0L
        limiter.reset()
    }

    private companion object {
        const val WAKE_COALESCE_TOLERANCE_MS = 16L
    }
}
