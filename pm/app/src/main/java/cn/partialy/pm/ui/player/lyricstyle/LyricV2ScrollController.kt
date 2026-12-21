package cn.partialy.pm.ui.player.lyricstyle

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Accompanist v2 耦合弹簧链参数配置：
 * - 焦点行按 [scrollDurationMs] 的 FastOutSlowIn 曲线领跑；
 * - 焦点下方的待唱行通过 240Hz 耦合弹簧链逐行跟随，形成向下波浪传导；
 * - 焦点上方的已唱行按距离递减直推比例并向上耦合挤压传递，带防重叠护栏。
 */
internal data class LyricV2ScrollChainConfig(
    val stiffness: Float = 100f,
    val damping: Float = 13.5f,
    val coupling: Float = 0.65f,
    val distanceFalloff: Float = 0.25f,
    val minResponse: Float = 0.35f,
    val scrollDurationMs: Int = 700,
    val upwardDamping: Float = 14f,
    val upwardDirectFollow: Float = 0.72f,
    val upwardFollowDecay: Float = 0.14f,
    val upwardMinFollow: Float = 0.25f,
    val maxUpwardSqueeze: Float = 0.28f,
)

/**
 * 标准 Material FastOutSlowIn 三次贝塞尔曲线 (0.4, 0.0, 0.2, 1.0)。
 */
internal object FastOutSlowInBezier {
    private const val X1 = 0.4f
    private const val X2 = 0.2f

    fun transform(fraction: Float): Float {
        if (fraction <= 0f) return 0f
        if (fraction >= 1f) return 1f
        val u = solveT(fraction)
        return evalCubicY(u)
    }

    private fun evalCubicX(u: Float): Float {
        val inv = 1f - u
        return 3f * inv * inv * u * X1 + 3f * inv * u * u * X2 + u * u * u
    }

    private fun evalCubicDerivativeX(u: Float): Float {
        val inv = 1f - u
        return 3f * inv * inv * X1 + 6f * inv * u * (X2 - X1) + 3f * u * u * (1f - X2)
    }

    private fun evalCubicY(u: Float): Float {
        val inv = 1f - u
        // Y1 = 0f, Y2 = 1f => 3 * (1-u) * u^2 + u^3
        return 3f * inv * u * u + u * u * u
    }

    private fun solveT(targetX: Float): Float {
        var u = targetX
        repeat(6) {
            val err = evalCubicX(u) - targetX
            if (abs(err) < 1e-5f) return u
            val d = evalCubicDerivativeX(u)
            if (abs(d) < 1e-5f) return@repeat
            u = (u - err / d).coerceIn(0f, 1f)
        }
        var lo = 0f
        var hi = 1f
        repeat(12) {
            val mid = (lo + hi) * 0.5f
            if (evalCubicX(mid) < targetX) lo = mid else hi = mid
        }
        return (lo + hi) * 0.5f
    }
}

/**
 * 1:1 复刻 Accompanist v2 `LyricsFollowRetargetSpec`：
 * 连续切行时叠加三次多项式速度修正项，保留当前瞬时速度，同时保证在终点处零位移、零速度误差收尾。
 */
