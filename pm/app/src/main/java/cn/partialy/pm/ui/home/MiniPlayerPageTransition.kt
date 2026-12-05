package cn.partialy.pm.ui.home

import android.animation.ValueAnimator
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.view.OneShotPreDrawListener
import cn.partialy.pm.activity.base.BaseActivity
import java.lang.ref.WeakReference

/** 只串联同一任务内通过播放器页面入口前进和返回的两张卡片。 */
internal class MiniPlayerPageTransition(
    private val activity: BaseActivity,
    private val card: View,
    private val pageId: String,
    restored: Boolean,
) {
    private enum class Phase { IDLE, WAITING, ENTERING, EXITING, EXITED }

    private val restingY = card.translationY
    private var phase = Phase.IDLE
    private var resumed = false
    private var windowEntered = false
    private var returningTo: WeakReference<MiniPlayerPageTransition>? = null
    private var returningFromPage: String? = null
    private var returnWindowReadyAt = 0L
    private var motion: ValueAnimator? = null
    private var entryDraw: OneShotPreDrawListener? = null
    private val checkEntry = Runnable { enterWhenReady() }
    private val restoreIfCallbackMissing = Runnable {
        if (phase == Phase.WAITING) {
            if (returningFromPage != null) onWindowEntered() else reset()
        }
    }

    init {
        hosts[pageId] = WeakReference(this)
        if (!restored && activity.intent.getBooleanExtra(EXTRA_ANIMATE_ENTRY, false) &&
            previousHost() != null && ValueAnimator.areAnimatorsEnabled()
        ) {
            prepareEntry()
        }
    }

    val acceptsClicks: Boolean get() = phase == Phase.IDLE

    fun start(intent: Intent, launch: () -> Unit) {
        if (isLeavingForeground()) return
        if (!canExit()) {
            launch()
            return
        }
        intent.putExtra(EXTRA_PREVIOUS_PAGE, pageId)
        if (ValueAnimator.areAnimatorsEnabled()) {
            intent.putExtra(EXTRA_ANIMATE_ENTRY, true)
            exit(launch)
        } else {
            launch()
        }
    }

    fun finish(close: () -> Unit): Boolean {
        if (isLeavingForeground()) return true
        val previous = previousHost() ?: return false
        if (!canExit() || !ValueAnimator.areAnimatorsEnabled()) return false
        exit {
            previous.prepareEntry(returningFrom = pageId)
            returningTo = WeakReference(previous)
            try {
                close()
            } finally {
                if (!activity.isFinishing) {
                    returningTo = null
                    previous.reset()
                    reset()
                }
            }
        }
        return true
    }

    fun onResumed() {
        resumed = true
        if (phase == Phase.EXITING || phase == Phase.EXITED) reset()
        if (phase != Phase.WAITING) return
        val windowScale = windowAnimationScale()
        if (windowScale == 0f) windowEntered = true
        val callbackTimeout = if (returningFromPage != null) {
            (RETURN_WINDOW_DURATION_MS * windowScale).toLong() + 100L
        } else {
            (1_000 * windowScale.coerceAtLeast(1f)).toLong()
        }
        card.postDelayed(restoreIfCallbackMissing, callbackTimeout)
        enterWhenReady()
    }

    fun onWindowEntered() {
        if (phase != Phase.WAITING) return
        windowEntered = true
        enterWhenReady()
    }

    fun onPaused() {
        resumed = false
        if (phase != Phase.EXITING && phase != Phase.EXITED) reset()
    }

    fun release() {
        returningTo?.get()?.let { previous ->
            if (previous.returningFromPage == pageId) previous.onWindowEntered()
        }
        returningTo = null
        reset()
        if (hosts[pageId]?.get() === this) hosts.remove(pageId)
    }

    private fun previousHost(): MiniPlayerPageTransition? =
        activity.intent.getStringExtra(EXTRA_PREVIOUS_PAGE)?.let { hosts[it]?.get() }?.takeIf {
            it !== this && it.activity.taskId == activity.taskId &&
                !it.activity.isFinishing && !it.activity.isDestroyed
        }

    private fun canExit(): Boolean = resumed && !activity.isFinishing && card.isShown &&
        card.isAttachedToWindow && card.height > 0

    private fun isLeavingForeground(): Boolean = resumed && (phase == Phase.EXITING || phase == Phase.EXITED)

    private fun prepareEntry(returningFrom: String? = null) {
        reset()
        phase = Phase.WAITING
        windowEntered = false
        returningFromPage = returningFrom
        if (returningFrom != null) {
            val scale = windowAnimationScale()
            // 部分系统返回时只结束旧 Activity，不通知恢复的 Activity 入场完成。
            if (scale > 0f) returnWindowReadyAt =
                SystemClock.uptimeMillis() + (RETURN_WINDOW_DURATION_MS * scale).toLong() + 32L
        }
        card.visibility = View.INVISIBLE
    }

    private fun windowAnimationScale(): Float = Settings.Global.getFloat(
        activity.contentResolver,
        Settings.Global.TRANSITION_ANIMATION_SCALE,
        1f,
    )

    private fun enterWhenReady() {
        if (!resumed || !windowEntered || entryDraw != null) return
        card.removeCallbacks(checkEntry)
        val delay = returnWindowReadyAt - SystemClock.uptimeMillis()
        if (delay > 0L) {
            card.postDelayed(checkEntry, delay)
            return
        }
        entryDraw = OneShotPreDrawListener.add(card) {
            entryDraw = null
            if (phase != Phase.WAITING || !resumed) return@add
            card.removeCallbacks(restoreIfCallbackMissing)
            if (!ValueAnimator.areAnimatorsEnabled() || (card.parent as? View)?.isShown != true) {
                reset()
                return@add
            }
            phase = Phase.ENTERING
            card.translationY = offscreenY()
            card.alpha = 1f
            card.visibility = View.VISIBLE
            animateTo(restingY, 1f, 500L, enterCurve, ::reset)
        }
        // 播放暂停时封面不会驱动绘制，主动请求一帧来执行预绘制回调。
        activity.window.decorView.postInvalidateOnAnimation()
    }

    private fun exit(action: () -> Unit) {
        phase = Phase.EXITING
        animateTo(offscreenY(), 0f, 170L, exitCurve) {
            phase = Phase.EXITED
            card.visibility = View.INVISIBLE
        }
        try {
            action()
        } catch (error: RuntimeException) {
            reset()
            throw error
        }
    }

    private fun offscreenY(): Float {
        val position = IntArray(2)
        val decor = activity.window.decorView
        decor.getLocationInWindow(position)
        val bottom = position[1] + decor.height
        card.getLocationInWindow(position)
        return card.translationY + (bottom - position[1]).coerceAtLeast(card.height) + card.elevation
    }

    private fun animateTo(
        targetY: Float,
        targetAlpha: Float,
        timeMs: Long,
        curve: PathInterpolator,
        onEnd: () -> Unit,
    ) {
        cancelMotion()
        val fromY = card.translationY
        val fromAlpha = card.alpha
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = timeMs
            interpolator = curve
            addUpdateListener {
                val fraction = it.animatedFraction
                card.translationY = fromY + (targetY - fromY) * fraction
                card.alpha = fromAlpha + (targetAlpha - fromAlpha) * fraction.coerceIn(0f, 1f)
            }
            doOnEnd {
                if (motion === it) {
                    motion = null
                    onEnd()
                }
            }
        }
        motion = animator
        animator.start()
    }

    private fun cancelMotion() {
        val active = motion
        motion = null
        active?.cancel()
    }

    private fun reset() {
        if (phase == Phase.IDLE) return
        phase = Phase.IDLE
        cancelMotion()
        entryDraw?.removeListener()
        entryDraw = null
        card.removeCallbacks(checkEntry)
        card.removeCallbacks(restoreIfCallbackMissing)
        returningFromPage = null
        returnWindowReadyAt = 0L
        card.translationY = restingY
        card.alpha = 1f
        card.visibility = View.VISIBLE
    }

    private companion object {
        const val EXTRA_PREVIOUS_PAGE = "cn.partialy.pm.extra.MINI_PLAYER_PREVIOUS_PAGE"
        const val EXTRA_ANIMATE_ENTRY = "cn.partialy.pm.extra.MINI_PLAYER_ANIMATE_ENTRY"
        const val RETURN_WINDOW_DURATION_MS = 400L // slide_to_right.xml
        val hosts = mutableMapOf<String, WeakReference<MiniPlayerPageTransition>>()
        val exitCurve = PathInterpolator(0.4f, 0f, 1f, 1f)
        val enterCurve = PathInterpolator(0.22f, 0.73f, 0.3f, 1.14f)
    }
}
