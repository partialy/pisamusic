package cn.partialy.pm.ui.widget

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/**
 * 标准阻尼谐振子解析解弹簧（纯 Kotlin，便于 JVM 单元测试）。
 * 支持欠阻尼（ζ < 1）、临界阻尼（ζ == 1）与过阻尼（ζ > 1）。
 */
internal class AnalyticalSpring(
    var stiffness: Float,
    var dampingRatio: Float,
    val threshold: Float = 0.001f,
    initialValue: Float = 0f,
) {
    var value: Float = initialValue
        private set
    var targetValue: Float = initialValue
        private set
    var velocity: Float = 0f
        private set

    fun animateTo(target: Float) {
        targetValue = target
    }

    fun snapTo(newValue: Float) {
        value = newValue
        targetValue = newValue
        velocity = 0f
    }

    fun addImpulse(deltaVelocity: Float) {
        velocity += deltaVelocity
    }

    fun update(dtSeconds: Float): Boolean {
        val dt = dtSeconds.coerceIn(0.0005f, 0.05f).toDouble()
        val k = stiffness.coerceAtLeast(1f).toDouble()
        val zeta = dampingRatio.coerceAtLeast(0.05f).toDouble()
        val omega0 = sqrt(k)
        val x0 = (value - targetValue).toDouble()
        val v0 = velocity.toDouble()

        val nextX: Double
        val nextV: Double
        when {
            zeta < 1.0 - 1e-4 -> {
                val omegaD = omega0 * sqrt(1.0 - zeta * zeta)
                val decay = exp(-zeta * omega0 * dt)
                val a = x0
                val b = (v0 + zeta * omega0 * x0) / omegaD
                val cosT = cos(omegaD * dt)
                val sinT = sin(omegaD * dt)
                nextX = decay * (a * cosT + b * sinT)
                nextV = decay * (
                    (b * omegaD - a * zeta * omega0) * cosT -
                        (a * omegaD + b * zeta * omega0) * sinT
                    )
            }
            zeta <= 1.0 + 1e-4 -> {
                val decay = exp(-omega0 * dt)
                val a = x0
                val b = v0 + omega0 * x0
                nextX = decay * (a + b * dt)
                nextV = decay * (b - omega0 * (a + b * dt))
            }
            else -> {
                val s = sqrt(zeta * zeta - 1.0)
                val r1 = -omega0 * (zeta - s)
                val r2 = -omega0 * (zeta + s)
                val c1 = (v0 - r2 * x0) / (r1 - r2)
                val c2 = x0 - c1
                val e1 = exp(r1 * dt)
                val e2 = exp(r2 * dt)
                nextX = c1 * e1 + c2 * e2
                nextV = c1 * r1 * e1 + c2 * r2 * e2
            }
        }

        value = (targetValue + nextX).toFloat()
        velocity = nextV.toFloat()

        val settled = abs(value - targetValue) <= threshold && abs(velocity) <= threshold * 10f
        if (settled) {
            value = targetValue
            velocity = 0f
            return false
        }
        return true
    }
}

/**
 * 底栏液态玻璃阻尼弹簧物理引擎：
 * 统一驱动按压膨胀、点击跨 Tab 拉伸/脉冲/过冲、拖拽紧跟手、两端橡皮筋挤压、
 * 以及单岛中央封面穿越时的平滑收拢淡化。
 */
internal class PmLiquidDropletPhysics(animateSurface: Boolean = false) {

    data class DropletFrameState(
        val centerX: Float,
        val width: Float,
        val scaleX: Float,
        val scaleY: Float,
        val lensIntensity: Float,
        val opacity: Float,
        val refractGain: Float,
        val lean: Float,
    )

