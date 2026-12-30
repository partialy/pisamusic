package cn.partialy.pm.ui.search

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.LayoutHostSearchOverlayBinding
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredMenuMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 宿主内统一歌曲搜索覆盖层控制器。
 * 复用宿主底部的迷你播放器（覆盖层位于迷你播放器之下），提供纵深滑入/滑出过渡动画。
 */
class HostSearchOverlayController internal constructor(
    private val activity: BaseActivity,
    private val binding: LayoutHostSearchOverlayBinding,
    private val underlyingViews: List<View>,
    private val lifecycleOwner: LifecycleOwner,
    private val source: PlaylistSongSearchSource,
    private val onVisibilityChanged: (Boolean) -> Unit,
) {
    private val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val enterOffsetPx = activity.resources.displayMetrics.density * ENTER_OFFSET_DP
    private val underlyingParallaxPx = activity.resources.displayMetrics.density * UNDERLYING_PARALLAX_DP

    private var transitionAnimator: ValueAnimator? = null
    private var isOpen = false
    private var isOpening = false
    private var isClosing = false
    private var disposed = false
    private val content = binding.searchContent
    private val results = PlaylistSongSearchResults(
        content, activity, lifecycleOwner, currentSource = { source }, onClose = { close() },
    )
    private var resultsJob: Job? = null

    val isShowing: Boolean
        get() = isOpen || isOpening || isClosing

    init {
        binding.root.setOnClickListener { }
    }

    /** 同步状态栏高度与列表底部安全留白（保留原左右/顶部 padding）。 */
    fun applyInsets(topPx: Int, bottomPaddingPx: Int) {
        if (disposed) return
        content.statusBarSpacer.updateLayoutParams { height = topPx }
        content.searchResultsRecyclerView.updatePadding(bottom = bottomPaddingPx)
    }

    fun open(hint: CharSequence) {
        if (disposed || isShowing) return
        content.searchInput.hint = hint
        content.searchResultsRecyclerView.applyAppearanceFromPrefs()
        results.clear()
        resultsJob = lifecycleOwner.lifecycleScope.launch {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                results.collect(source)
            }
        }
        showOverlay()
    }

    /** 退出搜索覆盖层；若未打开则返回 false，交给宿主执行默认返回。 */
    fun close(): Boolean {
        if (disposed) return false
        if (!isOpen && !isOpening && !isClosing) return false
        if (isClosing) return true

        PmImeActions.hide(content.searchInput, clearFocus = true)
        val startOverlayAlpha = binding.root.alpha
        val startOverlayX = binding.root.translationX
        val startUnderlyingAlphas = underlyingViews.map { it.alpha }
        val startUnderlyingXs = underlyingViews.map { it.translationX }

        cancelAnimator()
        isOpening = false
        isClosing = true

        if (AnchoredMenuMotion.isReduceMotionEnabled(activity)) {
            finishClose()
            return true
        }

        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = EXIT_DURATION_MS
            interpolator = this@HostSearchOverlayController.interpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                binding.root.alpha = startOverlayAlpha + (0f - startOverlayAlpha) * f
                binding.root.translationX = startOverlayX + (enterOffsetPx - startOverlayX) * f
                underlyingViews.forEachIndexed { index, view ->
                    val sa = startUnderlyingAlphas[index]
                    val sx = startUnderlyingXs[index]
                    view.alpha = sa + (1f - sa) * f
                    view.translationX = sx + (0f - sx) * f
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    transitionAnimator = null
                    if (!cancelled && !disposed) {
                        finishClose()
                    }
                }
            })
            start()
        }
        return true
    }

    internal fun hideKeyboardIfFocused() {
        val input = content.searchInput
        if (input.hasFocus()) PmImeActions.hide(input, clearFocus = true)
    }

    fun dispose() {
        disposed = true
        cancelAnimator()
        resultsJob?.cancel()
        resultsJob = null
        resetVisualState()
        binding.root.setOnClickListener(null)
        results.detach()
    }

    private fun showOverlay() {
        cancelAnimator()
        isClosing = false
        isOpening = true
        onVisibilityChanged(true)

        val overlay = binding.root
        overlay.visibility = View.VISIBLE

        if (AnchoredMenuMotion.isReduceMotionEnabled(activity)) {
            overlay.alpha = 1f
            overlay.translationX = 0f
            underlyingViews.forEach { view ->
                view.alpha = UNDERLYING_DIM_ALPHA
                view.translationX = -underlyingParallaxPx
            }
            isOpening = false
            isOpen = true
            requestSearchInputFocus()
            return
        }

        overlay.alpha = 0f
        overlay.translationX = enterOffsetPx
        underlyingViews.forEach { view ->
            view.alpha = 1f
            view.translationX = 0f
        }

        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ENTER_DURATION_MS
            interpolator = this@HostSearchOverlayController.interpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                overlay.alpha = f
                overlay.translationX = enterOffsetPx * (1f - f)
                underlyingViews.forEach { view ->
                    view.alpha = 1f + (UNDERLYING_DIM_ALPHA - 1f) * f
                    view.translationX = -underlyingParallaxPx * f
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    transitionAnimator = null
                    if (!cancelled && !disposed) {
                        overlay.alpha = 1f
                        overlay.translationX = 0f
                        underlyingViews.forEach { view ->
                            view.alpha = UNDERLYING_DIM_ALPHA
                            view.translationX = -underlyingParallaxPx
                        }
                        isOpening = false
                        isOpen = true
                        requestSearchInputFocus()
                    }
                }
            })
            start()
        }
        content.searchInput.post {
            if (!disposed && (isOpening || isOpen) && !isClosing) {
                PmImeActions.show(content.searchInput, requestFocus = true)
            }
        }
    }

    private fun requestSearchInputFocus() {
        content.searchInput.post {
            if (disposed || (!isOpen && !isOpening) || isClosing) return@post
            PmImeActions.show(content.searchInput, requestFocus = true)
        }
    }

    private fun finishClose() {
        isOpening = false
        isClosing = false
        isOpen = false
        binding.root.visibility = View.GONE
        resetVisualState()
        resultsJob?.cancel()
        resultsJob = null
        results.clear()
        onVisibilityChanged(false)
    }

    private fun resetVisualState() {
        binding.root.alpha = 1f
        binding.root.translationX = 0f
        underlyingViews.forEach { view ->
            view.alpha = 1f
            view.translationX = 0f
        }
    }

    private fun cancelAnimator() {
        transitionAnimator?.removeAllListeners()
        transitionAnimator?.cancel()
        transitionAnimator = null
    }

    companion object {
        private const val ENTER_DURATION_MS = 320L
        private const val EXIT_DURATION_MS = 280L
        private const val ENTER_OFFSET_DP = 24f
        private const val UNDERLYING_PARALLAX_DP = 8f
        private const val UNDERLYING_DIM_ALPHA = 0.85f
    }
}
