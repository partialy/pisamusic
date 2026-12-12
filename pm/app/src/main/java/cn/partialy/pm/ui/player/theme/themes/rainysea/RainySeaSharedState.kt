package cn.partialy.pm.ui.player.theme.themes.rainysea

import cn.partialy.pm.ui.player.theme.model.ThemeBackgroundSpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 暗夜雨海跨层统一状态源（单会话隔离，零运行期 GC 分配）：
 * - 统一维护 { flashIntensity, lightningX, smoothWindRad, smoothDropScale }
 * - 同步驱动背景（天空/积雨云/双闪闪电/透视海面/雨雾）、中景（远中雨幕与水面波纹）与前景（近景雨丝）
 */
class RainySeaSharedState(
    private val rng: Random = Random.Default,
) {
    class CloudItem(
        var x: Float,
        var y: Float,
        var rx: Float,
        var ry: Float,
        var speed: Float,
        var phase: Float,
        var alpha: Float,
        var isDark: Boolean,
    )

    class SeaBandItem(
        val u: Float,
        val depth: Float,
        val phase: Float,
        val freq: Float,
        val speed: Float,
        val segments: Int,
        val seed: Float,
    )

    class RainDropItem(
        var x: Float = 0f,
        var y: Float = 0f,
        var speed: Float = 500f,
        var baseLen: Float = 20f,
        var baseWidth: Float = 1f,
        var baseAlpha: Float = 0.2f,
        var targetY: Float = 0f,
        var depthNorm: Float = 0.5f,
    )

    class RippleItem(
        var active: Boolean = false,
        var x: Float = 0f,
        var y: Float = 0f,
        var depth: Float = 0f,
        var maxRx: Float = 12f,
        var aspect: Float = 0.2f,
        var rings: Int = 1,
        var age: Float = 0f,
        var duration: Float = 1f,
        var splashAlpha: Float = 0.35f,
        var splashH: Float = 5f,
    )

    var width: Int = 0
        private set
    var height: Int = 0
        private set
    var densityScale: Float = 1f
        private set
    var horizonY: Float = 0f
        private set
    var waterH: Float = 0f
        private set
    var time: Float = 0f
        private set

    // 可调参数
    var lightningEnabled: Boolean = true
    var windEnabled: Boolean = true
    var windAngleDeg: Int = 10
    var dropScale: Float = 1.0f
    var foregroundRain: Boolean = true
    var particleDensity: Int = 50

    // 平滑插值状态（跨层共享）
    var smoothWindRad: Float = (10.0 * PI / 180.0).toFloat()
        private set
    var smoothDropScale: Float = 1.0f
        private set

    // 局部云内双闪闪电状态
    var lightningActive: Boolean = false
        private set
    private var lightningElapsed: Float = 0f
    var flashIntensity: Float = 0f
        private set
    var lightningX: Float = 0.5f
        private set
    var lightningY: Float = 0.22f
        private set
    var subX: Float = 0.62f
        private set
    var subY: Float = 0.28f
        private set
    var lightningScale: Float = 1.0f
        private set
    private var nextLightningTimer: Float = 4f + rng.nextFloat() * 7f

    val clouds: Array<CloudItem> = Array(CLOUD_COUNT) { i ->
        CloudItem(
            x = rng.nextFloat(),
            y = randRange(0.02f, 0.56f),
            rx = randRange(0.22f, 0.48f),
            ry = randRange(0.10f, 0.24f),
            speed = randRange(0.0025f, 0.008f),
            phase = randRange(0f, (PI * 2.0).toFloat()),
            alpha = randRange(0.14f, 0.34f),
            isDark = i % 3 == 0,
        )
    }

    val seaBands: Array<SeaBandItem> = Array(SEA_BAND_COUNT) { i ->
        val u = i.toFloat() / (SEA_BAND_COUNT - 1).toFloat()
        val depth = u.toDouble().pow(1.92).toFloat()
        SeaBandItem(
            u = u,
            depth = depth,
            phase = randRange(0f, (PI * 2.0).toFloat()),
            freq = lerp(4.2f, 1.35f, u),
            speed = lerp(0.55f, 1.45f, u),
            segments = lerp(7f, 4f, u).toInt().coerceAtLeast(3),
            seed = randRange(0f, 100f),
        )
    }

    val farDrops: Array<RainDropItem> = Array(MAX_FAR_DROPS) { RainDropItem() }
    val midDrops: Array<RainDropItem> = Array(MAX_MID_DROPS) { RainDropItem() }
    val nearDrops: Array<RainDropItem> = Array(MAX_NEAR_DROPS) { RainDropItem() }
    val ripples: Array<RippleItem> = Array(MAX_RIPPLES) { RippleItem() }

    var activeFarCount: Int = 0
        private set
    var activeMidCount: Int = 0
        private set
    var activeNearCount: Int = 0
        private set
    var activeRippleCount: Int = 0
        private set

    fun configure(background: ThemeBackgroundSpec, density: Int, screenDensity: Float) {
        lightningEnabled = background.rainySeaLightningEnabled
        windEnabled = background.rainySeaWindEnabled
        windAngleDeg = background.rainySeaWindAngleDeg.coerceIn(-28, 28)
        dropScale = background.rainySeaDropScale.coerceIn(0.5f, 2.0f)
        foregroundRain = background.rainySeaForegroundRain
        densityScale = screenDensity.coerceAtLeast(1f)
        val nextDensity = density.coerceIn(0, 75)
        if (nextDensity != particleDensity) {
            particleDensity = nextDensity
            if (width > 1 && height > 1) {
                rebuildRainCounts(randomY = true)
            }
        }
    }

    fun resize(w: Int, h: Int) {
        if (w < 2 || h < 2) return
        val changed = w != width || h != height
        width = w
        height = h
        waterH = max(24f, h * WATER_HEIGHT_RATIO)
        horizonY = h - waterH
        if (changed || activeFarCount == 0) {
            rebuildRainCounts(randomY = true)
        }
    }

    fun triggerLightning() {
        lightningActive = true
        lightningElapsed = 0f
        flashIntensity = 0.05f
        lightningX = randRange(0.18f, 0.82f)
        lightningY = randRange(0.08f, 0.34f)
        subX = (lightningX + randRange(-0.18f, 0.18f)).coerceIn(0.1f, 0.9f)
        subY = (lightningY + randRange(-0.06f, 0.12f)).coerceIn(0.06f, 0.44f)
        lightningScale = randRange(0.85f, 1.25f)
        nextLightningTimer = randRange(LIGHTNING_MIN_INTERVAL, LIGHTNING_MAX_INTERVAL)
    }

    fun step(rawDt: Float, activeMotion: Boolean) {
        if (width < 2 || height < 2) return
        val dt = rawDt.coerceIn(0f, 0.05f)
        if (dt <= 0f) return

        val targetWindRad = ((if (windEnabled) windAngleDeg else 0) * PI / 180.0).toFloat()
        smoothWindRad += (targetWindRad - smoothWindRad) * min(1f, dt * 6f)
        smoothDropScale += (dropScale - smoothDropScale) * min(1f, dt * 8f)

        updateLightning(dt, activeMotion && lightningEnabled)

        if (!activeMotion) {
            stepRipples(dt)
            return
        }

        time += dt

        val cloudWind = 1f + sin(smoothWindRad.toDouble()).toFloat() * 3.2f
        for (i in clouds.indices) {
            clouds[i].x += clouds[i].speed * cloudWind * dt
        }

        stepRipples(dt)
        stepRainPool(farDrops, activeFarCount, LAYER_FAR, dt, 0.14f)
        stepRainPool(midDrops, activeMidCount, LAYER_MID, dt, 0.34f)
        if (foregroundRain) {
            stepRainPool(nearDrops, activeNearCount, LAYER_NEAR, dt, 0.55f)
        }
    }

    private fun rebuildRainCounts(randomY: Boolean) {
        val ratio = if (particleDensity <= 0) 0.65f else (particleDensity / 50f).coerceIn(0.25f, 1.35f)
        activeFarCount = (110f * ratio).roundToInt().coerceIn(24, MAX_FAR_DROPS)
        activeMidCount = (88f * ratio).roundToInt().coerceIn(20, MAX_MID_DROPS)
        activeNearCount = (22f * ratio).roundToInt().coerceIn(8, MAX_NEAR_DROPS)

        for (i in 0 until activeFarCount) resetRainDrop(farDrops[i], LAYER_FAR, randomY)
        for (i in 0 until activeMidCount) resetRainDrop(midDrops[i], LAYER_MID, randomY)
        for (i in 0 until activeNearCount) resetRainDrop(nearDrops[i], LAYER_NEAR, randomY)
    }

    private fun resetRainDrop(drop: RainDropItem, layer: Int, randomY: Boolean) {
        val w = width.toFloat().coerceAtLeast(100f)
        val h = height.toFloat().coerceAtLeast(100f)
        val pxScale = (densityScale * 0.55f).coerceIn(0.85f, 1.85f)
        val depthNorm: Float
        val speed: Float
        val baseLen: Float
        val baseWidth: Float
        val baseAlpha: Float
        val targetY: Float

        when (layer) {
            LAYER_FAR -> {
                depthNorm = randRange(0.02f, 0.32f)
                speed = randRange(360f, 520f) * pxScale
                baseLen = randRange(14f, 24f) * pxScale
                baseWidth = randRange(0.55f, 0.85f) * pxScale
                baseAlpha = randRange(0.08f, 0.17f)
                targetY = horizonY + depthNorm.toDouble().pow(1.7).toFloat() * waterH
            }
            LAYER_MID -> {
                depthNorm = randRange(0.25f, 0.78f)
                speed = randRange(680f, 960f) * pxScale
                baseLen = randRange(26f, 46f) * pxScale
                baseWidth = randRange(0.85f, 1.35f) * pxScale
                baseAlpha = randRange(0.16f, 0.30f)
                targetY = horizonY + depthNorm.toDouble().pow(1.65).toFloat() * waterH
            }
            else -> {
                depthNorm = randRange(0.72f, 1.0f)
                speed = randRange(1120f, 1520f) * pxScale
                baseLen = randRange(50f, 82f) * pxScale
                baseWidth = randRange(1.35f, 2.1f) * pxScale
                baseAlpha = randRange(0.11f, 0.21f)
                targetY = if (rng.nextFloat() < 0.48f) {
                    horizonY + depthNorm.toDouble().pow(1.5).toFloat() * waterH
                } else {
                    h + 120f * pxScale
                }
            }
        }

        val margin = w * 0.35f
        drop.x = randRange(-margin, w + margin)
        drop.y = if (randomY) randRange(-120f, targetY) else randRange(-140f, -15f)
        drop.speed = speed
        drop.baseLen = baseLen
        drop.baseWidth = baseWidth
        drop.baseAlpha = baseAlpha
        drop.targetY = targetY
        drop.depthNorm = depthNorm
    }

    private fun spawnRipple(x: Float, y: Float) {
        var slot: RippleItem? = null
        for (i in ripples.indices) {
            if (!ripples[i].active) {
                slot = ripples[i]
                break
            }
        }
        if (slot == null) return
        val depth = ((y - horizonY) / max(1f, waterH)).coerceIn(0f, 1f)
        val pxScale = (densityScale * 0.55f).coerceIn(0.85f, 1.85f)
        val scale = smoothDropScale * pxScale
        slot.active = true
        slot.x = x
        slot.y = y
        slot.depth = depth
        slot.maxRx = lerp(9f, 42f, depth.toDouble().pow(0.85).toFloat()) * randRange(0.82f, 1.22f) * scale
        slot.aspect = lerp(0.14f, 0.29f, depth)
        slot.rings = if (rng.nextFloat() < 0.58f) 2 else 1
        slot.age = 0f
        slot.duration = lerp(0.65f, 1.35f, depth) * randRange(0.85f, 1.15f)
        slot.splashAlpha = lerp(0.28f, 0.52f, depth)
        slot.splashH = lerp(2.5f, 9.5f, depth) * scale
    }

    private fun stepRipples(dt: Float) {
        var count = 0
        for (i in ripples.indices) {
            val rp = ripples[i]
            if (!rp.active) continue
            rp.age += dt
            if (rp.age >= rp.duration) {
                rp.active = false
            } else {
                count++
            }
        }
        activeRippleCount = count
    }

    private fun stepRainPool(
        pool: Array<RainDropItem>,
        count: Int,
        layer: Int,
        dt: Float,
        rippleProb: Float,
    ) {
        val sinA = sin(smoothWindRad.toDouble()).toFloat()
        val cosA = cos(smoothWindRad.toDouble()).toFloat()
        val windSpeedBoost = 1f + abs(sinA) * 0.55f
        val scale = smoothDropScale
        val w = width.toFloat()
        val h = height.toFloat()
        val margin = w * 0.35f

        for (i in 0 until count) {
            val r = pool[i]
            val spd = r.speed * windSpeedBoost * (0.85f + scale * 0.15f)
            r.x += sinA * spd * dt
            r.y += cosA * spd * dt

            val len = r.baseLen * (0.68f + scale * 0.36f) * (1f + abs(sinA) * 0.25f)
            val tx = r.x - sinA * len
            val ty = r.y - cosA * len

            if (r.y >= r.targetY) {
                if (r.targetY < h && r.x >= 0f && r.x <= w && rng.nextFloat() < rippleProb) {
                    val ratio = ((r.targetY - ty) / max(0.001f, r.y - ty)).coerceIn(0f, 1f)
                    val hitX = tx + (r.x - tx) * ratio
                    spawnRipple(hitX, r.targetY)
                }
                resetRainDrop(r, layer, randomY = false)
                continue
            }

            if (r.x < -margin) r.x += w + margin * 2f
            else if (r.x > w + margin) r.x -= w + margin * 2f
        }
    }

    private fun updateLightning(dt: Float, allowAutoTrigger: Boolean) {
        if (lightningActive) {
            lightningElapsed += dt
            val t = lightningElapsed
            flashIntensity = when {
                t < 0.04f -> t / 0.04f
                t < 0.13f -> lerp(1.0f, 0.16f, (t - 0.04f) / 0.09f)
                t < 0.18f -> lerp(0.16f, 0.64f, (t - 0.13f) / 0.05f)
                t < 1.25f -> (0.64 * exp(-((t - 0.18) * 4.8))).toFloat()
                else -> {
                    lightningActive = false
                    0f
                }
            }
        } else {
            flashIntensity = 0f
            if (allowAutoTrigger) {
                nextLightningTimer -= dt
                if (nextLightningTimer <= 0f) {
                    triggerLightning()
                }
            }
        }
    }

    private fun randRange(minVal: Float, maxVal: Float): Float =
        minVal + rng.nextFloat() * (maxVal - minVal)

    companion object {
        const val WATER_HEIGHT_RATIO = 0.29f
        const val LIGHTNING_MIN_INTERVAL = 6f
        const val LIGHTNING_MAX_INTERVAL = 18f
        const val CLOUD_COUNT = 14
        const val SEA_BAND_COUNT = 34
        const val MAX_FAR_DROPS = 160
        const val MAX_MID_DROPS = 130
        const val MAX_NEAR_DROPS = 34
        const val MAX_RIPPLES = 80

        const val LAYER_FAR = 0
        const val LAYER_MID = 1
        const val LAYER_NEAR = 2

        internal fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }
}
