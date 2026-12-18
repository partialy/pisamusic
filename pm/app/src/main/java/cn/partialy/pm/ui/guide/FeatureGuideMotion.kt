package cn.partialy.pm.ui.guide

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator

/**
 * 聚焦式功能引导微动画规范：遮罩渐显 + 提示卡片淡入位移，遵循系统动效开关。
 */
internal object FeatureGuideMotion {

    const val ENTER_SCRIM_DURATION_MS = 220L
    const val ENTER_CARD_DURATION_MS = 280L
    const val EXIT_DURATION_MS = 180L

    private val EASE_OUT = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    fun animateEnter(
        maskView: View,
        cardView: View,
        arrowDirection: GuideArrowDirection,
        shiftPx: Float,
    ) {
        maskView.animate().cancel()
        cardView.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            maskView.alpha = 1f
            cardView.alpha = 1f
            cardView.translationX = 0f
            cardView.translationY = 0f
            cardView.scaleX = 1f
            cardView.scaleY = 1f
            return
        }

        maskView.alpha = 0f
        maskView.animate()
            .alpha(1f)
            .setDuration(ENTER_SCRIM_DURATION_MS)
            .setInterpolator(EASE_OUT)
            .start()

        val startTx = when (arrowDirection) {
            GuideArrowDirection.Left -> -shiftPx
            GuideArrowDirection.Right -> shiftPx
            else -> 0f
        }
        val startTy = when (arrowDirection) {
            GuideArrowDirection.Top -> -shiftPx
            GuideArrowDirection.Bottom -> shiftPx
            else -> shiftPx * 0.5f
        }
        cardView.alpha = 0f
        cardView.translationX = startTx
        cardView.translationY = startTy
        cardView.scaleX = 0.96f
        cardView.scaleY = 0.96f
        cardView.animate()
            .alpha(1f)
            .translationX(0f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(ENTER_CARD_DURATION_MS)
            .setInterpolator(EASE_OUT)
            .start()
    }

    fun animateExit(
        rootView: View,
        onComplete: () -> Unit,
    ) {
        rootView.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            onComplete()
            return
        }
        rootView.animate()
            .alpha(0f)
            .setDuration(EXIT_DURATION_MS)
            .setInterpolator(EASE_OUT)
            .setListener(object : AnimatorListenerAdapter() {
                private var finished = false
                override fun onAnimationEnd(animation: Animator) {
                    if (!finished) {
                        finished = true
                        onComplete()
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    if (!finished) {
                        finished = true
                        onComplete()
                    }
                }
            })
            .start()
    }
}
