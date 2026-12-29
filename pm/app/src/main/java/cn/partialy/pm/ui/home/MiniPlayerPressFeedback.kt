package cn.partialy.pm.ui.home

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredMenuMotion
import cn.partialy.pm.ui.widget.anchoredmenu.Spring1D

/**
 * 热区与视觉层分离的弹簧按压反馈：
 * - [touchTarget] 保持固定宽高与触控热区，不参与缩放；
 * - [visualTarget] 按下时缩放至 [pressedScale] / [pressedAlpha]，松手弹簧回弹；
 * - 每次按下动态检查系统动效开关。
 */
@SuppressLint("ClickableViewAccessibility")
internal class MiniPlayerPressFeedback private constructor(
    private val touchTarget: View,
    private val visualTarget: View,
    private val pressedScale: Float,
    private val pressedAlpha: Float,
    private val applyAlpha: Boolean,
    private val downStiffness: Float,
) {
    private var pressed = false

    private val spring = Spring1D(
        initialValue = 0f,
        dampingRatio = 1f,
        stiffness = downStiffness,
        threshold = 0.001f,
        onUpdate = { p ->
            val scale = 1f - (1f - pressedScale) * p
            visualTarget.scaleX = scale
            visualTarget.scaleY = scale
            if (applyAlpha) {
                visualTarget.alpha = 1f - (1f - pressedAlpha) * p
            }
        },
    )

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = resetImmediate()
    }

    init {
        touchTarget.setOnTouchListener { v, event ->
            if (!v.isEnabled) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> setPressedState(true)
                MotionEvent.ACTION_MOVE -> {
                    val inside = event.x >= 0f && event.x <= v.width &&
                        event.y >= 0f && event.y <= v.height
                    if (!inside && pressed) {
                        setPressedState(false)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> setPressedState(false)
            }
            false
        }
        touchTarget.addOnAttachStateChangeListener(attachListener)
    }

    fun resetImmediate() {
        pressed = false
        spring.snapTo(0f)
    }

    fun release() {
        resetImmediate()
        touchTarget.setOnTouchListener(null)
        touchTarget.removeOnAttachStateChangeListener(attachListener)
    }

    private fun setPressedState(down: Boolean) {
        if (pressed == down) return
        pressed = down
        if (AnchoredMenuMotion.isReduceMotionEnabled(touchTarget.context)) {
            spring.stop()
            visualTarget.scaleX = 1f
            visualTarget.scaleY = 1f
            if (applyAlpha) {
                visualTarget.alpha = if (down) pressedAlpha else 1f
            }
            return
        }
        if (down) {
            spring.animateTo(1f, dampingRatio = 1f, stiffness = downStiffness)
        } else {
            spring.animateTo(0f, dampingRatio = 0.92f, stiffness = 420f)
        }
    }

    companion object {
        fun attach(
            touchTarget: View,
            visualTarget: View,
            pressedScale: Float = 0.88f,
            pressedAlpha: Float = 0.85f,
            applyAlpha: Boolean = true,
            downStiffness: Float = 460f,
        ): MiniPlayerPressFeedback = MiniPlayerPressFeedback(
            touchTarget = touchTarget,
            visualTarget = visualTarget,
            pressedScale = pressedScale,
            pressedAlpha = pressedAlpha,
            applyAlpha = applyAlpha,
            downStiffness = downStiffness,
        )
    }
}
