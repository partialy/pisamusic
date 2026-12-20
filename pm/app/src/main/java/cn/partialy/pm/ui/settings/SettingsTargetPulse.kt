package cn.partialy.pm.ui.settings

import android.animation.ValueAnimator
import android.graphics.drawable.ColorDrawable
import android.view.View
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import cn.partialy.pm.R

/** Highlight without replacing a row's background, state selector, or business click handler. */
class SettingsTargetPulse {
    private var animator: ValueAnimator? = null

    fun show(row: View, blink: Boolean = false) {
        cancel()
        if (row.width <= 0 || row.height <= 0) return
        val color = ContextCompat.getColor(row.context, R.color.search_brand)
        val marker = ColorDrawable(color)
        marker.setBounds(0, 0, row.width, row.height)
        val alphaFrames = if (blink) intArrayOf(0, 60, 0, 60, 0) else intArrayOf(40, 40, 0)
        marker.alpha = alphaFrames.first()
        row.overlay.add(marker)
        animator = ValueAnimator.ofInt(*alphaFrames).apply {
            duration = 1600L
            addUpdateListener { marker.alpha = it.animatedValue as Int }
            doOnEnd { row.overlay.remove(marker) }
            start()
        }
    }

    fun cancel() {
        animator?.cancel()
        animator = null
    }
}
