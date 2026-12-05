package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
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

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageResource(R.drawable.ic_modal_loading_24)
        setFallbackResource(R.drawable.ic_modal_loading_24)
        setFailureListener { Log.w("PmLoadingAnimation", "加载动效资源失败", it) }
        repeatCount = ValueAnimator.INFINITE
    }

    fun start() {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        if (!animationRequested) {
            animationRequested = true
            setAnimation(R.raw.pisamusic_loading)
        }
        resumeAnimation()
    }
}
