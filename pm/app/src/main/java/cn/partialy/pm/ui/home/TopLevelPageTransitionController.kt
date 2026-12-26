package cn.partialy.pm.ui.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import androidx.core.view.OneShotPreDrawListener
import cn.partialy.pm.activity.MainTopLevelDestination
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 顶层页面过渡策略（纯 Kotlin，可单测）：
 * - HOME / DISCOVER / MINE 互切使用 320ms 横向推入推出；
 * - 进出 ROAM 随听使用 460ms / 440ms 暗幕纵深缩放转场。
 */
internal object TopLevelPageTransitionPolicy {
    const val DURATION_MS: Long = 320L
    const val MIN_DURATION_MS: Long = 160L

    const val ROAM_ENTER_DURATION_MS: Long = 460L
    const val ROAM_EXIT_DURATION_MS: Long = 440L
    const val ROAM_MIN_DURATION_MS: Long = 180L
    const val ROAM_HOST_MIN_SCALE: Float = 0.955f
    const val ROAM_HOST_MIN_ALPHA: Float = 0.12f
    const val ROAM_LAYER_START_SCALE: Float = 1.035f

    enum class TransitionMode {
        NONE,
        HORIZONTAL_SLIDE,
        ROAM_ENTER,
        ROAM_EXIT,
    }

    /** 对应底部导航栏从左到右的常规同级顺序：首页(0) -> FM(1) -> 发现(2) -> 我的(3)；随听独立走暗幕过渡(-1)。 */
    fun orderIndex(destination: MainTopLevelDestination): Int = when (destination) {
        MainTopLevelDestination.HOME -> 0
        MainTopLevelDestination.FM -> 1
        MainTopLevelDestination.DISCOVER -> 2
        MainTopLevelDestination.MINE -> 3
        MainTopLevelDestination.ROAM -> -1
    }

    fun resolveMode(
        from: MainTopLevelDestination?,
        to: MainTopLevelDestination,
    ): TransitionMode = when {
        from == null || from == to -> TransitionMode.NONE
        to == MainTopLevelDestination.ROAM -> TransitionMode.ROAM_ENTER
        from == MainTopLevelDestination.ROAM -> TransitionMode.ROAM_EXIT
        else -> TransitionMode.HORIZONTAL_SLIDE
    }

    /**
     * 计算常规同级横滑方向：
     * - 返回 `+1` 表示向左推；`-1` 表示向右推；`0` 表示同页或随听暗幕模式。
     */
    fun resolveDirection(
        from: MainTopLevelDestination,
        to: MainTopLevelDestination,
    ): Int {
        if (from == MainTopLevelDestination.ROAM || to == MainTopLevelDestination.ROAM) return 0
        val delta = orderIndex(to) - orderIndex(from)
        return when {
            delta > 0 -> 1
            delta < 0 -> -1
            else -> 0
        }
    }

    /** 根据剩余距离比例动态收敛时长，确保中途折返或连点切换时速度连续无顿挫。 */
    fun resolveDurationMs(remainingDistancePx: Float, containerWidthPx: Int): Long {
        if (containerWidthPx <= 0) return DURATION_MS
        val ratio = (abs(remainingDistancePx) / containerWidthPx.toFloat()).coerceIn(0f, 1f)
        return (DURATION_MS * ratio).roundToLong().coerceIn(MIN_DURATION_MS, DURATION_MS)
    }

    /** 根据当前随听形变进度收敛进/退场剩余时长，支持中途折返接力。 */
    fun resolveRoamDurationMs(currentProgress: Float, targetProgress: Float): Long {
        val base = if (targetProgress >= currentProgress) ROAM_ENTER_DURATION_MS else ROAM_EXIT_DURATION_MS
        val ratio = abs(targetProgress - currentProgress).coerceIn(0f, 1f)
        if (ratio <= 0.001f) return ROAM_MIN_DURATION_MS
        return (base * ratio).roundToLong().coerceIn(ROAM_MIN_DURATION_MS, base)
    }
}

/**
 * 管理 MainActivity 顶层页面容器（首页 / 发现 / 我的 / 随听）过渡动画。
 */
