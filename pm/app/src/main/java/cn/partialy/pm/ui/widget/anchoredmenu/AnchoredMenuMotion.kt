package cn.partialy.pm.ui.widget.anchoredmenu

import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 锚点弹层物理动画与交互微动效工具。
 * 全部基于 Choreographer + 二阶阻尼弹簧实现，零额外依赖。
 */
internal object AnchoredMenuMotion {

    fun isReduceMotionEnabled(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        return scale <= 0f || !ValueAnimator.areAnimatorsEnabled()
    }
}

/**
 * VSync 驱动的一维二阶阻尼弹簧。
 * 支持运行中无缝修改 target，实现快速开关时的连续反向过渡。
 */
internal class Spring1D(
    initialValue: Float = 0f,
    private var dampingRatio: Float = 0.71f,
    private var stiffness: Float = 350f,
    private var threshold: Float = 0.0002f,
    private val onUpdate: (Float) -> Unit,
    private val onSettled: (() -> Unit)? = null,
) {
    var value: Float = initialValue
        private set
    var velocity: Float = 0f
        private set
    var target: Float = initialValue
        private set
    var isRunning: Boolean = false
        private set

    private var lastFrameNanos: Long = 0L
    private val choreographer = Choreographer.getInstance()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return
            val dtSec = if (lastFrameNanos == 0L) {
                1f / 60f
            } else {
                min((frameTimeNanos - lastFrameNanos) / 1_000_000_000f, 0.032f)
            }
            lastFrameNanos = frameTimeNanos
            step(dtSec)
            onUpdate(value)

            val settled = abs(value - target) < threshold && abs(velocity) < threshold * 10f
            if (settled) {
                value = target
                velocity = 0f
                isRunning = false
                lastFrameNanos = 0L
                onUpdate(value)
                onSettled?.invoke()
            } else {
                choreographer.postFrameCallback(this)
            }
        }
    }

    fun animateTo(
        newTarget: Float,
        dampingRatio: Float = this.dampingRatio,
        stiffness: Float = this.stiffness,
        threshold: Float = this.threshold,
    ) {
        this.target = newTarget
        this.dampingRatio = dampingRatio
        this.stiffness = stiffness
        this.threshold = threshold
        if (!isRunning) {
            isRunning = true
            lastFrameNanos = 0L
            choreographer.postFrameCallback(frameCallback)
        }
    }

    fun snapTo(newValue: Float) {
        stop()
        value = newValue
        target = newValue
        velocity = 0f
        onUpdate(newValue)
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        lastFrameNanos = 0L
        choreographer.removeFrameCallback(frameCallback)
    }

    private fun step(totalDt: Float) {
        if (totalDt <= 0f) return
        val subStepMax = 0.004f
        var remaining = totalDt
        val damping = 2f * dampingRatio * sqrt(stiffness)
        while (remaining > 0f) {
            val dt = min(remaining, subStepMax)
            val displacement = value - target
            val accel = -stiffness * displacement - damping * velocity
            velocity += accel * dt
            value += velocity * dt
            remaining -= dt
        }
    }
}

/**
 * 为普通菜单行 / Select 选项绑定按压微缩反馈（无系统默认波纹）。
 * 按下缩放到 0.97 / 0.85 alpha（阻尼 1.0，刚度 460）；松手恢复到 1.0（阻尼 0.94，刚度 420）。
 */
internal class AnchoredPressHelper private constructor(
    private val targetView: View,
    private val pressedScale: Float,
    private val pressedAlpha: Float,
    private val baseAlphaProvider: () -> Float,
) {
    private val reduceMotion = AnchoredMenuMotion.isReduceMotionEnabled(targetView.context)
    private var pressed = false

    private val spring = Spring1D(
        initialValue = 0f,
        dampingRatio = 1f,
        stiffness = 460f,
        threshold = 0.001f,
        onUpdate = { p ->
            // p = 0 表示正常态，p = 1 表示完全按下态
            val scale = 1f - (1f - pressedScale) * p
            targetView.scaleX = scale
            targetView.scaleY = scale
            val baseAlpha = baseAlphaProvider()
            targetView.alpha = baseAlpha * (1f - (1f - pressedAlpha) * p)
        },
    )

    init {
        targetView.setOnTouchListener { v, event ->
            if (!v.isEnabled) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    setPressedState(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val inside = event.x >= 0f && event.x <= v.width &&
                        event.y >= 0f && event.y <= v.height
                    if (!inside && pressed) {
                        setPressedState(false)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    setPressedState(false)
                }
            }
            // 不消费触摸事件，保证原有 click 正常触发
            false
        }
        targetView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                spring.stop()
                pressed = false
                targetView.scaleX = 1f
                targetView.scaleY = 1f
                targetView.alpha = baseAlphaProvider()
            }
        })
    }

    private fun setPressedState(down: Boolean) {
        if (pressed == down) return
        pressed = down
        if (reduceMotion) {
            spring.stop()
            targetView.scaleX = 1f
            targetView.scaleY = 1f
            targetView.alpha = baseAlphaProvider() * (if (down) pressedAlpha else 1f)
            return
        }
        if (down) {
            spring.animateTo(1f, dampingRatio = 1f, stiffness = 460f)
        } else {
            spring.animateTo(0f, dampingRatio = 0.94f, stiffness = 420f)
        }
    }

    companion object {
        fun attach(
            view: View,
            pressedScale: Float = 0.97f,
            pressedAlpha: Float = 0.85f,
            baseAlphaProvider: () -> Float = { 1f },
        ): AnchoredPressHelper = AnchoredPressHelper(view, pressedScale, pressedAlpha, baseAlphaProvider)
    }
}

/**
 * 触发器下拉箭头旋转控制器（0° ↔ 180°，阻尼 0.88，刚度 420）。
 */
internal class AnchoredArrowController(
    private val arrowView: View,
) {
    private val reduceMotion = AnchoredMenuMotion.isReduceMotionEnabled(arrowView.context)

    private val spring = Spring1D(
        initialValue = arrowView.rotation,
        dampingRatio = 0.88f,
        stiffness = 420f,
        threshold = 0.25f,
        onUpdate = { deg -> arrowView.rotation = deg },
    )

    fun animateOpen() {
        if (reduceMotion) {
            spring.stop()
            arrowView.rotation = 180f
        } else {
            spring.animateTo(180f, dampingRatio = 0.88f, stiffness = 420f)
        }
    }

    fun animateClose() {
        if (reduceMotion) {
            spring.stop()
            arrowView.rotation = 0f
        } else {
            spring.animateTo(0f, dampingRatio = 0.88f, stiffness = 420f)
        }
    }

    fun resetImmediate() {
        spring.snapTo(0f)
    }
}