internal class LyricFollowRetargetCurve(
    private val durationMs: Int = 650,
) {
    var active: Boolean = false
        private set
    var currentValue: Double = 0.0
        private set
    var currentVelocity: Float = 0f
        private set
    var targetValue: Double = 0.0
        private set

    private var initialValue: Double = 0.0
    private var elapsedSec: Float = 0f
    private val durationSec: Float = (durationMs.coerceAtLeast(1) / 1000f)
    private var velocityCorrection: Float = 0f

    fun snapTo(value: Double) {
        active = false
        initialValue = value
        targetValue = value
        currentValue = value
        currentVelocity = 0f
        elapsedSec = 0f
        velocityCorrection = 0f
    }

    fun start(from: Double, to: Double, incomingVelocity: Float) {
        initialValue = from
        targetValue = to
        currentValue = from
        elapsedSec = 0f
        if (abs(to - from) < 1e-5 && abs(incomingVelocity) < 1e-3f) {
            snapTo(to)
            return
        }
        val sampleDt = minOf(0.001f, durationSec)
        val nativeStartVel = if (sampleDt > 0f) {
            val span = (to - from).toFloat()
            val startVal = span * FastOutSlowInBezier.transform(0f)
            val nextVal = span * FastOutSlowInBezier.transform((sampleDt / durationSec).coerceIn(0f, 1f))
            (nextVal - startVal) / sampleDt
        } else {
            0f
        }
        velocityCorrection = incomingVelocity - nativeStartVel
        currentVelocity = incomingVelocity
        active = true
    }

    fun step(dtSec: Float): Boolean {
        if (!active) return false
        if (dtSec <= 0f) return true
        elapsedSec += dtSec
        val t = (elapsedSec / durationSec).coerceIn(0f, 1f)
        if (t >= 1f) {
            currentValue = targetValue
            currentVelocity = 0f
            active = false
            return false
        }
        val span = targetValue - initialValue
        val nativeVal = initialValue + span * FastOutSlowInBezier.transform(t)
        val oneMinusT = 1f - t
        currentValue = nativeVal + velocityCorrection * durationSec * t * oneMinusT * oneMinusT

        val nativeVel = estimateNativeVelocity(t, span)
        currentVelocity = nativeVel + velocityCorrection * oneMinusT * (1f - 3f * t)
        return true
    }

    private fun estimateNativeVelocity(t: Float, span: Double): Float {
        val eps = 0.001f
        val t0 = (t - eps).coerceAtLeast(0f)
        val t1 = (t + eps).coerceAtMost(1f)
        val dt = (t1 - t0) * durationSec
        if (dt <= 0f) return 0f
        val v0 = FastOutSlowInBezier.transform(t0)
        val v1 = FastOutSlowInBezier.transform(t1)
        return ((v1 - v0) * span / dt).toFloat()
    }
}

/**
 * 移植自 Accompanist v2 的歌词滚动物理控制器：
 * - 当前行及上方已唱行紧贴 650ms FastOutSlowIn 领跑者精准落位；
 * - 焦点下方的待唱行通过 240Hz 耦合弹簧链（coupling = 0.65）逐行传导波浪；
 * - 强调度（0..1）继续通过独立的二阶阻尼弹簧平滑过渡；
 * - 内部采用原始类型数组维护可见窗口，零每帧装箱分配。
 */
