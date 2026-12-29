package cn.partialy.pm.ui.local.fragment

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.view.doOnPreDraw
import cn.partialy.pm.databinding.ActivityLocalMusicBinding
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredMenuMotion

/**
 * 承载「我的音乐」页内主层切换、分组详情子层与云盘浮层的滑入/滑出动画。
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
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null

        val reduceMotion = !animate || AnchoredMenuMotion.isReduceMotionEnabled(context)
        if (show) {
            closingDetail = false
            val wasVisible = detailLayerShown && b.detailLayer.visibility == View.VISIBLE
            detailLayerShown = true
            b.detailLayer.visibility = View.VISIBLE
            if (reduceMotion) {
                b.detailLayer.translationX = 0f
                b.mainLayer.translationX = 0f
                b.mainLayer.alpha = 1f
                b.mainLayer.visibility = View.INVISIBLE
                return
            }
            b.mainLayer.visibility = View.VISIBLE
            val startAnimation: () -> Unit = {
                val live = bindingProvider()
                if (live != null) {
                    val width = live.localMusicRoot.width.coerceAtLeast(1).toFloat()
                    val startDetailX = if (wasVisible) live.detailLayer.translationX else width
                    val startMainX = live.mainLayer.translationX
                    val startMainAlpha = live.mainLayer.alpha
                    live.detailLayer.translationX = startDetailX
                    detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = DETAIL_ENTER_DURATION_MS
                        interpolator = subpageInterpolator
                        addUpdateListener { anim ->
                            val current = bindingProvider() ?: return@addUpdateListener
                            val f = anim.animatedValue as Float
                            current.detailLayer.translationX = startDetailX + (0f - startDetailX) * f
                            current.mainLayer.translationX = startMainX + (-width * MAIN_PARALLAX_RATIO - startMainX) * f
                            current.mainLayer.alpha = startMainAlpha + (MAIN_DIM_ALPHA - startMainAlpha) * f
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            private var cancelled = false
                            override fun onAnimationCancel(animation: Animator) {
                                cancelled = true
                            }
                            override fun onAnimationEnd(animation: Animator) {
                                detailAnimator = null
                                val current = bindingProvider() ?: return
                                if (!cancelled && detailLayerShown && !closingDetail) {
                                    current.detailLayer.translationX = 0f
                                    current.mainLayer.visibility = View.INVISIBLE
                                    current.mainLayer.translationX = 0f
                                    current.mainLayer.alpha = 1f
                                }
                            }
                        })
                        start()
                    }
                }
            }
            if (b.localMusicRoot.width > 0) startAnimation() else b.detailLayer.doOnPreDraw { startAnimation() }
        } else {
            if (!detailLayerShown && b.detailLayer.visibility != View.VISIBLE) {
                closingDetail = false
                onClosed?.invoke()
                return
            }
            closingDetail = true
            b.mainLayer.visibility = View.VISIBLE
            if (reduceMotion) {
                finishCloseDetail(onClosed)
                return
            }
            val width = b.localMusicRoot.width.coerceAtLeast(1).toFloat()
            val startDetailX = b.detailLayer.translationX
            val startMainX = if (b.mainLayer.translationX == 0f) -width * MAIN_PARALLAX_RATIO else b.mainLayer.translationX
            val startMainAlpha = if (b.mainLayer.alpha >= 0.99f) MAIN_DIM_ALPHA else b.mainLayer.alpha
            detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DETAIL_EXIT_DURATION_MS
                interpolator = subpageInterpolator
                addUpdateListener { anim ->
                    val current = bindingProvider() ?: return@addUpdateListener
                    val f = anim.animatedValue as Float
                    current.detailLayer.translationX = startDetailX + (width - startDetailX) * f
                    current.mainLayer.translationX = startMainX + (0f - startMainX) * f
                    current.mainLayer.alpha = startMainAlpha + (1f - startMainAlpha) * f
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        detailAnimator = null
                        if (!cancelled) {
                            finishCloseDetail(onClosed)
                        }
                    }
                })
                start()
            }
        }
    }

    fun finishCloseDetail(onClosed: (() -> Unit)? = null) {
        closingDetail = false
        detailLayerShown = false
        bindingProvider()?.let { b ->
            b.detailLayer.visibility = View.GONE
            b.detailLayer.translationX = 0f
            b.mainLayer.visibility = View.VISIBLE
            b.mainLayer.translationX = 0f
            b.mainLayer.alpha = 1f
        }
        onClosed?.invoke()
    }

    fun animateOverlayTransition(
        target: View,
        show: Boolean,
        onClosed: (() -> Unit)? = null,
    ) {
        val b = bindingProvider() ?: return
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        val reduceMotion = AnchoredMenuMotion.isReduceMotionEnabled(context)
        val mainLayer = b.mainLayer
        if (show) {
            closingDetail = false
            target.visibility = View.VISIBLE
            if (reduceMotion) {
                target.translationX = 0f
                mainLayer.translationX = 0f
                mainLayer.alpha = 1f
                mainLayer.visibility = View.INVISIBLE
                return
            }
            mainLayer.visibility = View.VISIBLE
            val startAnim: () -> Unit = {
                val live = bindingProvider()
                if (live != null) {
                    val width = live.localMusicRoot.width.coerceAtLeast(1).toFloat()
                    target.translationX = width
                    val startMainX = live.mainLayer.translationX
                    val startMainAlpha = live.mainLayer.alpha
                    detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = DETAIL_ENTER_DURATION_MS
                        interpolator = subpageInterpolator
                        addUpdateListener { anim ->
                            val current = bindingProvider() ?: return@addUpdateListener
                            val f = anim.animatedValue as Float
                            target.translationX = width * (1f - f)
                            current.mainLayer.translationX = startMainX + (-width * MAIN_PARALLAX_RATIO - startMainX) * f
                            current.mainLayer.alpha = startMainAlpha + (MAIN_DIM_ALPHA - startMainAlpha) * f
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            private var cancelled = false
                            override fun onAnimationCancel(animation: Animator) { cancelled = true }
                            override fun onAnimationEnd(animation: Animator) {
                                detailAnimator = null
                                val current = bindingProvider() ?: return
                                if (!cancelled) {
                                    target.translationX = 0f
                                    current.mainLayer.visibility = View.INVISIBLE
                                    current.mainLayer.translationX = 0f
                                    current.mainLayer.alpha = 1f
                                }
                            }
                        })
                        start()
                    }
                }
            }
            if (b.localMusicRoot.width > 0) startAnim() else target.doOnPreDraw { startAnim() }
        } else {
            closingDetail = true
            mainLayer.visibility = View.VISIBLE
            if (reduceMotion) {
                closingDetail = false
                target.visibility = View.GONE
                target.translationX = 0f
                mainLayer.translationX = 0f
                mainLayer.alpha = 1f
                onClosed?.invoke()
                return
            }
            val width = b.localMusicRoot.width.coerceAtLeast(1).toFloat()
            val startX = target.translationX
            val startMainX = if (mainLayer.translationX == 0f) -width * MAIN_PARALLAX_RATIO else mainLayer.translationX
            val startMainAlpha = if (mainLayer.alpha >= 0.99f) MAIN_DIM_ALPHA else mainLayer.alpha
            detailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DETAIL_EXIT_DURATION_MS
                interpolator = subpageInterpolator
                addUpdateListener { anim ->
                    val current = bindingProvider() ?: return@addUpdateListener
                    val f = anim.animatedValue as Float
                    target.translationX = startX + (width - startX) * f
                    current.mainLayer.translationX = startMainX + (0f - startMainX) * f
                    current.mainLayer.alpha = startMainAlpha + (1f - startMainAlpha) * f
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: Animator) {
                        detailAnimator = null
                        if (!cancelled) {
                            closingDetail = false
                            target.visibility = View.GONE
                            target.translationX = 0f
                            bindingProvider()?.mainLayer?.let { main ->
                                main.translationX = 0f
                                main.alpha = 1f
                            }
                            onClosed?.invoke()
                        }
                    }
                })
                start()
            }
        }
    }

    fun cancelAll() {
        detailAnimator?.removeAllListeners()
        detailAnimator?.cancel()
        detailAnimator = null
        primarySwitchAnimator?.removeAllListeners()
        primarySwitchAnimator?.cancel()
        primarySwitchAnimator = null
        bindingProvider()?.let { b ->
            b.subTabs.animate().cancel()
            b.localTools.animate().cancel()
        }
    }

    private companion object {
        const val DETAIL_ENTER_DURATION_MS = 280L
        const val DETAIL_EXIT_DURATION_MS = 240L
        const val PRIMARY_SWITCH_DURATION_MS = 300L
        const val PRIMARY_SUBTAB_DURATION_MS = 260L
        const val MAIN_PARALLAX_RATIO = 0.22f
        const val MAIN_DIM_ALPHA = 0.92f
    }
}
