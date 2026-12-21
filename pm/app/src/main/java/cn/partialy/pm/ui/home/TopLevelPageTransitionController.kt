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
 * 顶层页面（首页 / 发现 / 我的）横向滑动过渡策略（纯 Kotlin，可单测）。
 * 对齐首页左上角 ViewPager2 + PmGlassSegmentedTabs 的横向推入推出手感与 MAC_DOCK_EASE 缓动。
 */
internal object TopLevelPageTransitionPolicy {
    const val DURATION_MS: Long = 320L
    const val MIN_DURATION_MS: Long = 160L

    /** 对应底部导航栏从左到右的逻辑顺序：首页(0) -> 发现(1) -> 我的(2)。 */
    fun orderIndex(destination: MainTopLevelDestination): Int = when (destination) {
        MainTopLevelDestination.HOME -> 0
        MainTopLevelDestination.DISCOVER -> 1
        MainTopLevelDestination.MINE -> 2
    }

    /**
     * 计算滑动方向：
     * - 返回 `+1` 表示向左推（新页从右侧 +width 滑入，旧页向左侧 -width 滑出）；
     * - 返回 `-1` 表示向右推（新页从左侧 -width 滑入，旧页向右侧 +width 滑出）；
     * - 返回 `0` 表示同页无需切换。
     */
    fun resolveDirection(
        from: MainTopLevelDestination,
        to: MainTopLevelDestination,
    ): Int {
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
}

/**
 * 管理 MainActivity 三个顶层页面容器（首页 / 发现 / 我的）的横向无缝推入/推出过渡动画：
 * - 首次加载目标 Fragment 时通过 OneShotPreDrawListener 等待首帧就绪再起跑，防止首次 inflate 掉帧闪白；
 * - 支持动画中途连续点击或折返无缝接力；
 * - 每帧回调 [onFrameChanged] 驱动底部悬浮岛液态玻璃与磨砂实时重采。
 */
internal class TopLevelPageTransitionController(
    private val containers: Map<MainTopLevelDestination, View>,
    private val hostContainer: View,
    private val onFrameChanged: () -> Unit,
) {
    private var activeDestination: MainTopLevelDestination? = null
    private var animator: ValueAnimator? = null
    private var pendingPreDraw: OneShotPreDrawListener? = null

    val isTransitionRunning: Boolean
        get() = animator?.isRunning == true || pendingPreDraw != null

    /**
     * 切换到 [target] 顶层页。调用前宿主应先挂载好对应 Fragment。
     */
    fun show(target: MainTopLevelDestination, animate: Boolean) {
        val previous = activeDestination
        activeDestination = target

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

        // 除本次参与过渡的 from/to 外，其余页面立即归位隐藏，防止三页连点残留。
        containers.forEach { (dest, view) ->
            if (dest != previous && dest != target) {
                view.visibility = View.GONE
                view.translationX = 0f
                view.alpha = 1f
            }
        }

        val widthF = width.toFloat()
        val toWasVisible = toView.visibility == View.VISIBLE
        val startToX = if (toWasVisible && toView.translationX != 0f) {
            // 中途折返：从当前视觉坐标无缝接力
            toView.translationX
        } else {
            direction * widthF
        }
        val startFromX = if (fromView.visibility == View.VISIBLE) fromView.translationX else 0f
        val endFromX = -direction * widthF

        fromView.visibility = View.VISIBLE
        fromView.translationX = startFromX
        fromView.alpha = 1f

        toView.visibility = View.VISIBLE
        toView.translationX = startToX
        toView.alpha = 1f
        toView.bringToFront()

        val durationMs = TopLevelPageTransitionPolicy.resolveDurationMs(startToX, width)

        val startSlide = {
            if (activeDestination == target) {
                val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = durationMs
                    interpolator = PmFloatingBottomNavView.MAC_DOCK_EASE
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        fromView.translationX = startFromX + (endFromX - startFromX) * f
                        toView.translationX = startToX * (1f - f)
                        onFrameChanged()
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
                            }
                        }
                    })
                }
                animator = anim
                anim.start()
            }
        }

        if (toView.isLaidOut && toWasVisible) {
            startSlide()
        } else {
            pendingPreDraw = OneShotPreDrawListener.add(toView) {
                pendingPreDraw = null
                startSlide()
            }
        }
    }

    /** 仅确保容器可见性与当前目标一致；若正在播放动画则不打断。 */
    fun syncIfIdle(target: MainTopLevelDestination) {
        if (isTransitionRunning && activeDestination == target) return
        snapTo(target)
    }

    fun snapTo(target: MainTopLevelDestination) {
        cancelPending()
        activeDestination = target
        settleAt(target)
        onFrameChanged()
    }

    fun release() {
        cancelPending()
    }

    private fun settleAt(target: MainTopLevelDestination) {
        containers.forEach { (dest, view) ->
            view.translationX = 0f
            view.alpha = 1f
            view.visibility = if (dest == target) View.VISIBLE else View.GONE
        }
    }

    private fun cancelPending() {
        pendingPreDraw?.removeListener()
        pendingPreDraw = null
        animator?.cancel()
        animator = null
    }
}
