package cn.partialy.pm.statusbarlyric

import kotlin.math.abs
import kotlin.math.exp

internal object StatusBarLineTransition {
    const val DURATION_MS = 320L
    const val TRAVEL_DP = 8f
    data class Layer(val offsetYDp: Float, val alpha: Float, val scale: Float)
    data class Frame(val old: Layer, val new: Layer)

    fun frame(elapsedMs: Long): Frame {
        val p = (elapsedMs / DURATION_MS.toFloat()).coerceIn(0f, 1f)
        val outPos = easeOutQuart(p)
        val outAlphaP = (p / 0.72f).coerceIn(0f, 1f)
        val outLayer = Layer(
            offsetYDp = -TRAVEL_DP * outPos,
            alpha = 1f - smoothstep(outAlphaP),
            scale = 1f - 0.03f * outPos,
        )
        val inP = ((p - 0.08f) / 0.92f).coerceIn(0f, 1f)
        val inPos = easeOutQuart(inP)
        val inAlphaP = (inP / 0.65f).coerceIn(0f, 1f)
        val inLayer = Layer(
            offsetYDp = TRAVEL_DP * (1f - inPos),
            alpha = smoothstep(inAlphaP),
            scale = 0.95f + 0.05f * inPos,
        )
        return Frame(outLayer, inLayer)
    }

    private fun easeOutQuart(x: Float): Float {
        val inv = 1f - x.coerceIn(0f, 1f)
        val inv2 = inv * inv
        return 1f - inv2 * inv2
    }

    private fun smoothstep(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun cameraTarget(totalWidth: Float, viewport: Float, focusX: Float): Float =
        if (totalWidth <= viewport) (viewport - totalWidth) / 2f
        else (viewport / 2f - focusX).coerceIn(viewport - totalWidth, 0f)

    fun smoothCamera(current: Float, target: Float, dtMs: Float): Float {
        if (dtMs <= 0f) return current
        if (dtMs >= 500f) return target
        val next = current + (target - current) * (1f - exp(-0.014f * dtMs))
        return if (abs(next - target) < 0.2f) target else next
    }

    fun smoothCamera(current: Float, target: Float, dtMs: Long): Float =
        smoothCamera(current, target, dtMs.toFloat())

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
