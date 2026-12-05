package cn.partialy.pm.ui.widget

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.abs
import kotlin.math.roundToInt

/** A single indicator and continuous text interpolation, driven by the pager offset. */
internal class PmAnimatedTextTabs(
    private val strip: ViewGroup,
    private val items: List<View>,
    private val labels: List<TextView>,
    private val selectedColor: Int,
    private val normalColor: Int,
    private val normalScale: Float,
    private val indicatorWidth: Int,
    private val indicatorHeight: Int,
    private val indicatorBottom: Int,
    private val indicator: GradientDrawable,
    private val indicatorAnchor: View? = null,
    private val updateWeight: Boolean = false,
) {
    private val colorEvaluator = ArgbEvaluator()
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> drawIndicator() }
    init {
        strip.overlay.add(indicator)
        strip.addOnLayoutChangeListener(layoutListener)
    }

    fun setProgress(value: Float) {
        animator?.cancel()
        render(value)
    }

    fun animateTo(index: Int) {
        animator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled() || abs(progress - index) < 0.001f) {
            render(index.toFloat())
            return
        }
        animator = ValueAnimator.ofFloat(progress, index.toFloat()).apply {
            duration = 260L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { render(it.animatedValue as Float) }
            start()
        }
    }

    private fun render(value: Float) {
        progress = value.coerceIn(0f, (items.size - 1).coerceAtLeast(0).toFloat())
        labels.forEachIndexed { index, label ->
            val weight = (1f - abs(index - progress)).coerceIn(0f, 1f)
            val scale = normalScale + (1f - normalScale) * weight
            label.scaleX = scale
            label.scaleY = scale
            label.setTextColor(colorEvaluator.evaluate(weight, normalColor, selectedColor) as Int)
            val selected = index == progress.roundToInt()
            if (updateWeight) {
                val style = if (selected) Typeface.BOLD else Typeface.NORMAL
                if (label.typeface?.style != style) label.setTypeface(Typeface.DEFAULT, style)
            }
            items[index].isSelected = selected
        }
        drawIndicator()
    }

    private fun drawIndicator() {
        if (items.isEmpty() || strip.height == 0) return
        val left = progress.toInt().coerceIn(items.indices)
        val right = (left + 1).coerceAtMost(items.lastIndex)
        fun center(i: Int) = items[i].left + items[i].width / 2f
        val x = center(left) + (center(right) - center(left)) * (progress - left)
        val y = indicatorAnchor?.takeIf { it.height > 0 }?.let {
            (it.parent as View).top + it.top
        } ?: (strip.height - indicatorBottom - indicatorHeight)
        val start = (x - indicatorWidth / 2f).roundToInt()
        indicator.setBounds(start, y, start + indicatorWidth, y + indicatorHeight)
        strip.invalidate()
    }

    fun dispose() {
        animator?.cancel()
        strip.removeOnLayoutChangeListener(layoutListener)
        strip.overlay.remove(indicator)
    }
}
