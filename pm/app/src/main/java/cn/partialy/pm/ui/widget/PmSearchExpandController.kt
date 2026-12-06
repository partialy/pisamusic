package cn.partialy.pm.ui.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import androidx.interpolator.view.animation.FastOutSlowInInterpolator

/** Changes occupied layout height, so the list moves with the search field. */
internal class PmSearchExpandController(private val bar: View) {
    private var target: Boolean? = null
    private var animator: ValueAnimator? = null

    fun show(open: Boolean, animate: Boolean) {
        if (target == open) return
        target = open
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        val parent = bar.parent as ViewGroup
        val from = if (bar.visibility == View.VISIBLE) bar.height else 0
        val width = parent.width - parent.paddingLeft - parent.paddingRight
        if (!animate || width <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
            finish(open)
            return
        }
        bar.visibility = View.VISIBLE
        bar.layoutParams = bar.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        bar.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val full = bar.measuredHeight.coerceAtLeast(1)
        val end = if (open) full else 0
        bar.layoutParams = bar.layoutParams.apply { height = from.coerceAtLeast(1) }
        bar.alpha = (from.toFloat() / full).coerceIn(0f, 1f)
        animator = ValueAnimator.ofInt(from, end).apply {
            duration = if (open) 260L else 220L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                val h = it.animatedValue as Int
                bar.layoutParams = bar.layoutParams.apply { height = h.coerceAtLeast(1) }
                bar.alpha = (h.toFloat() / full).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finish(open)
                }
            })
            start()
        }
    }

    private fun finish(open: Boolean) {
        bar.visibility = if (open) View.VISIBLE else View.GONE
        bar.layoutParams = bar.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        bar.alpha = 1f
    }

    fun dispose() {
        animator?.removeAllListeners()
        animator?.cancel()
    }
}
