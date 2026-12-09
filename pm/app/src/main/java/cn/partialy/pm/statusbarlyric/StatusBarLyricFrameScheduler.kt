package cn.partialy.pm.statusbarlyric

import android.view.Choreographer
import android.view.View
import cn.partialy.pm.ui.player.lyricstyle.LyricFrameRateLimiter

/** 单一帧回调；静止时由时间边界或外部事件唤醒。 */
internal class StatusBarLyricFrameScheduler(private val view: View) {
    private val choreographer = Choreographer.getInstance()
    private val limiter = LyricFrameRateLimiter(30)
    private var posted = false
    private var active = false
    private val wake = Runnable { request() }
    private val callback = Choreographer.FrameCallback { time ->
        posted = false
        if (active && view.isAttachedToWindow) {
            if (limiter.shouldDrawNanos(time)) view.invalidate() else request()
        }
    }

    fun setFps(fps: Int) { limiter.setTargetFps(fps) }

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
        view.removeCallbacks(wake)
        if (!active) return
        if (continuous) request() else if (nextDelayMs != null) {
            view.postDelayed(wake, nextDelayMs.coerceAtLeast(1L))
        }
    }

    fun cancel() {
        if (posted) choreographer.removeFrameCallback(callback)
        posted = false
        view.removeCallbacks(wake)
        limiter.reset()
    }
}
