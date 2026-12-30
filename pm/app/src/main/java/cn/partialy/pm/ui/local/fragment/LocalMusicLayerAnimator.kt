package cn.partialy.pm.ui.local.fragment

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.view.doOnPreDraw
import cn.partialy.pm.databinding.ActivityLocalMusicBinding
import cn.partialy.pm.ui.navigation.HyperOsSpringSlideTransitionSpec
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredMenuMotion

/**
 * 承载「我的音乐」页内主层切换、分组详情子层与云盘浮层的滑入/滑出动画。
 * 子层与浮层统一接入 [HyperOsSpringSlideTransitionSpec]（500ms 物理弹簧、4:1 视差、纯黑遮罩与前景圆角裁剪）。
 */
internal class LocalMusicLayerAnimator(
    private val context: Context,
    private val bindingProvider: () -> ActivityLocalMusicBinding?,
    private val localPagerProvider: () -> View?,
    private val cloudPagerProvider: () -> View?,
) {
    private val subpageInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private var detailAnimator: ValueAnimator? = null
    private var primarySwitchAnimator: ValueAnimator? = null
    private var scrimView: View? = null
    private var activeSubpageFrontView: View? = null
    private var subpageProgress: Float = 0f
    private var pendingStartRunnable: Runnable? = null

    var detailLayerShown: Boolean = false
        private set
    var closingDetail: Boolean = false
        private set
    val isPrimarySwitching: Boolean
        get() = primarySwitchAnimator != null

    fun animatePrimaryTabSwitch(toCloud: Boolean) {
        val b = bindingProvider() ?: return
        val localPager = localPagerProvider() ?: return
        val cloudPager = cloudPagerProvider() ?: return

        primarySwitchAnimator?.removeAllListeners()
        primarySwitchAnimator?.cancel()
        primarySwitchAnimator = null

        val incoming = if (toCloud) cloudPager else localPager
        val outgoing = if (toCloud) localPager else cloudPager
        b.subTabs.animate().cancel()
        b.localTools.animate().cancel()

        if (AnchoredMenuMotion.isReduceMotionEnabled(context)) {
            incoming.visibility = View.VISIBLE
            outgoing.visibility = View.GONE
            incoming.alpha = 1f
            incoming.translationX = 0f
            outgoing.alpha = 1f
            outgoing.translationX = 0f
            b.subTabs.alpha = 1f
            b.subTabs.translationX = 0f
            b.localTools.alpha = 1f
            b.localTools.translationX = 0f
            return
        }

        val density = context.resources.displayMetrics.density
        val dp: (Int) -> Float = { v -> (v * density + 0.5f) }
        val dir = if (toCloud) 1f else -1f
        val inOffset = dp(26) * dir
        val outOffset = -dp(20) * dir

        incoming.visibility = View.VISIBLE
        outgoing.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationX = inOffset
        outgoing.alpha = 1f
        outgoing.translationX = 0f

        primarySwitchAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PRIMARY_SWITCH_DURATION_MS
            interpolator = subpageInterpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                outgoing.translationX = outOffset * f
                outgoing.alpha = (1f - f * 1.35f).coerceIn(0f, 1f)
                incoming.translationX = inOffset * (1f - f)
                incoming.alpha = ((f - 0.10f) / 0.90f).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    primarySwitchAnimator = null
                    if (!cancelled) {
                        outgoing.visibility = View.GONE
                        outgoing.alpha = 1f
                        outgoing.translationX = 0f
                        incoming.alpha = 1f
                        incoming.translationX = 0f
                    }
                }
            })
            start()
        }

        b.subTabs.alpha = 0f
        b.subTabs.translationX = dp(12) * dir
        b.subTabs.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(PRIMARY_SUBTAB_DURATION_MS)
            .setInterpolator(subpageInterpolator)
            .start()

        if (!toCloud && b.localTools.visibility == View.VISIBLE) {
            b.localTools.alpha = 0f
            b.localTools.translationX = -dp(10)
            b.localTools.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(PRIMARY_SUBTAB_DURATION_MS)
                .setInterpolator(subpageInterpolator)
                .start()
        }
    }

    fun transitionDetailLayer(
        show: Boolean,
        animate: Boolean,
        onClosed: (() -> Unit)? = null,
    ) {
        val b = bindingProvider() ?: return
        if (show) {
            detailLayerShown = true
            runSubpageTransition(b.detailLayer, show = true, animate = animate) {}
        } else {
            if (!detailLayerShown && b.detailLayer.visibility != View.VISIBLE) {
                closingDetail = false
                onClosed?.invoke()
                return
            }
            runSubpageTransition(b.detailLayer, show = false, animate = animate) {
                detailLayerShown = false
                onClosed?.invoke()
            }
        }
    }

    fun finishCloseDetail(onClosed: (() -> Unit)? = null) {
        cancelPendingSubpageStart()
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        detachScrim()
        closingDetail = false
        detailLayerShown = false
        activeSubpageFrontView?.let(HyperOsSpringSlideTransitionSpec::resetView)
        activeSubpageFrontView = null
        subpageProgress = 0f
        bindingProvider()?.let { b ->
            HyperOsSpringSlideTransitionSpec.resetView(b.detailLayer)
            b.detailLayer.visibility = View.GONE
            HyperOsSpringSlideTransitionSpec.resetView(b.mainLayer)
            b.mainLayer.visibility = View.VISIBLE
        }
        onClosed?.invoke()
    }

    fun animateOverlayTransition(
        target: View,
        show: Boolean,
        onClosed: (() -> Unit)? = null,
    ) {
        runSubpageTransition(target, show = show, animate = true) {
            onClosed?.invoke()
        }
    }

    private fun runSubpageTransition(
        target: View,
        show: Boolean,
        animate: Boolean,
        onSettled: () -> Unit,
    ) {
        val b = bindingProvider() ?: return
        cancelPendingSubpageStart()
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null

        val previousFront = activeSubpageFrontView
        if (previousFront != null && previousFront !== target) {
            HyperOsSpringSlideTransitionSpec.resetView(previousFront)
            subpageProgress = 0f
        }

        val width = b.localMusicRoot.width.takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels
        val skipAnim = !animate ||
            AnchoredMenuMotion.isReduceMotionEnabled(context) ||
            !ValueAnimator.areAnimatorsEnabled() ||
            width <= 0

        if (show) {
            closingDetail = false
            val startEased = if (activeSubpageFrontView === target && target.visibility == View.VISIBLE) {
                subpageProgress.coerceIn(0f, 1f)
            } else {
                0f
            }
            activeSubpageFrontView = target

            if (skipAnim) {
                detachScrim()
                HyperOsSpringSlideTransitionSpec.resetView(target)
                HyperOsSpringSlideTransitionSpec.resetView(b.mainLayer)
                target.visibility = View.VISIBLE
                b.mainLayer.visibility = View.INVISIBLE
                subpageProgress = 1f
                onSettled()
                return
            }

            b.mainLayer.visibility = View.VISIBLE
            target.visibility = View.VISIBLE
            attachScrimBelow(
                b.localMusicRoot,
                target,
                HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(startEased),
            )
            HyperOsSpringSlideTransitionSpec.applyEasedFrame(target, b.mainLayer, startEased, width)
            subpageProgress = startEased

            val startSpring: () -> Unit = {
                val live = bindingProvider()
                if (live != null && activeSubpageFrontView === target) {
                    val liveWidth = live.localMusicRoot.width.takeIf { it > 0 } ?: width
                    val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = HyperOsSpringSlideTransitionSpec.enterDurationMs
                        interpolator = LinearInterpolator()
                        addUpdateListener { anim ->
                            val current = bindingProvider() ?: return@addUpdateListener
                            val raw = anim.animatedValue as Float
                            val spring = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(raw)
                            val eased = (startEased + (1f - startEased) * spring).coerceIn(0f, 1f)
                            subpageProgress = eased
                            HyperOsSpringSlideTransitionSpec.applyEasedFrame(
                                target,
                                current.mainLayer,
                                eased,
                                liveWidth,
                            )
                            updateScrimAlpha(HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(eased))
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            private var cancelled = false
                            override fun onAnimationCancel(animation: Animator) {
                                cancelled = true
                            }
                            override fun onAnimationEnd(animation: Animator) {
                                if (detailAnimator === animation) detailAnimator = null
                                if (!cancelled && activeSubpageFrontView === target) {
                                    detachScrim()
                                    HyperOsSpringSlideTransitionSpec.resetView(target)
                                    bindingProvider()?.mainLayer?.let { main ->
                                        HyperOsSpringSlideTransitionSpec.resetView(main)
                                        main.visibility = View.INVISIBLE
                                    }
                                    subpageProgress = 1f
                                    onSettled()
                                }
                            }
                        })
                    }
                    detailAnimator = animator
                    animator.start()
                }
            }

            if (startEased == 0f) {
                target.invalidate()
                target.doOnPreDraw {
                    if (activeSubpageFrontView !== target) return@doOnPreDraw
                    var startTask: Runnable? = null
                    startTask = Runnable {
                        if (pendingStartRunnable !== startTask || activeSubpageFrontView !== target) {
                            return@Runnable
                        }
                        pendingStartRunnable = null
                        startSpring()
                    }
                    pendingStartRunnable = startTask
                    target.postOnAnimation(startTask)
                }
            } else {
                startSpring()
            }
        } else {
            closingDetail = true
            b.mainLayer.visibility = View.VISIBLE
            val startEased = if (activeSubpageFrontView === target) {
                subpageProgress.coerceIn(0f, 1f)
            } else {
                1f
            }

            if (skipAnim || startEased <= 0f) {
                detachScrim()
                HyperOsSpringSlideTransitionSpec.resetView(target)
                HyperOsSpringSlideTransitionSpec.resetView(b.mainLayer)
                target.visibility = View.GONE
                activeSubpageFrontView = null
                subpageProgress = 0f
                closingDetail = false
                onSettled()
                return
            }

            activeSubpageFrontView = target
            attachScrimBelow(
                b.localMusicRoot,
                target,
                HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(startEased),
            )
            HyperOsSpringSlideTransitionSpec.applyEasedFrame(target, b.mainLayer, startEased, width)

            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = HyperOsSpringSlideTransitionSpec.exitDurationMs
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val current = bindingProvider() ?: return@addUpdateListener
                    val raw = anim.animatedValue as Float
                    val spring = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(raw)
                    val eased = (startEased * (1f - spring)).coerceIn(0f, 1f)
                    subpageProgress = eased
                    HyperOsSpringSlideTransitionSpec.applyEasedFrame(
                        target,
                        current.mainLayer,
                        eased,
                        width,
                    )
                    updateScrimAlpha(HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(eased))
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (detailAnimator === animation) detailAnimator = null
                        if (!cancelled && activeSubpageFrontView === target) {
                            detachScrim()
                            HyperOsSpringSlideTransitionSpec.resetView(target)
                            bindingProvider()?.mainLayer?.let(HyperOsSpringSlideTransitionSpec::resetView)
                            target.visibility = View.GONE
                            activeSubpageFrontView = null
                            subpageProgress = 0f
                            closingDetail = false
                            onSettled()
                        }
                    }
                })
            }
            detailAnimator = animator
            animator.start()
        }
    }

    private fun attachScrimBelow(container: FrameLayout, frontView: View, initialAlpha: Float) {
        val scrim = scrimView ?: View(context).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also { scrimView = it }
        (scrim.parent as? ViewGroup)?.removeView(scrim)
        val frontIndex = container.indexOfChild(frontView)
        if (frontIndex >= 0) {
            container.addView(
                scrim,
                frontIndex,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            scrim.alpha = initialAlpha.coerceIn(0f, 1f)
            scrim.visibility = View.VISIBLE
        }
    }

    private fun updateScrimAlpha(alpha: Float) {
        scrimView?.alpha = alpha.coerceIn(0f, 1f)
    }

    private fun detachScrim() {
        val scrim = scrimView ?: return
        scrim.alpha = 0f
        (scrim.parent as? ViewGroup)?.removeView(scrim)
    }

    private fun cancelPendingSubpageStart() {
        val pending = pendingStartRunnable ?: return
        pendingStartRunnable = null
        activeSubpageFrontView?.removeCallbacks(pending)
    }

    fun cancelAll() {
        cancelPendingSubpageStart()
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        primarySwitchAnimator?.removeAllListeners()
        primarySwitchAnimator?.cancel()
        primarySwitchAnimator = null
        detachScrim()
        activeSubpageFrontView?.let(HyperOsSpringSlideTransitionSpec::resetView)
        activeSubpageFrontView = null
        subpageProgress = 0f
        bindingProvider()?.let { b ->
            HyperOsSpringSlideTransitionSpec.resetView(b.detailLayer)
            HyperOsSpringSlideTransitionSpec.resetView(b.uploadQueueLayer.root)
            HyperOsSpringSlideTransitionSpec.resetView(b.cloudBatchLayer.root)
            HyperOsSpringSlideTransitionSpec.resetView(b.mainLayer)
            b.subTabs.animate().cancel()
            b.localTools.animate().cancel()
        }
    }

    private companion object {
        const val PRIMARY_SWITCH_DURATION_MS = 300L
        const val PRIMARY_SUBTAB_DURATION_MS = 260L
    }
}