internal class LyricV2ScrollController(
    private val config: LyricV2ScrollChainConfig = LyricV2ScrollChainConfig(),
) {
    private val followCurve = LyricFollowRetargetCurve(config.scrollDurationMs)

    private var positions = DoubleArray(0)
    private var velocities = FloatArray(0)
    private var stiffnessTable = FloatArray(0)
    private var dampingTable = FloatArray(0)
    private var upwardDampingTable = FloatArray(0)

    private val emphasisStates = HashMap<Int, SpringState>(32)

    private var first = 0
    private var end = 0
    private var base = 0.0
    private var limit = DEFAULT_OFFSET_LIMIT
    private var focus = -1
    private var selectedLineIndex = -1
    private var chainActive = false

    val hasActiveAnimation: Boolean
        get() {
            if (followCurve.active || chainActive) return true
            for (state in emphasisStates.values) {
                if (!state.isSettled) return true
            }
            return false
        }

    fun anchorIndex(fallback: Int): Int {
        if (focus < 0) return fallback
        return base.roundToInt().coerceAtLeast(0)
    }

    fun reset(currentIndex: Int) {
        followCurve.snapTo(currentIndex.coerceAtLeast(0).toDouble())
        emphasisStates.clear()
        first = 0
        end = 0
        base = currentIndex.coerceAtLeast(0).toDouble()
        focus = currentIndex
        selectedLineIndex = currentIndex
        chainActive = false
    }

    fun snapTo(
        currentIndex: Int,
        selectedIndex: Int = currentIndex,
        totalRows: Int = positions.size,
        visibleStart: Int = (currentIndex - DEFAULT_RETAIN_RADIUS).coerceAtLeast(0),
        visibleEnd: Int = currentIndex + DEFAULT_RETAIN_RADIUS,
    ) {
        if (currentIndex < 0 || totalRows <= 0) {
            reset(-1)
            return
        }
        ensureCapacity(totalRows)
        val clampedFocus = currentIndex.coerceIn(0, totalRows - 1)
        val retainFrom = visibleStart.coerceIn(0, totalRows - 1)
        val retainUntil = (visibleEnd + 1).coerceIn(retainFrom, totalRows)
        base = clampedFocus.toDouble()
        focus = clampedFocus
        selectedLineIndex = selectedIndex
        first = retainFrom
        end = retainUntil
        for (i in first until end) {
            positions[i] = base
            velocities[i] = 0f
        }
        chainActive = false
        followCurve.snapTo(base)
        for ((idx, state) in emphasisStates) {
            state.snapTo(if (idx == selectedIndex) 1f else 0f)
        }
    }

    fun updateTarget(
        nextCurrentIndex: Int,
        nextSelectedIndex: Int = nextCurrentIndex,
        animate: Boolean = true,
        totalRows: Int = positions.size,
        visibleStart: Int = (nextCurrentIndex - DEFAULT_RETAIN_RADIUS).coerceAtLeast(0),
        visibleEnd: Int = nextCurrentIndex + DEFAULT_RETAIN_RADIUS,
    ) {
        if (nextCurrentIndex < 0 || totalRows <= 0) {
            reset(-1)
            return
        }
        val clampedFocus = nextCurrentIndex.coerceIn(0, totalRows - 1)
        if (!animate || focus < 0 || positions.isEmpty()) {
            snapTo(clampedFocus, nextSelectedIndex, totalRows, visibleStart, visibleEnd)
            return
        }

        ensureCapacity(totalRows)
        val deltaFromBase = clampedFocus.toDouble() - base
        if (abs(deltaFromBase) > MAX_ANIMATED_JUMP_ROWS) {
            val sign = if (deltaFromBase > 0) 1.0 else -1.0
            val rebased = (clampedFocus.toDouble() - sign * REBASE_JUMP_DISTANCE)
                .coerceIn(0.0, (totalRows - 1).toDouble())
            rebaseWindow(rebased)
            followCurve.snapTo(base)
        }

        val retainFrom = minOf(visibleStart, clampedFocus, base.roundToInt())
            .minus(RETAIN_PADDING_ROWS)
            .coerceIn(0, totalRows - 1)
        val retainUntil = (maxOf(visibleEnd, clampedFocus, base.roundToInt()) + RETAIN_PADDING_ROWS + 1)
            .coerceIn(retainFrom, totalRows)
        retain(retainFrom, retainUntil)

        val scrollVel = if (followCurve.active) followCurve.currentVelocity else 0f
        focusAt(clampedFocus, scrollVel)

        val targetDouble = clampedFocus.toDouble()
        val targetChanged = abs(targetDouble - followCurve.targetValue) > 1e-4
        val needStart = targetChanged || (!followCurve.active && abs(targetDouble - base) > 1e-4)
        if (needStart) {
            followCurve.start(base, targetDouble, scrollVel)
        }

        updateEmphasisTargets(nextSelectedIndex, clampedFocus, retainFrom, retainUntil - 1)
    }

    fun step(dtMs: Float): Boolean {
        if (dtMs <= 0f || focus < 0) return false
        val dtSec = (dtMs / 1000f).coerceIn(0f, MAX_STEP_SEC)

        if (followCurve.active) {
            followCurve.step(dtSec)
            followScrollTo(followCurve.currentValue)
        }

        if (chainActive && end > first) {
            advanceChain(dtSec)
        }

        var emphasisMoving = false
        for (state in emphasisStates.values) {
            if (state.step(dtSec, EMPHASIS_OMEGA, EMPHASIS_ZETA)) {
                emphasisMoving = true
            }
        }
        return followCurve.active || chainActive || emphasisMoving
    }

    fun scrollPositionForLine(lineIndex: Int, fallbackIndex: Int): Float {
        if (focus < 0) return fallbackIndex.toFloat()
        if (lineIndex in first until end) {
            return positions[lineIndex].toFloat()
        }
        return base.toFloat()
    }

    fun emphasisForLine(lineIndex: Int, selectedIndex: Int): Float {
        val state = emphasisStates[lineIndex]
        if (state != null) return state.value.coerceIn(0f, 1.15f)
        return if (lineIndex == selectedIndex) 1f else 0f
    }

    private fun ensureCapacity(count: Int) {
        if (positions.size >= count && stiffnessTable.size >= count + 1) return
        val newPositions = DoubleArray(count) { base }
        val newVelocities = FloatArray(count)
        val copyLen = minOf(positions.size, count)
        for (i in 0 until copyLen) {
            newPositions[i] = positions[i]
            newVelocities[i] = velocities[i]
        }
        positions = newPositions
        velocities = newVelocities

        val newStiffness = FloatArray(count + 1)
        val newDamping = FloatArray(count + 1)
        val newUpwardDamping = FloatArray(count + 1)
        for (distance in newStiffness.indices) {
            val response = (1f - distance * config.distanceFalloff).coerceIn(config.minResponse, 1f)
            val responsePow = response.pow(0.3f)
            newStiffness[distance] = config.stiffness * response
            newDamping[distance] = config.damping * responsePow
            newUpwardDamping[distance] = config.upwardDamping * responsePow
        }
        stiffnessTable = newStiffness
        dampingTable = newDamping
        upwardDampingTable = newUpwardDamping
    }

    private fun retain(from: Int, until: Int) {
        if (first == from && end == until) return
        for (i in from until until) {
            if (i < first || i >= end) {
                positions[i] = base
                velocities[i] = 0f
            }
        }
        first = from
        end = until
    }

    private fun rebaseWindow(newBase: Double) {
        base = newBase
        for (i in first until end) {
            positions[i] = newBase
            velocities[i] = 0f
        }
        chainActive = false
    }

    private fun directFollowShare(index: Int, focusIndex: Int): Double {
        if (focusIndex < 0) return 0.0
        if (index == focusIndex) return 1.0
        if (index > focusIndex) return 0.0
        val distance = focusIndex - index
        return (config.upwardDirectFollow - (distance - 1) * config.upwardFollowDecay)
            .coerceAtLeast(config.upwardMinFollow)
            .toDouble()
    }

    private fun focusAt(newFocus: Int, scrollVelocity: Float) {
        if (focus == newFocus) return
        if (scrollVelocity != 0f) {
            for (i in first until end) {
                val oldShare = directFollowShare(i, focus)
                val newShare = directFollowShare(i, newFocus)
                if (oldShare != newShare) {
                    velocities[i] += ((oldShare - newShare) * scrollVelocity).toFloat()
                    if (abs(velocities[i]) > VELOCITY_EPSILON) chainActive = true
                }
            }
        }
        focus = newFocus
    }

    private fun followScrollTo(position: Double) {
        val delta = position - base
        if (delta == 0.0) return
        base = position
        var moving = false
        for (i in first until end) {
            val share = directFollowShare(i, focus)
            if (share != 0.0) {
                positions[i] += delta * share
            }
            val offset = (base - positions[i]).toFloat().coerceIn(-limit, limit)
            positions[i] = base - offset
            if (abs(offset) > POSITION_EPSILON || abs(velocities[i]) > VELOCITY_EPSILON) {
                moving = true
            }
        }
        if (moving) chainActive = true
    }

    private fun advanceChain(dtSec: Float) {
        val steps = ceil(dtSec / SUBSTEP_SEC).toInt().coerceAtLeast(1)
        val step = dtSec / steps
        val hasFocusInWindow = focus in first until end
        val belowStart = maxOf(first, focus + 1)
        val aboveEnd = minOf(focus, end)
        val squeezeGuardStart = minOf(focus - 1, end - 2)
        repeat(steps) {
            for (i in end - 1 downTo belowStart) {
                val distance = (i - focus).coerceAtMost(stiffnessTable.lastIndex)
                val neighbour = if (i > first) positions[i - 1] - base else 0.0
                val target = base + neighbour * config.coupling
                integrateRow(i, target, stiffnessTable[distance], dampingTable[distance], step)
            }
            if (hasFocusInWindow) {
                integrateRow(focus, base, stiffnessTable[0], dampingTable[0], step)
            }
            for (i in first until aboveEnd) {
                val distance = (focus - i).coerceAtMost(stiffnessTable.lastIndex)
                val neighbour = if (i + 1 < end) positions[i + 1] - base else 0.0
                val target = base + neighbour * config.coupling
                integrateRow(i, target, stiffnessTable[distance], upwardDampingTable[distance], step)
            }
            for (i in squeezeGuardStart downTo first) {
                val minPos = positions[i + 1] - config.maxUpwardSqueeze
                if (positions[i] < minPos) {
                    positions[i] = minPos
                    if (velocities[i] < velocities[i + 1]) {
                        velocities[i] = velocities[i + 1]
                    }
                }
            }
        }
        var moving = false
        for (i in first until end) {
            if (abs(positions[i] - base) > POSITION_EPSILON || abs(velocities[i]) > VELOCITY_EPSILON) {
                moving = true
                break
            }
        }
        if (!moving) {
            for (i in first until end) {
                positions[i] = base
                velocities[i] = 0f
            }
            chainActive = false
        }
    }

    private fun integrateRow(
        index: Int,
        target: Double,
        k: Float,
        c: Float,
        step: Float,
    ) {
        val accel = -k * (positions[index] - target) - c * velocities[index]
        velocities[index] += (accel * step).toFloat()
        positions[index] += velocities[index] * step
        val disp = positions[index] - base
        if (abs(disp) > limit) {
            positions[index] = base + disp.coerceIn(-limit.toDouble(), limit.toDouble())
            velocities[index] = 0f
        }
    }

    private fun updateEmphasisTargets(
        nextSelectedIndex: Int,
        centerIndex: Int,
        rangeStart: Int,
        rangeEnd: Int,
    ) {
        val prevSelected = selectedLineIndex
        selectedLineIndex = nextSelectedIndex
        val iterator = emphasisStates.entries.iterator()
        while (iterator.hasNext()) {
            val key = iterator.next().key
            if (key < centerIndex - EMPHASIS_PRUNE_RADIUS || key > centerIndex + EMPHASIS_PRUNE_RADIUS) {
                iterator.remove()
            }
        }
        for (idx in rangeStart..rangeEnd) {
            val state = emphasisStates[idx] ?: SpringState(
                initialValue = if (idx == prevSelected) 1f else 0f,
                initialTarget = if (idx == prevSelected) 1f else 0f,
            ).also { emphasisStates[idx] = it }
            state.target = if (idx == nextSelectedIndex) 1f else 0f
        }
        if (nextSelectedIndex >= 0 && emphasisStates[nextSelectedIndex] == null) {
            emphasisStates[nextSelectedIndex] = SpringState(
                initialValue = 0f,
                initialTarget = 1f,
            )
        }
    }

    private companion object {
        const val SUBSTEP_SEC = 1f / 240f
        const val MAX_STEP_SEC = 0.05f
        const val DEFAULT_RETAIN_RADIUS = 10
        const val RETAIN_PADDING_ROWS = 4
        const val EMPHASIS_PRUNE_RADIUS = 24
        const val DEFAULT_OFFSET_LIMIT = 24f
        const val MAX_ANIMATED_JUMP_ROWS = 10.0
        const val REBASE_JUMP_DISTANCE = 6.0
        const val POSITION_EPSILON = 0.0008f
        const val VELOCITY_EPSILON = 0.002f
        const val EMPHASIS_OMEGA = 15f
        const val EMPHASIS_ZETA = 0.8f
    }
}