    private val centerXSpring = AnalyticalSpring(stiffness = TAP_CENTER_STIFFNESS, dampingRatio = TAP_CENTER_DAMPING, threshold = 0.08f)
    private val widthSpring = AnalyticalSpring(stiffness = WIDTH_STIFFNESS, dampingRatio = WIDTH_DAMPING, threshold = 0.08f)
    private val pressSpring = AnalyticalSpring(stiffness = PRESS_STIFFNESS, dampingRatio = PRESS_DAMPING, threshold = 0.002f)
    private val scaleXSpring = AnalyticalSpring(stiffness = SCALE_STIFFNESS, dampingRatio = SCALE_X_DAMPING, threshold = 0.002f, initialValue = 1f)
    private val scaleYSpring = AnalyticalSpring(stiffness = SCALE_STIFFNESS, dampingRatio = SCALE_Y_DAMPING, threshold = 0.002f, initialValue = 1f)
    private val velocitySpring = AnalyticalSpring(stiffness = VELOCITY_STIFFNESS, dampingRatio = VELOCITY_DAMPING, threshold = 0.01f)
    private val surfaceExpansionSpring = if (animateSurface) AnalyticalSpring(stiffness = 420f, dampingRatio = 0.79f, threshold = 0.002f) else null
    private val surfaceShiftSpring = if (animateSurface) AnalyticalSpring(stiffness = 580f, dampingRatio = 0.90f, threshold = 0.002f) else null

    private var edgeSqueeze = 0f
    private var tapPulseRemainingSec = 0f
    private var isDragging = false
    private var isPressed = false
    private var coverLeft = Float.NaN
    private var coverRight = Float.NaN
    private var smoothedCoverOverlap = 0f

    val currentCenterX: Float
        get() = centerXSpring.value

    val currentWidth: Float
        get() = widthSpring.value

    val surfaceExpansion: Float
        get() = (surfaceExpansionSpring?.value ?: 0f).coerceIn(0f, 1.08f)

    val surfaceShift: Float
        get() = (surfaceShiftSpring?.value ?: 0f).coerceIn(-1f, 1f)

    fun setCoverObstacle(left: Float, right: Float) {
        if (right > left + 1f) {
            coverLeft = left
            coverRight = right
        } else {
            coverLeft = Float.NaN
            coverRight = Float.NaN
        }
    }

    fun snapTo(centerX: Float, width: Float) {
        isDragging = false
        isPressed = false
        edgeSqueeze = 0f
        tapPulseRemainingSec = 0f
        centerXSpring.stiffness = TAP_CENTER_STIFFNESS
        centerXSpring.dampingRatio = TAP_CENTER_DAMPING
        centerXSpring.snapTo(centerX)
        widthSpring.snapTo(width.coerceAtLeast(1f))
        pressSpring.snapTo(0f)
        scaleXSpring.snapTo(1f)
        scaleYSpring.snapTo(1f)
        velocitySpring.snapTo(0f)
        releaseSurface(animate = false)
        smoothedCoverOverlap = computeRawCoverOverlap(centerX, width.coerceAtLeast(1f))
    }

    fun onPressDown(atCurrentTab: Boolean) {
        tapPulseRemainingSec = 0f
        surfaceExpansionSpring?.animateTo(1f)
        surfaceShiftSpring?.animateTo(0f)
        isPressed = atCurrentTab
        if (!atCurrentTab) {
            // 按住另一项时允许上一段点击脉冲自然收回，直到拖动或真正切换。
            pressSpring.animateTo(0f)
            scaleXSpring.animateTo(1f)
            scaleYSpring.animateTo(1f)
            return
        }
        pressSpring.animateTo(1f)
        scaleXSpring.animateTo(1.24f)
        scaleYSpring.animateTo(1.38f)
    }

    fun onDragStart(
        fingerX: Float,
        tabWidth: Float,
        minCenterX: Float,
        maxCenterX: Float,
    ) {
        isDragging = true
        isPressed = true
        tapPulseRemainingSec = 0f
        centerXSpring.stiffness = DRAG_CENTER_STIFFNESS
        centerXSpring.dampingRatio = DRAG_CENTER_DAMPING
        surfaceExpansionSpring?.animateTo(1f)
        pressSpring.animateTo(1f)
        scaleXSpring.animateTo(1.24f)
        scaleYSpring.animateTo(1.36f)
        widthSpring.animateTo(tabWidth.coerceAtLeast(1f))
        applyDragTarget(fingerX, minCenterX, maxCenterX, tabWidth)
    }

