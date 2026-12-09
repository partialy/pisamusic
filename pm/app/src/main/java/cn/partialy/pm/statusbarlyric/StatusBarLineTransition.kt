package cn.partialy.pm.statusbarlyric

import kotlin.math.abs
import kotlin.math.exp

internal object StatusBarLineTransition {
    const val DURATION_MS = 240L
    const val TRAVEL_DP = 8f
    data class Layer(val offsetYDp: Float, val alpha: Float, val scale: Float)
    data class Frame(val old: Layer, val new: Layer)

    fun frame(elapsedMs: Long): Frame {
        val p = (elapsedMs / DURATION_MS.toFloat()).coerceIn(0f, 1f)
        val inverse = 1f - p
        val t = 1f - inverse * inverse * inverse
        return Frame(Layer(-TRAVEL_DP * t, 1f - t, 1f - 0.02f * t),
            Layer(TRAVEL_DP * (1f - t), t, 0.94f + 0.06f * t))
    }

    fun cameraTarget(totalWidth: Float, viewport: Float, focusX: Float): Float =
        if (totalWidth <= viewport) (viewport - totalWidth) / 2f
        else (viewport / 2f - focusX).coerceIn(viewport - totalWidth, 0f)

    fun smoothCamera(current: Float, target: Float, dtMs: Long): Float {
        if (dtMs <= 0L) return current
        if (dtMs >= 500L) return target
        val next = current + (target - current) * (1f - exp(-0.012f * dtMs))
        return if (abs(next - target) < 0.25f) target else next
    }

    fun isNaturalAdvance(oldIndex: Int, nextIndex: Int, previousPosition: Long, position: Long,
        wallDeltaMs: Long, speed: Float, nextStartMs: Long, sameEpoch: Boolean,
        previewWrap: Boolean = false): Boolean {
        if (!sameEpoch || wallDeltaMs < 0L) return false
        if (previewWrap) return wallDeltaMs <= 500L
        if (nextIndex != oldIndex + 1 || position < nextStartMs || previousPosition >= nextStartMs) return false
        val delta = position - previousPosition
        val safeSpeed = speed.coerceAtLeast(0.01f)
        return delta >= 0 && position - nextStartMs <= 180f + 200f * safeSpeed &&
            abs(delta - wallDeltaMs * safeSpeed) <= 180f
    }
}
