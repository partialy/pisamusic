package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.view.ViewTreeObserver
import android.util.AttributeSet
import android.util.Log
import android.view.View
import android.widget.ImageView
import com.airbnb.lottie.LottieAnimationView
import cn.partialy.pm.R

class PmLoadingAnimationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LottieAnimationView(context, attrs) {
    private var animationRequested = false
    private var aggregatedVisible = false
    private val visibleArea = Rect()
    private val viewport = ViewTreeObserver.OnPreDrawListener {
        updatePlayback()
        true
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageResource(R.drawable.ic_pm_brand_loading_static)
        setFallbackResource(R.drawable.ic_pm_brand_loading_static)
        setFailureListener { Log.w("PmLoadingAnimation", "加载动效资源失败", it) }
        repeatCount = ValueAnimator.INFINITE
        addLottieOnCompositionLoadedListener { updatePlayback() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (aggregatedVisible != isVisible) {
            if (isVisible) viewTreeObserver.addOnPreDrawListener(viewport)
            else viewTreeObserver.removeOnPreDrawListener(viewport)
        }
        aggregatedVisible = isVisible
        updatePlayback()
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(viewport)
        aggregatedVisible = false
        pauseAnimation()
        super.onDetachedFromWindow()
    }

    fun start() = updatePlayback()

    private fun updatePlayback() {
        if (!aggregatedVisible || !getGlobalVisibleRect(visibleArea) || !ValueAnimator.areAnimatorsEnabled()) {
            if (isAnimating) pauseAnimation()
            return
        }
        if (!animationRequested) {
            animationRequested = true
            setAnimation(R.raw.pisamusic_loading)
        }
        if (composition != null && !isAnimating) resumeAnimation()
    }
}