    fun onDragMove(
        fingerX: Float,
        velocityPxPerSec: Float,
        tabWidth: Float,
        minCenterX: Float,
        maxCenterX: Float,
        dragDisplacementPx: Float = 0f,
    ) {
        if (!isDragging) return
        val safeW = tabWidth.coerceAtLeast(1f)
        widthSpring.animateTo(safeW)
        applyDragTarget(fingerX, minCenterX, maxCenterX, safeW)
        val normVel = (velocityPxPerSec / safeW).coerceIn(-16f, 16f)
        velocitySpring.animateTo(normVel)
        surfaceShiftSpring?.animateTo(dragDisplacementPx / (abs(dragDisplacementPx) + safeW * 0.65f))
    }

    fun releaseSurface(animate: Boolean) {
        if (animate) {
            surfaceExpansionSpring?.animateTo(0f)
            surfaceShiftSpring?.animateTo(0f)
        } else {
            surfaceExpansionSpring?.snapTo(0f)
            surfaceShiftSpring?.snapTo(0f)
        }
    }

    fun onReleaseTo(
        targetCenterX: Float,
        targetWidth: Float,
        animate: Boolean = true,
    ) {
        isDragging = false
        isPressed = false
        edgeSqueeze = 0f
        tapPulseRemainingSec = 0f
        releaseSurface(animate)
        centerXSpring.stiffness = TAP_CENTER_STIFFNESS
        centerXSpring.dampingRatio = TAP_CENTER_DAMPING

        if (!animate) {
            snapTo(targetCenterX, targetWidth)
            return
        }
        centerXSpring.animateTo(targetCenterX)
        widthSpring.animateTo(targetWidth.coerceAtLeast(1f))
        pressSpring.animateTo(0f)
        scaleXSpring.animateTo(1f)
        scaleYSpring.animateTo(1f)
        velocitySpring.animateTo(0f)
    }

    fun onTapSwitchTo(
        targetCenterX: Float,
        targetWidth: Float,
        animate: Boolean = true,
    ) {
        val safeW = targetWidth.coerceAtLeast(1f)
        val dist = abs(targetCenterX - centerXSpring.value)
        isDragging = false
        isPressed = false
        edgeSqueeze = 0f
        centerXSpring.stiffness = TAP_CENTER_STIFFNESS
        centerXSpring.dampingRatio = TAP_CENTER_DAMPING

        if (!animate || dist < 1f) {
            snapTo(targetCenterX, safeW)
            return
        }
        val spanFactor = (dist / (safeW * 2.5f)).coerceIn(0.25f, 1.35f)
        centerXSpring.animateTo(targetCenterX)
        widthSpring.animateTo(safeW)
        pressSpring.animateTo(1f)
        tapPulseRemainingSec = TAP_PULSE_DURATION_SEC
        surfaceExpansionSpring?.animateTo(1f)
        surfaceShiftSpring?.animateTo(0f)
        scaleXSpring.animateTo(1.22f)
        scaleYSpring.animateTo(1.34f)
        scaleXSpring.addImpulse(2.4f * spanFactor)
        scaleYSpring.addImpulse(-0.9f * spanFactor)
        velocitySpring.animateTo(0f)
        val direction = if (targetCenterX >= centerXSpring.value) 1f else -1f
        velocitySpring.addImpulse(direction * 14f * spanFactor)
    }

    fun step(dtSeconds: Float): Boolean {
        val dt = dtSeconds.coerceIn(0.001f, 0.033f)

        if (tapPulseRemainingSec > 0f) {
            tapPulseRemainingSec = (tapPulseRemainingSec - dt).coerceAtLeast(0f)
            if (tapPulseRemainingSec <= 0f && !isPressed && !isDragging) {
                pressSpring.animateTo(0f)
                scaleXSpring.animateTo(1f)
                scaleYSpring.animateTo(1f)
                releaseSurface(animate = true)
            }
        }

        val r1 = centerXSpring.update(dt)
        val r2 = widthSpring.update(dt)
        val r3 = pressSpring.update(dt)
        val r4 = scaleXSpring.update(dt)
        val r5 = scaleYSpring.update(dt)
        val r6 = velocitySpring.update(dt)
        val expanding = surfaceExpansionSpring?.update(dt) == true
        val shifting = surfaceShiftSpring?.update(dt) == true

        val targetOverlap = computeRawCoverOverlap(centerXSpring.value, widthSpring.value)
        val overlapLerp = (dt * 18f).coerceIn(0f, 1f)
        smoothedCoverOverlap += (targetOverlap - smoothedCoverOverlap) * overlapLerp
        val overlapMoving = abs(targetOverlap - smoothedCoverOverlap) > 0.004f

        return r1 || r2 || r3 || r4 || r5 || r6 || expanding || shifting ||
            overlapMoving || tapPulseRemainingSec > 0f || isPressed || isDragging
    }

