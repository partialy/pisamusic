package cn.partialy.pm.ui.player.theme.themes.water

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * 提炼自迷你播放器气泡水的单道折射水波物理模型（100% 纯 JVM 可单测）：
 * - 并发上限 MAX_RIPPLES = 4，超出复用最旧实例
 * - 包含落点惊起微泡、波前半径非线性扩散（1 - (1-t)^2.75）、定向受光高光计算及气泡柔推冲量
 */
class WaterRipplePhysics(
    private val random: Random = Random.Default,
) {
    class RippleSpark {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var radius: Float = 1.5f
        var life: Float = 0f
        var maxLife: Float = 1f
    }

    class Ripple {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var elapsedMs: Float = 0f
        var durationMs: Float = DEFAULT_DURATION_MS
        var maxRadius: Float = 300f
        var prevRadius: Float = 6f
        var currentRadius: Float = 6f
        var alpha: Float = 0f
        val sparks: Array<RippleSpark> = Array(SPARKS_PER_RIPPLE) { RippleSpark() }

        val progress: Float
            get() = if (durationMs <= 0f) 1f else (elapsedMs / durationMs).coerceIn(0f, 1f)
    }

    private val pool = Array(MAX_RIPPLES) { Ripple() }
    private var nextReuseCursor = 0

    fun activeRipples(): List<Ripple> = pool.filter { it.active }

    fun activeCount(): Int = pool.count { it.active }

    fun spawn(x: Float, y: Float, canvasWidth: Float, canvasHeight: Float, density: Float) {
        val slot = pool.firstOrNull { !it.active } ?: pool[nextReuseCursor % MAX_RIPPLES].also {
            nextReuseCursor = (nextReuseCursor + 1) % MAX_RIPPLES
        }
        val safeDensity = density.coerceAtLeast(1f)
        val maxDim = max(canvasWidth, canvasHeight).coerceAtLeast(120f * safeDensity)
        slot.active = true
        slot.x = x
        slot.y = y
        slot.elapsedMs = 0f
        slot.durationMs = DEFAULT_DURATION_MS
        slot.maxRadius = maxDim * 0.42f
        slot.prevRadius = 6f * safeDensity
        slot.currentRadius = 6f * safeDensity
        slot.alpha = 0f

        for (sp in slot.sparks) {
            val angle = random.nextFloat() * (PI * 2.0).toFloat()
            val speed = (14f + random.nextFloat() * 26f) * safeDensity
            sp.active = true
            sp.x = x
            sp.y = y
            sp.vx = cos(angle.toDouble()).toFloat() * speed
            sp.vy = sin(angle.toDouble()).toFloat() * speed - 24f * safeDensity
            sp.radius = (1.2f + random.nextFloat() * 1.9f) * safeDensity
            sp.life = 0f
            sp.maxLife = 0.7f + random.nextFloat() * 0.65f
        }
    }

    fun step(dtSeconds: Float, density: Float) {
        if (dtSeconds <= 0f) return
        val dtMs = dtSeconds * 1000f
        val safeDensity = density.coerceAtLeast(1f)
        val startR = 6f * safeDensity
        val sparkDrag = kotlin.math.exp((-dtSeconds * 2.5f).toDouble()).toFloat()

        for (rp in pool) {
            if (!rp.active) continue
            rp.elapsedMs += dtMs
            if (rp.elapsedMs >= rp.durationMs) {
                rp.active = false
                continue
            }
            val t = rp.progress
            val ease = 1f - (1f - t).toDouble().pow(2.75).toFloat()
            rp.prevRadius = rp.currentRadius
            rp.currentRadius = startR + (rp.maxRadius - startR) * ease
            rp.alpha = min(1f, t / 0.12f) * (1f - t).toDouble().pow(1.55).toFloat()

            for (sp in rp.sparks) {
                if (!sp.active) continue
                sp.life += dtSeconds
                if (sp.life >= sp.maxLife) {
                    sp.active = false
                    continue
                }
                sp.x += sp.vx * dtSeconds
                sp.y += sp.vy * dtSeconds
                sp.vx *= sparkDrag
            }
        }
    }

    /**
     * 计算当前所有活跃水波对位于 (px, py) 的气泡施加的柔推速度增量 (dvx, dvy)。
     */
    fun computeBubblePush(
        px: Float,
        py: Float,
        bubbleTier: Int,
        density: Float,
        outVelocityDelta: FloatArray,
    ) {
        var dvx = 0f
        var dvy = 0f
        val safeDensity = density.coerceAtLeast(1f)
        val bandBack = 8f * safeDensity
        val bandFront = 10f * safeDensity

        for (rp in pool) {
            if (!rp.active) continue
            val t = rp.progress
            if (t >= 0.85f) continue
            val dx = px - rp.x
            val dy = py - rp.y
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (dist > 2f * safeDensity &&
                dist >= rp.prevRadius - bandBack &&
                dist <= rp.currentRadius + bandFront
            ) {
                val strength = (1f - t).toDouble().pow(1.2).toFloat()
                val impulse = (26f + bubbleTier * 10f) * safeDensity * strength
                dvx += (dx / dist) * impulse
                dvy += (dy / dist) * impulse * 0.5f - 8f * safeDensity * strength
            }
        }
        outVelocityDelta[0] = dvx
        outVelocityDelta[1] = dvy
    }

    fun clear() {
        for (rp in pool) {
            rp.active = false
            for (sp in rp.sparks) sp.active = false
        }
    }

    companion object {
        const val MAX_RIPPLES = 4
        const val SPARKS_PER_RIPPLE = 6
        const val DEFAULT_DURATION_MS = 1380f
        const val LIGHT_ANGLE_RAD = (-PI * 0.72).toFloat()

        /**
         * 计算折射水波在角度 angleRad 处的定向主光与对侧反光强度。
         */
        fun directionalHighlight(angleRad: Float): Pair<Float, Float> {
            val d1 = max(0f, cos((angleRad - LIGHT_ANGLE_RAD).toDouble()).toFloat()).toDouble().pow(2.2).toFloat()
            val d2 = max(0f, cos((angleRad - (LIGHT_ANGLE_RAD + PI.toFloat())).toDouble()).toFloat()).toDouble().pow(2.8).toFloat() * 0.45f
            return d1 to d2
        }
    }
}
