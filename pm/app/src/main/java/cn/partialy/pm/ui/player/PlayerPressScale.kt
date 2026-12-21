package cn.partialy.pm.ui.player

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * 播放页通用按压缩放反馈工具（无水波纹）：
 * - 按下轻微缩小，移出或松开弹性回弹；
 * - 触摸监听始终返回 false，不干扰原有点击与长按事件。
 */
internal object PlayerPressScale {
    private val downInterpolator = DecelerateInterpolator()
    private val upInterpolator = OvershootInterpolator(1.5f)

    @SuppressLint("ClickableViewAccessibility")
    fun attach(view: View?, pressedScale: Float = 0.88f) {
        if (view == null) return
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (v.isEnabled) animateScale(v, pressedScale, pressed = true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val inside = event.x in 0f..v.width.toFloat() && event.y in 0f..v.height.toFloat()
                    if (!inside && (v.scaleX != 1f || v.scaleY != 1f)) {
                        animateScale(v, 1f, pressed = false)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animateScale(v, 1f, pressed = false)
                }
            }
            false
        }
    }

    private fun animateScale(view: View, target: Float, pressed: Boolean) {
        view.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.scaleX = target
            view.scaleY = target
            return
        }
        view.animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(if (pressed) 100L else 220L)
            .setInterpolator(if (pressed) downInterpolator else upInterpolator)
            .start()
    }
}
