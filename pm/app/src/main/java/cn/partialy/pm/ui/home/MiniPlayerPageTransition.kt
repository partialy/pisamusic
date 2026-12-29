package cn.partialy.pm.ui.home

import android.animation.ValueAnimator
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.view.OneShotPreDrawListener
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import java.lang.ref.WeakReference

/** 只串联同一任务内通过播放器页面入口前进和返回的两张卡片。 */
internal class MiniPlayerPageTransition(
    private val activity: BaseActivity,
    private val card: View,
    private val pageId: String,
    restored: Boolean,
    private val companionsProvider: () -> List<CompanionTarget> = { emptyList() },
    private val bounceOnEnter: Boolean = true,
    private val cardRestingYProvider: () -> Float = { card.translationY },
    private val cardVisibleProvider: () -> Boolean = { true },
) {
    internal data class CompanionTarget(
        val view: View,
        val direction: Direction,
        // 布局静止坐标，不允许从正在执行的动画帧反推。
        val restingY: Float = 0f,
    ) {
        enum class Direction { DOWN, UP }
    }

    private data class TrackedCompanion(
        val view: View,
        val direction: CompanionTarget.Direction,
        val restingY: Float,
    )

    internal enum class Phase {
        IDLE, WAITING, ENTERING, EXITING, EXITED;

        fun prepareNavigation(resumed: Boolean, settleEntry: () -> Unit): Boolean {
            if (resumed && (this == EXITING || this == EXITED)) return false
            if (this == WAITING || this == ENTERING) settleEntry()
            return true
        }
    }

    private fun currentCardRestingY(): Float = cardRestingYProvider()
    private val cardGlassView: PmFeatheredGlassView? by lazy(LazyThreadSafetyMode.NONE) {
        card.findViewById(R.id.miniPlayerGlassView)
    }
    private var activeCompanions: List<TrackedCompanion> = emptyList()
    private var cardIncludedInTransition: Boolean = true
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

    private val disabledOnTablet: Boolean
        get() = PmAdaptiveMetrics.shouldDisablePageChromeTransition(PmAdaptiveMetrics.isTablet(activity))

    init {
        hosts[pageId] = WeakReference(this)
        if (!disabledOnTablet && !restored && activity.intent.getBooleanExtra(EXTRA_ANIMATE_ENTRY, false) &&
            previousHost() != null && ValueAnimator.areAnimatorsEnabled()
        ) {
            prepareEntry()
        }
    }

    val acceptsClicks: Boolean get() = phase == Phase.IDLE
    val isTransitionActive: Boolean get() = phase != Phase.IDLE

    // 允许用户在入场过程中继续导航，但必须先完整结束旧入场，再捕获新转场。
    fun prepareNavigation(): Boolean = phase.prepareNavigation(resumed, ::reset)

    fun start(intent: Intent, launch: () -> Unit) {
        if (disabledOnTablet) {
            reset()
            launch()
            return
        }
        if (!prepareNavigation()) return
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
        if (disabledOnTablet) {
            reset()
            return false
        }
        if (!prepareNavigation()) return true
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
        if (disabledOnTablet) {
            reset()
            restoreIdleCompanions()
            return
        }
        if (phase == Phase.EXITING || phase == Phase.EXITED) reset()
        if (phase == Phase.IDLE) restoreIdleCompanions()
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

    private fun canExit(): Boolean = resumed && !activity.isFinishing &&
        (
            (cardVisibleProvider() && card.isShown && card.isAttachedToWindow && card.height > 0) ||
                companionsProvider().any { it.view.visibility == View.VISIBLE && it.view.isAttachedToWindow && it.view.height > 0 }
        )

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
        activeCompanions = captureActiveCompanions()
        cardIncludedInTransition = cardVisibleProvider()
        if (cardIncludedInTransition) {
            card.visibility = View.INVISIBLE
        }
        activeCompanions.forEach { it.view.visibility = View.INVISIBLE }
    }

    private fun windowAnimationScale(): Float = Settings.Global.getFloat(
        activity.contentResolver,
        Settings.Global.TRANSITION_ANIMATION_SCALE,
        1f,
    )

    private fun enterWhenReady() {
        if (phase != Phase.WAITING || !resumed || !windowEntered || entryDraw != null) return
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
            val bottomDelta = bottomOffscreenDelta()
            val topDelta = topOffscreenDelta()
            val restingY = currentCardRestingY()
            if (cardIncludedInTransition) {
                card.translationY = restingY + bottomDelta
                card.alpha = 1f
                card.visibility = View.VISIBLE
                cardGlassView?.let { glass ->
                    glass.samplingTranslationYOffset = card.translationY - restingY
                    glass.notifyBackdropChanged()
                }
            }
            activeCompanions.forEach { companion ->
                companion.view.translationY = when (companion.direction) {
                    CompanionTarget.Direction.DOWN -> companion.restingY + bottomDelta
                    CompanionTarget.Direction.UP -> companion.restingY - topDelta
                }
                companion.view.alpha = 1f
                companion.view.visibility = View.VISIBLE
                (companion.view as? PmFeatheredGlassView)?.notifyBackdropChanged()
                (companion.view as? PmFloatingBottomNavView)?.let { floating ->
                    floating.setSamplingTranslationYOffset(
                        if (floating.usesLiveMotionBackdrop()) {
                            0f
                        } else {
                            companion.view.translationY - companion.restingY
                        },
                    )
                    floating.notifyBackdropChanged()
                }
            }
            animateGroup(
                cardTargetY = restingY,
                companionTargetY = { it.restingY },
                targetAlpha = 1f,
                liveMotionBackdrop = true,
                timeMs = 500L,
                curve = if (bounceOnEnter) enterBounceCurve else enterSmoothCurve,
                onEnd = ::reset,
            )
        }
        // 播放暂停时封面不会驱动绘制，主动请求一帧来执行预绘制回调。
        activity.window.decorView.postInvalidateOnAnimation()
    }

    private fun exit(action: () -> Unit) {
        phase = Phase.EXITING
        activeCompanions = captureActiveCompanions()
        cardIncludedInTransition = cardVisibleProvider() && card.visibility == View.VISIBLE
        val bottomDelta = bottomOffscreenDelta()
        val topDelta = topOffscreenDelta()
        val restingY = currentCardRestingY()
        animateGroup(
            cardTargetY = restingY + bottomDelta,
            companionTargetY = { companion ->
                when (companion.direction) {
                    CompanionTarget.Direction.DOWN -> companion.restingY + bottomDelta
                    CompanionTarget.Direction.UP -> companion.restingY - topDelta
                }
            },
            targetAlpha = 1f,
            liveMotionBackdrop = false,
            timeMs = 170L,
            curve = exitCurve,
        ) {
            phase = Phase.EXITED
            if (cardIncludedInTransition) {
                card.visibility = View.INVISIBLE
            }
            activeCompanions.forEach { it.view.visibility = View.INVISIBLE }
        }
        try {
            action()
        } catch (error: RuntimeException) {
            reset()
            throw error
        }
    }

    private fun captureActiveCompanions(): List<TrackedCompanion> {
        val seen = LinkedHashSet<View>()
        val result = mutableListOf<TrackedCompanion>()
        companionsProvider().forEach { target ->
            val v = target.view
            if (v !== card &&
                v.visibility == View.VISIBLE &&
                v.isAttachedToWindow &&
                v.height > 0 &&
                seen.add(v)
            ) {
                result.add(TrackedCompanion(v, target.direction, target.restingY))
            }
        }
        return result
    }

    private fun bottomOffscreenDelta(): Float {
        val position = IntArray(2)
        val decor = activity.window.decorView
        decor.getLocationInWindow(position)
        val decorBottom = position[1] + decor.height

        fun restingTop(view: View, viewRestingY: Float): Float {
            view.getLocationInWindow(position)
            return position[1] - (view.translationY - viewRestingY)
        }

        var minTop = if (cardIncludedInTransition && card.height > 0) {
            restingTop(card, currentCardRestingY())
        } else {
            decorBottom.toFloat()
        }
        var maxHeight = if (cardIncludedInTransition) card.height else 0
        activeCompanions.forEach { companion ->
            if (companion.direction == CompanionTarget.Direction.DOWN) {
                minTop = minOf(minTop, restingTop(companion.view, companion.restingY))
                maxHeight = maxOf(maxHeight, companion.view.height)
            }
        }
        return (decorBottom - minTop).coerceAtLeast(maxHeight.toFloat()) +
            maxOf(card.elevation * 3f, 24f * activity.resources.displayMetrics.density)
    }

    private fun topOffscreenDelta(): Float {
        val topCompanions = activeCompanions.filter { it.direction == CompanionTarget.Direction.UP }
        if (topCompanions.isEmpty()) return 0f
        val position = IntArray(2)
        val decor = activity.window.decorView
        decor.getLocationInWindow(position)
        val decorTop = position[1].toFloat()

        var maxBottom = Float.NEGATIVE_INFINITY
        var maxHeight = 0
        topCompanions.forEach { companion ->
            companion.view.getLocationInWindow(position)
            val restingTop = position[1] - (companion.view.translationY - companion.restingY)
            maxBottom = maxOf(maxBottom, restingTop + companion.view.height)
            maxHeight = maxOf(maxHeight, companion.view.height)
        }
        return (maxBottom - decorTop).coerceAtLeast(maxHeight.toFloat()) +
            24f * activity.resources.displayMetrics.density
    }

    private fun animateGroup(
        cardTargetY: Float,
        companionTargetY: (TrackedCompanion) -> Float,
        targetAlpha: Float,
        liveMotionBackdrop: Boolean,
        timeMs: Long,
        curve: PathInterpolator,
        onEnd: () -> Unit,
    ) {
        cancelMotion()
        val restingY = currentCardRestingY()
        val fromCardY = card.translationY
        val fromCardAlpha = card.alpha
        val companionStarts = activeCompanions.map { companion ->
            Triple(companion, companion.view.translationY, companionTargetY(companion))
        }
        val companionAlphas = activeCompanions.map { it.view.alpha }
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = timeMs
            interpolator = curve
            addUpdateListener {
                val fraction = it.animatedFraction
                val clamped = fraction.coerceIn(0f, 1f)
                if (cardIncludedInTransition) {
                    card.translationY = fromCardY + (cardTargetY - fromCardY) * fraction
                    card.alpha = fromCardAlpha + (targetAlpha - fromCardAlpha) * clamped
                    cardGlassView?.samplingTranslationYOffset = card.translationY - restingY
                }
                companionStarts.forEachIndexed { index, (companion, fromY, toY) ->
                    companion.view.translationY = fromY + (toY - fromY) * fraction
                    val startAlpha = companionAlphas[index]
                    companion.view.alpha = startAlpha + (targetAlpha - startAlpha) * clamped
                    (companion.view as? PmFloatingBottomNavView)?.let { floating ->
                        if (liveMotionBackdrop && floating.usesLiveMotionBackdrop()) {
                            floating.setSamplingTranslationYOffset(0f)
                            if (companion.view.alpha > 0.01f) {
                                floating.notifyBackdropChanged()
                            }
                        } else {
                            floating.setSamplingTranslationYOffset(
                                companion.view.translationY - companion.restingY,
                            )
                        }
                    }
                }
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
        if (cardVisibleProvider()) {
            card.translationY = currentCardRestingY()
            card.alpha = 1f
            card.visibility = View.VISIBLE
            cardGlassView?.let { glass ->
                glass.samplingTranslationYOffset = 0f
                glass.notifyBackdropChanged()
            }
        } else {
            cardGlassView?.samplingTranslationYOffset = 0f
        }
        activeCompanions.forEach { companion ->
            val v = companion.view
            // 即使旧页面暂时离屏也清理动画属性；不恢复业务主动 GONE 的视图。
            v.translationY = companion.restingY
            v.alpha = 1f
            if (v.visibility == View.INVISIBLE) v.visibility = View.VISIBLE
            (v as? PmFeatheredGlassView)?.notifyBackdropChanged()
            (v as? PmFloatingBottomNavView)?.let { floating ->
                floating.setSamplingTranslationYOffset(0f)
                floating.notifyBackdropChanged()
            }
        }
        activeCompanions = emptyList()
    }

    private fun restoreIdleCompanions() {
        companionsProvider().forEach { target ->
            val view = target.view
            if (view.visibility == View.VISIBLE &&
                (view.translationY != target.restingY || view.alpha != 1f)
            ) {
                view.translationY = target.restingY
                view.alpha = 1f
                (view as? PmFeatheredGlassView)?.notifyBackdropChanged()
                (view as? PmFloatingBottomNavView)?.let { floating ->
                    floating.setSamplingTranslationYOffset(0f)
                    floating.notifyBackdropChanged()
                }
            }
        }
    }

    private companion object {
        const val EXTRA_PREVIOUS_PAGE = "cn.partialy.pm.extra.MINI_PLAYER_PREVIOUS_PAGE"
        const val EXTRA_ANIMATE_ENTRY = "cn.partialy.pm.extra.MINI_PLAYER_ANIMATE_ENTRY"
        const val RETURN_WINDOW_DURATION_MS = 400L // slide_to_right.xml
        val hosts = mutableMapOf<String, WeakReference<MiniPlayerPageTransition>>()
        val exitCurve = PathInterpolator(0.4f, 0f, 1f, 1f)
        val enterSmoothCurve = PathInterpolator(0.22f, 1f, 0.36f, 1f)
        val enterBounceCurve = PathInterpolator(0.22f, 0.78f, 0.28f, 1.26f)
    }
}