internal class TopLevelPageTransitionController(
    private val containers: Map<MainTopLevelDestination, View>,
    private val hostContainer: View,
    private val onFrameChanged: () -> Unit,
    private val onRoamMorphChanged: (Float) -> Unit = {},
    private val onRoamForegroundChanged: (Boolean) -> Unit = {},
    private val onTransitionSettled: (MainTopLevelDestination) -> Unit = {},
) {
    private var activeDestination: MainTopLevelDestination? = null
    private var animator: ValueAnimator? = null
    private var pendingPreDraw: OneShotPreDrawListener? = null
    private var roamProgress: Float = 0f
    private var lastForegroundActive: Boolean? = null
    private val hardwareLayeredViews = mutableListOf<View>()

    val isTransitionRunning: Boolean
        get() = animator?.isRunning == true || pendingPreDraw != null

    fun show(target: MainTopLevelDestination, animate: Boolean) {
        val previous = activeDestination
        activeDestination = target

        val mode = TopLevelPageTransitionPolicy.resolveMode(previous, target)
        if (mode == TopLevelPageTransitionPolicy.TransitionMode.ROAM_ENTER ||
            mode == TopLevelPageTransitionPolicy.TransitionMode.ROAM_EXIT
        ) {
            showRoamTransition(
                from = previous!!,
                to = target,
                entering = mode == TopLevelPageTransitionPolicy.TransitionMode.ROAM_ENTER,
                animate = animate,
            )
            return
        }

        val width = hostContainer.width
        val direction = if (previous != null) {
            TopLevelPageTransitionPolicy.resolveDirection(previous, target)
        } else {
            0
        }

        val canAnimate = animate &&
            previous != null &&
            direction != 0 &&
            width > 0 &&
            ValueAnimator.areAnimatorsEnabled()

        if (!canAnimate) {
            snapTo(target)
            return
        }

        val fromView = containers[previous] ?: run {
            snapTo(target)
            return
        }
        val toView = containers[target] ?: run {
            snapTo(target)
            return
        }

        cancelPending()
        if (roamProgress != 0f) {
            roamProgress = 0f
            onRoamMorphChanged(0f)
        }
        notifyRoamForeground(false)

        containers.forEach { (dest, view) ->
            if (dest != previous && dest != target) {
                resetContainerVisual(view)
                view.visibility = hiddenVisibilityFor(dest)
            }
        }

        val widthF = width.toFloat()
        val toWasVisible = toView.visibility == View.VISIBLE
        val startToX = if (toWasVisible && toView.translationX != 0f) {
            toView.translationX
        } else {
            direction * widthF
        }
        val startFromX = if (fromView.visibility == View.VISIBLE) fromView.translationX else 0f
        val endFromX = -direction * widthF

        resetContainerVisual(fromView)
        fromView.visibility = View.VISIBLE
        fromView.translationX = startFromX
        fromView.translationZ = 0f

        resetContainerVisual(toView)
        toView.visibility = View.VISIBLE
        toView.translationX = startToX
        toView.translationZ = 1f

        val durationMs = TopLevelPageTransitionPolicy.resolveDurationMs(startToX, width)

        val startSlide = {
            if (activeDestination == target) {
                var frameCount = 0
                val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = durationMs
                    interpolator = PmFloatingBottomNavView.MAC_DOCK_EASE
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        fromView.translationX = startFromX + (endFromX - startFromX) * f
                        toView.translationX = startToX * (1f - f)
                        if (frameCount++ % 2 == 0) {
                            onFrameChanged()
                        }
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        private var cancelled = false

                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }

                        override fun onAnimationEnd(animation: Animator) {
                            if (animator === animation) {
                                animator = null
                            }
                            if (!cancelled && activeDestination == target) {
                                settleAt(target)
                                onFrameChanged()
                                onTransitionSettled(target)
                            }
                        }
                    })
                }
                animator = anim
                anim.start()
            }
        }

        if (toView.isLaidOut) {
            startSlide()
        } else {
            pendingPreDraw = OneShotPreDrawListener.add(toView) {
                pendingPreDraw = null
                startSlide()
            }
        }
    }

    private fun showRoamTransition(
        from: MainTopLevelDestination,
        to: MainTopLevelDestination,
        entering: Boolean,
        animate: Boolean,
    ) {
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            snapTo(to)
            return
        }

        val hostDest = if (entering) from else to
        val hostView = containers[hostDest] ?: run {
            snapTo(to)
            return
        }
        val roamView = containers[MainTopLevelDestination.ROAM] ?: run {
            snapTo(to)
            return
        }

        cancelPending()

        containers.forEach { (dest, view) ->
            if (dest != hostDest && dest != MainTopLevelDestination.ROAM) {
                resetContainerVisual(view)
                view.visibility = View.GONE
            }
        }

        val startP = roamProgress.coerceIn(0f, 1f)
        val endP = if (entering) 1f else 0f
        val roamWasVisible = roamView.visibility == View.VISIBLE
        val hostWasVisible = hostView.visibility == View.VISIBLE

        hostView.visibility = View.VISIBLE
        hostView.translationX = 0f
        roamView.visibility = View.VISIBLE
        roamView.translationX = 0f
        roamView.bringToFront()

        applyRoamFrame(hostView, roamView, startP)
        onRoamMorphChanged(startP)
        onFrameChanged()

        val durationMs = TopLevelPageTransitionPolicy.resolveRoamDurationMs(startP, endP)
        val startAnim = {
            if (activeDestination == to) {
                if (entering) notifyRoamForeground(true)
                val anim = ValueAnimator.ofFloat(startP, endP).apply {
                    duration = durationMs
                    interpolator = PmFloatingBottomNavView.MAC_DOCK_EASE
                    addUpdateListener { va ->
                        val p = va.animatedValue as Float
                        roamProgress = p
                        applyRoamFrame(hostView, roamView, p)
                        onRoamMorphChanged(p)
                        onFrameChanged()
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        private var cancelled = false

                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }

                        override fun onAnimationEnd(animation: Animator) {
                            if (animator === animation) animator = null
                            if (!cancelled && activeDestination == to) {
                                settleAt(to)
                                roamProgress = endP
                                onRoamMorphChanged(endP)
                                notifyRoamForeground(to == MainTopLevelDestination.ROAM)
                                onFrameChanged()
                            }
                        }
                    })
                }
                animator = anim
                anim.start()
            }
        }

        val waitTarget = if (entering) roamView else hostView
        val alreadyReady = if (entering) (roamView.isLaidOut && roamWasVisible) else (hostView.isLaidOut && hostWasVisible)
        if (alreadyReady) {
            startAnim()
        } else {
            pendingPreDraw = OneShotPreDrawListener.add(waitTarget) {
                pendingPreDraw = null
                startAnim()
            }
        }
    }

    private fun applyRoamFrame(hostView: View, roamView: View, p: Float) {
        val clamped = p.coerceIn(0f, 1f)
        val hostScale = 1f + (TopLevelPageTransitionPolicy.ROAM_HOST_MIN_SCALE - 1f) * clamped
        val hostAlpha = 1f + (TopLevelPageTransitionPolicy.ROAM_HOST_MIN_ALPHA - 1f) * clamped
        hostView.scaleX = hostScale
        hostView.scaleY = hostScale
        hostView.alpha = hostAlpha

        val roamScale = TopLevelPageTransitionPolicy.ROAM_LAYER_START_SCALE +
            (1f - TopLevelPageTransitionPolicy.ROAM_LAYER_START_SCALE) * clamped
        roamView.scaleX = roamScale
        roamView.scaleY = roamScale
        roamView.alpha = clamped
    }

    fun syncIfIdle(target: MainTopLevelDestination) {
        if (isTransitionRunning && activeDestination == target) return
        snapTo(target)
    }

    fun snapTo(target: MainTopLevelDestination) {
        cancelPending()
        activeDestination = target
        settleAt(target)
        val isRoam = target == MainTopLevelDestination.ROAM
        roamProgress = if (isRoam) 1f else 0f
        onRoamMorphChanged(roamProgress)
        notifyRoamForeground(isRoam)
        onFrameChanged()
        onTransitionSettled(target)
    }

    fun release() {
        cancelPending()
    }

    private fun enableHardwareLayer(view: View) {
        if (view.layerType == View.LAYER_TYPE_NONE) {
            view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            hardwareLayeredViews.add(view)
        }
    }

    private fun clearHardwareLayers() {
        if (hardwareLayeredViews.isEmpty()) return
        hardwareLayeredViews.forEach { view ->
            if (view.layerType == View.LAYER_TYPE_HARDWARE) {
                view.setLayerType(View.LAYER_TYPE_NONE, null)
            }
        }
        hardwareLayeredViews.clear()
    }

    private fun notifyRoamForeground(active: Boolean) {
        if (lastForegroundActive == active) return
        lastForegroundActive = active
        onRoamForegroundChanged(active)
    }

    private fun hiddenVisibilityFor(dest: MainTopLevelDestination): Int =
        if (dest == MainTopLevelDestination.ROAM) View.GONE else View.INVISIBLE

    private fun settleAt(target: MainTopLevelDestination) {
        clearHardwareLayers()
        containers.forEach { (dest, view) ->
            resetContainerVisual(view)
            view.visibility = if (dest == target) View.VISIBLE else hiddenVisibilityFor(dest)
        }
    }

    private fun resetContainerVisual(view: View) {
        view.translationX = 0f
        view.translationZ = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = 1f
    }

    private fun cancelPending() {
        pendingPreDraw?.removeListener()
        pendingPreDraw = null
        animator?.cancel()
        animator = null
        clearHardwareLayers()
    }
}
