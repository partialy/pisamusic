package cn.partialy.pm.ui.player.theme.render.particle

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.render.EffectRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import cn.partialy.pm.ui.player.theme.themes.water.WaterRipplePhysics
import cn.partialy.pm.ui.player.theme.themes.winter.SnowflakeDrawer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 落雪命中冻结按钮时的碰撞目标描述（由宿主按当前可见冻结按钮外接圆供应）。
 */
data class SnowButtonTarget(
    val centerX: Float,
    val centerY: Float,
    val radius: Float,
    val onSnowHit: (hitX: Float, hitY: Float, snowDelta: Float) -> Unit,
)

/**
 * 通用声明式粒子引擎：
 * - 单一固定容量 ParticlePool 支撑 5 种粒子预设（bubbles / snow 四级雪花 / leaves / rain / stardust）
 * - 气泡支持联动 WaterRipplePhysics 点击水波柔推
 * - 雪花支持对冻结态按钮做粗略碰撞检测，命中后累加积雪并触发微闪碎冰回调
 */
class ParticleFieldRenderer(
    private val preset: ParticlePresetId,
    private val random: Random = Random.Default,
) : EffectRenderer {
    override val rendererId: String = "particle-field:${preset.id}"

    private val pool = ParticlePool(ParticlePool.DEFAULT_CAPACITY)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val leafPath = Path()
    private val pushScratch = FloatArray(2)

    private var width: Int = 0
    private var height: Int = 0
    private var density: Float = 1f
    private var targetDensityCount: Int = 36
    private var speedMultiplier: Float = 1f
    private var windBias: Float = 0f
    private var elapsed: Float = 0f
    private var initializedPool: Boolean = false

    /** 可选：挂接外部水波物理以推动上浮气泡（气泡水主题使用）。 */
    var ripplePhysicsProvider: (() -> WaterRipplePhysics?)? = null

    /** 可选：挂接当前可见冻结按钮碰撞目标（冬日冰冻按钮落雪互动使用）。 */
    var snowButtonTargetsProvider: (() -> List<SnowButtonTarget>)? = null

    override fun onAttach(context: RendererAttachContext) {
        density = context.density.coerceAtLeast(1f)
        val spec = context.plan.particles
        targetDensityCount = spec.density.coerceIn(0, pool.capacity)
        speedMultiplier = spec.speed.coerceIn(0.4f, 2.0f)
        windBias = spec.wind.coerceIn(-2.0f, 2.0f)
        pool.setActiveCount(targetDensityCount)
        initializedPool = false
        if (width > 0 && height > 0) {
            seedAllParticles()
        }
    }

    override fun onResize(width: Int, height: Int) {
        val changed = this.width != width || this.height != height
        this.width = width
        this.height = height
        if (changed && width > 0 && height > 0) {
            seedAllParticles()
        }
    }

    override fun onEvent(event: ThemePlaybackEvent) {
        // 粒子本身通过 ripplePhysicsProvider 协同，不直接重复维护第二套水波池
    }

    override fun update(state: ThemeRenderState) {
        if (preset == ParticlePresetId.NONE || width <= 0 || height <= 0) return
        if (!initializedPool) seedAllParticles()
        if (state.reduceMotion) return

        val dt = state.deltaSeconds
        if (dt <= 0f) return
        val motionScale = 0.22f + 0.78f * state.flowFactor
        val scaledDt = dt * motionScale
        elapsed += scaledDt

        val w = width.toFloat()
        val h = height.toFloat()
        val effectiveSpeed = speedMultiplier * motionScale
        val drag = exp((-dt * 2.6f).toDouble()).toFloat()
        val ripples = if (preset == ParticlePresetId.BUBBLES) ripplePhysicsProvider?.invoke() else null
        val snowTargets = if (preset == ParticlePresetId.SNOW) snowButtonTargetsProvider?.invoke().orEmpty() else emptyList()

        pool.forEachActive { _, p ->
            if (!p.active) initParticle(p, randomY = true)
            p.age += scaledDt

            when (preset) {
                ParticlePresetId.BUBBLES -> {
                    if (ripples != null && ripples.activeCount() > 0) {
                        ripples.computeBubblePush(p.x, p.y, p.tier, density, pushScratch)
                        p.vx += pushScratch[0]
                        p.vy += pushScratch[1]
                    }
                    p.baseX += p.vx * dt
                    p.y -= (p.speed * effectiveSpeed - p.vy) * dt
                    p.vx *= drag
                    p.vy *= drag
                    p.x = p.baseX + sin(p.age * p.swayFreq + p.phase) * p.swayAmp
                    if (p.y < -p.radius - 8f * density || p.baseX < -30f * density || p.baseX > w + 30f * density) {
                        initParticle(p, randomY = false)
                    }
                }

                ParticlePresetId.SNOW -> {
                    val gust = (sin(elapsed * 0.28).toFloat() * 10f + windBias * 14f) * density
                    p.baseX += gust * (0.25f + p.tier * 0.25f) * effectiveSpeed * dt
                    if (p.baseX > w + 18f * density) p.baseX -= w + 36f * density
                    if (p.baseX < -18f * density) p.baseX += w + 36f * density
                    p.y += p.speed * effectiveSpeed * dt
                    p.rotation += p.rotationSpeed * effectiveSpeed * dt
                    p.x = p.baseX + sin(p.age * p.swayFreq + p.phase) * p.swayAmp

                    var landed = false
                    if (snowTargets.isNotEmpty() && p.y > h * 0.52f) {
                        for (target in snowTargets) {
                            val dx = p.x - target.centerX
                            val dy = p.y - (target.centerY - target.radius * 0.62f)
                            if (abs(dx) < target.radius * 0.92f &&
                                dy >= -4f * density &&
                                dy <= 10f * density
                            ) {
                                val delta = if (p.tier == 2) 0.08f else 0.04f
                                target.onSnowHit(p.x, target.centerY - target.radius + density, delta)
                                initParticle(p, randomY = false)
                                landed = true
                                break
                            }
                        }
                    }
                    if (!landed && p.y > h + p.radius + 12f * density) {
                        initParticle(p, randomY = false)
                    }
                }

                ParticlePresetId.LEAVES -> {
                    p.y += p.speed * effectiveSpeed * dt
                    p.rotation += p.rotationSpeed * effectiveSpeed * dt
                    p.baseX += windBias * 12f * density * effectiveSpeed * dt
                    p.x = p.baseX + sin(p.age * p.swayFreq + p.phase) * p.swayAmp
                    if (p.y > h + 20f * density) {
                        initParticle(p, randomY = false)
                    }
                }

                ParticlePresetId.RAIN -> {
                    p.x -= p.speed * 0.22f * effectiveSpeed * dt
                    p.y += p.speed * effectiveSpeed * dt
                    if (p.y > h + 24f * density || p.x < -30f * density) {
                        initParticle(p, randomY = false)
                    }
                }

                ParticlePresetId.STARDUST -> {
                    p.y -= p.speed * effectiveSpeed * dt
                    p.x = p.baseX + sin(p.age * p.swayFreq + p.phase) * p.swayAmp
                    if (p.y < -6f * density) {
                        p.y = h + 6f * density
                        p.baseX = random.nextFloat() * w
                    }
                }

                ParticlePresetId.NONE -> Unit
            }
        }
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        if (preset == ParticlePresetId.NONE || width <= 0 || height <= 0) return
        if (!initializedPool) seedAllParticles()
        val h = height.toFloat()

        pool.forEachActive { _, p ->
            if (!p.active) return@forEachActive
            when (preset) {
                ParticlePresetId.BUBBLES -> drawBubble(canvas, p, h)
                ParticlePresetId.SNOW -> drawSnowflake(canvas, p)
                ParticlePresetId.LEAVES -> drawLeaf(canvas, p)
                ParticlePresetId.RAIN -> drawRaindrop(canvas, p)
                ParticlePresetId.STARDUST -> drawStardust(canvas, p)
                ParticlePresetId.NONE -> Unit
            }
        }
    }

    override fun release() {
        pool.clear()
        initializedPool = false
        ripplePhysicsProvider = null
        snowButtonTargetsProvider = null
    }

    private fun drawBubble(canvas: Canvas, p: ParticlePool.Particle, heightPx: Float) {
        val topFade = min(1f, max(0f, (p.y - 10f * density) / (heightPx * 0.16f).coerceAtLeast(1f)))
        val a = p.alpha * topFade
        if (a <= 0.02f) return

        if (p.tier == 0) {
            fillPaint.color = Color.argb((a * 140f).roundToInt().coerceIn(0, 255), 224, 248, 255)
            canvas.drawCircle(p.x, p.y, p.radius, fillPaint)
            return
        }
        fillPaint.color = Color.argb((a * 48f).roundToInt().coerceIn(0, 255), 125, 211, 252)
        canvas.drawCircle(p.x, p.y, p.radius, fillPaint)

        strokePaint.strokeWidth = (if (p.tier == 2) 1.15f else 0.85f) * density
        strokePaint.color = Color.argb((a * 158f).roundToInt().coerceIn(0, 255), 224, 248, 255)
        canvas.drawCircle(p.x, p.y, p.radius, strokePaint)

        // 左上镜面高光亮点
        fillPaint.color = Color.argb((a * 224f).roundToInt().coerceIn(0, 255), 255, 255, 255)
        canvas.drawCircle(
            p.x - p.radius * 0.35f,
            p.y - p.radius * 0.35f,
            max(0.8f * density, p.radius * 0.23f),
            fillPaint,
        )
    }

    private fun drawSnowflake(canvas: Canvas, p: ParticlePool.Particle) {
        val tw = 0.72f + 0.28f * sin(elapsed * p.twinkleSpeed + p.phase)
        val a = (p.alpha * tw).coerceIn(0f, 1f)
        if (a <= 0.02f) return

        when (p.tier) {
            2 -> {
                // 二级分叉精细六角冰晶 + 柔和中心微晕
                fillPaint.color = Color.argb((a * 54f).roundToInt(), 204, 238, 255)
                canvas.drawCircle(p.x, p.y, p.radius * 1.35f, fillPaint)

                canvas.save()
                canvas.translate(p.x, p.y)
                canvas.rotate(Math.toDegrees(p.rotation.toDouble()).toFloat())
                SnowflakeDrawer.drawSnowflake(
                    canvas = canvas,
                    radius = p.radius,
                    strokeWidth = 0.8f * density,
                    color = Color.argb((a * 235f).roundToInt(), 244, 251, 255),
                    detailed = true,
                )
                canvas.restore()
            }
            1 -> SnowflakeDrawer.drawSoftSnowDot(canvas, p.x, p.y, p.radius, a)
            else -> {
                fillPaint.color = Color.argb((a * 220f).roundToInt(), 240, 249, 255)
                canvas.drawCircle(p.x, p.y, p.radius, fillPaint)
            }
        }
    }

    private fun drawLeaf(canvas: Canvas, p: ParticlePool.Particle) {
        val r = p.radius
        val flipY = 0.55f + 0.45f * abs(cos(p.age * 1.8 + p.phase).toFloat())
        canvas.save()
        canvas.translate(p.x, p.y)
        canvas.rotate(Math.toDegrees(p.rotation.toDouble()).toFloat())
        canvas.scale(1f, flipY)

        leafPath.reset()
        leafPath.moveTo(0f, -r)
        leafPath.quadTo(r * 0.8f, 0f, 0f, r)
        leafPath.quadTo(-r * 0.8f, 0f, 0f, -r)
        leafPath.close()

        val alphaInt = (p.alpha * 255f).roundToInt().coerceIn(0, 255)
        fillPaint.color = Color.argb(
            alphaInt,
            Color.red(p.colorArgb),
            Color.green(p.colorArgb),
            Color.blue(p.colorArgb),
        )
        canvas.drawPath(leafPath, fillPaint)
        canvas.restore()
    }

    private fun drawRaindrop(canvas: Canvas, p: ParticlePool.Particle) {
        strokePaint.strokeWidth = 1.1f * density
        strokePaint.color = Color.argb((p.alpha * 255f).roundToInt().coerceIn(0, 255), 210, 236, 255)
        canvas.drawLine(p.x, p.y, p.x + p.length * 0.22f, p.y - p.length, strokePaint)
    }

    private fun drawStardust(canvas: Canvas, p: ParticlePool.Particle) {
        val tw = 0.4f + 0.6f * (0.5f + 0.5f * sin(p.age * 2.2 + p.phase).toFloat())
        val a = (p.alpha * tw * 255f).roundToInt().coerceIn(0, 255)
        fillPaint.color = Color.argb(a, 224, 242, 254)
        canvas.drawCircle(p.x, p.y, p.radius, fillPaint)
    }

    private fun seedAllParticles() {
        pool.setActiveCount(targetDensityCount)
        pool.forEachActive { _, p ->
            initParticle(p, randomY = true)
        }
        initializedPool = true
    }

    private fun initParticle(p: ParticlePool.Particle, randomY: Boolean) {
        val w = width.toFloat().coerceAtLeast(100f)
        val h = height.toFloat().coerceAtLeast(100f)
        p.active = true
        p.age = if (randomY) random.nextFloat() * 4f else 0f
        p.phase = random.nextFloat() * (PI * 2.0).toFloat()
        p.vx = 0f
        p.vy = 0f

        when (preset) {
            ParticlePresetId.BUBBLES -> {
                val roll = random.nextFloat()
                p.tier = when {
                    roll < 0.52f -> 0
                    roll < 0.88f -> 1
                    else -> 2
                }
                p.radius = when (p.tier) {
                    0 -> (1.6f + random.nextFloat() * 1.4f) * density
                    1 -> (3.4f + random.nextFloat() * 2.8f) * density
                    else -> (6.2f + random.nextFloat() * 3.8f) * density
                }
                p.baseX = 12f * density + random.nextFloat() * (w - 24f * density).coerceAtLeast(1f)
                p.x = p.baseX
                p.y = if (randomY) random.nextFloat() * h else h + p.radius + random.nextFloat() * 45f * density
                p.speed = (24f + (2 - p.tier) * 10f + random.nextFloat() * 18f) * density
                p.swayAmp = (6f + random.nextFloat() * 14f) * density
                p.swayFreq = 0.8f + random.nextFloat() * 1.1f
                p.alpha = 0.45f + random.nextFloat() * 0.48f
            }

            ParticlePresetId.SNOW -> {
                // 四级层次分布：极细星尘雪 45% / 柔焦中雪粒 38% / 精细结晶六角雪花 17%
                val roll = random.nextFloat()
                p.tier = when {
                    roll < 0.45f -> 0
                    roll < 0.83f -> 1
                    else -> 2
                }
                p.radius = when (p.tier) {
                    0 -> (0.75f + random.nextFloat() * 0.85f) * density
                    1 -> (1.55f + random.nextFloat() * 1.45f) * density
                    else -> (3.6f + random.nextFloat() * 2.8f) * density
                }
                p.baseX = random.nextFloat() * w
                p.x = p.baseX
                p.y = if (randomY) random.nextFloat() * h else -p.radius - random.nextFloat() * 48f * density
                p.speed = when (p.tier) {
                    0 -> (14f + random.nextFloat() * 14f) * density
                    1 -> (24f + random.nextFloat() * 18f) * density
                    else -> (34f + random.nextFloat() * 18f) * density
                }
                p.swayAmp = (if (p.tier == 0) 5f + random.nextFloat() * 8f else 10f + random.nextFloat() * 16f) * density
                p.swayFreq = 0.55f + random.nextFloat() * 0.85f
                p.rotation = random.nextFloat() * (PI * 2.0).toFloat()
                p.rotationSpeed = (random.nextFloat() - 0.5f) * 1.1f
                p.twinkleSpeed = 1.1f + random.nextFloat() * 2.0f
                p.alpha = when (p.tier) {
                    0 -> 0.35f + random.nextFloat() * 0.48f
                    1 -> 0.55f + random.nextFloat() * 0.40f
                    else -> 0.65f + random.nextFloat() * 0.32f
                }
            }

            ParticlePresetId.LEAVES -> {
                p.tier = 1
                p.radius = (5.5f + random.nextFloat() * 4.5f) * density
                p.baseX = random.nextFloat() * w
                p.x = p.baseX
                p.y = if (randomY) random.nextFloat() * h else -16f * density - random.nextFloat() * 50f * density
                p.speed = (32f + random.nextFloat() * 24f) * density
                p.swayAmp = (18f + random.nextFloat() * 22f) * density
                p.swayFreq = 0.9f + random.nextFloat() * 0.9f
                p.rotation = random.nextFloat() * (PI * 2.0).toFloat()
                p.rotationSpeed = (random.nextFloat() - 0.5f) * 2.4f
                p.colorArgb = LEAF_COLORS[random.nextInt(LEAF_COLORS.size)]
                p.alpha = 0.68f + random.nextFloat() * 0.28f
            }

            ParticlePresetId.RAIN -> {
                p.tier = 0
                p.x = random.nextFloat() * (w + 120f * density)
                p.baseX = p.x
                p.y = if (randomY) random.nextFloat() * h else -24f * density - random.nextFloat() * 80f * density
                p.length = (14f + random.nextFloat() * 18f) * density
                p.speed = (340f + random.nextFloat() * 180f) * density
                p.alpha = 0.18f + random.nextFloat() * 0.34f
            }

            ParticlePresetId.STARDUST -> {
                p.tier = 0
                p.radius = (1.0f + random.nextFloat() * 2.1f) * density
                p.baseX = random.nextFloat() * w
                p.x = p.baseX
                p.y = random.nextFloat() * h
                p.speed = (8f + random.nextFloat() * 12f) * density
                p.swayAmp = (8f + random.nextFloat() * 12f) * density
                p.swayFreq = 0.5f + random.nextFloat() * 0.7f
                p.alpha = 0.30f + random.nextFloat() * 0.60f
            }

            ParticlePresetId.NONE -> p.active = false
        }
    }

    companion object {
        private val LEAF_COLORS = intArrayOf(
            0xFFF59E0B.toInt(),
            0xFFFB923C.toInt(),
            0xFFF97316.toInt(),
            0xFFEAB308.toInt(),
            0xFFEF4444.toInt(),
        )
    }
}