    fun snapshot(): DropletFrameState {
        val normSpeed = velocitySpring.value.coerceIn(-12f, 12f)
        val speedAbs = abs(normSpeed) / 12f
        val stretch = (speedAbs * 0.16f).coerceIn(0f, 0.18f)
        val overlap = smoothedCoverOverlap.coerceIn(0f, 1f)

        val coverShrink = 1f - 0.08f * overlap
        val rawScaleX = (scaleXSpring.value + stretch - 0.16f * edgeSqueeze) * coverShrink
        val rawScaleY = (scaleYSpring.value - stretch * 0.50f + 0.10f * edgeSqueeze) * coverShrink

        val pressLevel = pressSpring.value.coerceIn(0f, 1f)
        val lensIntensity = maxOf(pressLevel, (speedAbs * 0.92f).coerceIn(0f, 1f))

        return DropletFrameState(
            centerX = centerXSpring.value,
            width = widthSpring.value.coerceAtLeast(1f),
            scaleX = rawScaleX.coerceIn(0.80f, 1.48f),
            scaleY = rawScaleY.coerceIn(0.82f, 1.48f),
            lensIntensity = lensIntensity,
            opacity = 1f - 0.72f * overlap,
            refractGain = 1f - 0.78f * overlap,
            lean = (normSpeed / 10f).coerceIn(-1f, 1f),
        )
    }

    private fun applyDragTarget(
        fingerX: Float,
        minCenterX: Float,
        maxCenterX: Float,
        tabWidth: Float,
    ) {
        val safeMin = minCenterX
        val safeMax = maxCenterX.coerceAtLeast(minCenterX)
        val clamped = when {
            fingerX < safeMin -> safeMin + (fingerX - safeMin) * RUBBER_BAND_FACTOR
            fingerX > safeMax -> safeMax + (fingerX - safeMax) * RUBBER_BAND_FACTOR
            else -> fingerX
        }
        val overshoot = when {
            fingerX < safeMin -> safeMin - fingerX
            fingerX > safeMax -> fingerX - safeMax
            else -> 0f
        }
        edgeSqueeze = (overshoot / (tabWidth * 0.75f)).coerceIn(0f, 1f)
        centerXSpring.animateTo(clamped)
    }

    private fun computeRawCoverOverlap(centerX: Float, width: Float): Float {
        if (coverLeft.isNaN() || coverRight.isNaN() || coverRight <= coverLeft) return 0f
        val dLeft = centerX - width * 0.5f
        val dRight = centerX + width * 0.5f
        val inter = (minOf(dRight, coverRight) - maxOf(dLeft, coverLeft)).coerceAtLeast(0f)
        val denom = minOf(width, coverRight - coverLeft).coerceAtLeast(1f)
        return (inter / denom).coerceIn(0f, 1f)
    }

    companion object {
        private const val TAP_CENTER_STIFFNESS = 380f
        private const val TAP_CENTER_DAMPING = 0.78f
        private const val DRAG_CENTER_STIFFNESS = 1150f
        private const val DRAG_CENTER_DAMPING = 0.96f
        private const val WIDTH_STIFFNESS = 460f
        private const val WIDTH_DAMPING = 0.88f
        private const val PRESS_STIFFNESS = 520f
        private const val PRESS_DAMPING = 0.86f
        private const val SCALE_STIFFNESS = 280f
        private const val SCALE_X_DAMPING = 0.62f
        private const val SCALE_Y_DAMPING = 0.68f
        private const val VELOCITY_STIFFNESS = 320f
        private const val VELOCITY_DAMPING = 0.55f
        private const val RUBBER_BAND_FACTOR = 0.22f
        private const val TAP_PULSE_DURATION_SEC = 0.17f
    }
}
