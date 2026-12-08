package cn.partialy.pm.ui.player.theme.themes.planet

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.BackgroundRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonStylePolicy
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 暗夜星球深空背景渲染器：
 * - 深空星云底盘（轻微吸收星球主题主辅色）+ 极淡行星轨道环
 * - 110 颗预分配三层景深闪烁星点（零每帧 GC 抖动）
 * - 偶发划过的柔和流星
 */
class CosmicBackgroundRenderer(
    private val random: Random = Random(20261207),
) : BackgroundRenderer {
    override val rendererId: String = ThemeIds.BG_COSMIC

    private class Star(
        var x: Float,
        var y: Float,
        val radiusDp: Float,
        val vx: Float,
        val vy: Float,
        val twinkleSpeed: Float,
        val twinklePhase: Float,
        val colorPick: Float,
        val layer: Int,
        val cross: Boolean,
    )

    private class Meteor {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var life: Float = 0f
        var maxLife: Float = 0.72f
        var cooldown: Float = 2.4f
    }

    private var width: Int = 0
    private var height: Int = 0
    private var density: Float = 1f
    private var phase: Float = 0f
    private var speedMul: Float = 1f

    private var particleColor: Int = 0xFFF6D38B.toInt()
    private var particleSubColor: Int = 0xFF7C9CF5.toInt()
    private var orbColor: Int = 0xFFFFD98A.toInt()

    private val stars: Array<Star> = Array(STAR_COUNT) { i ->
        val layer = when {
            i < 60 -> 0
            i < 96 -> 1
            else -> 2
        }
        val radius = when (layer) {
            0 -> 0.65f + random.nextFloat() * 0.65f
            1 -> 1.05f + random.nextFloat() * 0.95f
            else -> 1.60f + random.nextFloat() * 1.15f
        }
        val signX = if (random.nextFloat() < 0.3f) -0.6f else 1f
        Star(
            x = random.nextFloat(),
            y = random.nextFloat(),
            radiusDp = radius,
            vx = (0.002f + random.nextFloat() * 0.005f) * (layer + 1) * signX,
            vy = -(0.003f + random.nextFloat() * 0.006f) * (layer + 1),
            twinkleSpeed = 0.9f + random.nextFloat() * 2.2f,
            twinklePhase = random.nextFloat() * (Math.PI * 2.0).toFloat(),
            colorPick = random.nextFloat(),
            layer = layer,
            cross = layer == 2 && random.nextFloat() < 0.55f,
        )
    }

    private val meteor = Meteor()
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nebulaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val meteorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val orbitRect = RectF()

    override fun onAttach(context: RendererAttachContext) {
        density = context.density.coerceAtLeast(1f)
        val pg = context.plan.progress
        val colors = context.plan.background.cosmicColors
        particleColor = PlayerButtonStylePolicy.parseColorOrDefault(colors.getOrNull(0) ?: pg.particleColor, 0xFFF6D38B.toInt())
        particleSubColor = PlayerButtonStylePolicy.parseColorOrDefault(colors.getOrNull(1) ?: pg.particleSubColor, 0xFF7C9CF5.toInt())
        orbColor = PlayerButtonStylePolicy.parseColorOrDefault(colors.getOrNull(2) ?: pg.orbColor, 0xFFFFD98A.toInt())
        speedMul = context.plan.particles.speed.coerceIn(0.4f, 2.0f)
        rebuildBaseGradient()
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
        rebuildBaseGradient()
    }

    override fun update(state: ThemeRenderState) {
        if (state.reduceMotion) return
        val dt = state.deltaSeconds
        if (dt <= 0f) return
        val driftScale = (0.14f + 0.86f * state.flowFactor) * speedMul
        phase += dt * (0.28f + 0.72f * state.flowFactor)

        for (s in stars) {
            s.x += s.vx * dt * driftScale
            s.y += s.vy * dt * driftScale
            if (s.x > 1.03f) s.x = -0.03f
            if (s.x < -0.03f) s.x = 1.03f
            if (s.y < -0.03f) s.y = 1.03f
            if (s.y > 1.03f) s.y = -0.03f
        }

        if (width <= 0 || height <= 0) return
        if (!meteor.active) {
            meteor.cooldown -= dt * (0.4f + 0.6f * state.flowFactor)
            if (meteor.cooldown <= 0f && state.flowFactor > 0.15f) {
                meteor.active = true
                meteor.x = width * (0.35f + random.nextFloat() * 0.60f)
                meteor.y = height * (0.04f + random.nextFloat() * 0.28f)
                meteor.vx = -(210f + random.nextFloat() * 110f) * density
                meteor.vy = (110f + random.nextFloat() * 65f) * density
                meteor.life = 0f
                meteor.maxLife = 0.65f + random.nextFloat() * 0.35f
            }
        } else {
            meteor.life += dt
            if (meteor.life >= meteor.maxLife) {
                meteor.active = false
                meteor.cooldown = 4.0f + random.nextFloat() * 5.0f
            }
        }
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val p = phase * 0.28f

        // 1. 深空底盘
        canvas.drawRect(0f, 0f, w, h, basePaint)

        // 2. 三团低频飘移星云光场
        val maxDim = maxOf(w, h)
        drawNebula(
            canvas,
            cx = w * (0.22f + 0.14f * sin(p * 0.7).toFloat()),
            cy = h * (0.24f + 0.08f * cos(p * 0.55).toFloat()),
            radius = maxDim * 0.52f,
            color = particleSubColor,
            alpha = 0.18f,
        )
        drawNebula(
            canvas,
            cx = w * (0.80f + 0.12f * cos(p * 0.62 + 1.4).toFloat()),
            cy = h * (0.62f + 0.10f * sin(p * 0.48 + 0.7).toFloat()),
            radius = maxDim * 0.54f,
            color = particleColor,
            alpha = 0.14f,
        )
        drawNebula(
            canvas,
            cx = w * (0.48f + 0.10f * sin(p * 0.4 + 2.5).toFloat()),
            cy = h * (0.86f + 0.05f * cos(p * 0.5).toFloat()),
            radius = maxDim * 0.42f,
            color = orbColor,
            alpha = 0.12f,
        )

        // 3. 极淡双层行星轨道环
        canvas.save()
        canvas.translate(w * 0.5f, h * 0.41f)
        canvas.rotate(-15f + sin(p * 0.3).toFloat() * 1.8f)
        orbitPaint.strokeWidth = 1f * density
        orbitPaint.color = withAlpha(orbColor, 0.065f)
        orbitRect.set(-w * 0.66f, -h * 0.14f, w * 0.66f, h * 0.14f)
        canvas.drawOval(orbitRect, orbitPaint)
        orbitPaint.color = withAlpha(particleSubColor, 0.05f)
        orbitRect.set(-w * 0.84f, -h * 0.19f, w * 0.84f, h * 0.19f)
        canvas.drawOval(orbitRect, orbitPaint)
        canvas.restore()

        // 4. 三层景深闪烁星点
        crossPaint.strokeWidth = 0.8f * density
        for (s in stars) {
            val sx = s.x * w
            val sy = s.y * h
            val tw = 0.42f + 0.58f * (0.5f + 0.5f * sin(phase * s.twinkleSpeed + s.twinklePhase))
            val col = when {
                s.colorPick < 0.58f -> Color.WHITE
                s.colorPick < 0.82f -> particleColor
                else -> particleSubColor
            }
            val alpha = (when (s.layer) {
                0 -> 0.45f
                1 -> 0.72f
                else -> 0.90f
            }) * tw
            val rPx = s.radiusDp * density

            if (s.layer == 2) {
                starPaint.color = withAlpha(col, alpha * 0.24f)
                canvas.drawCircle(sx, sy, rPx * 3.0f, starPaint)
            }
            starPaint.color = withAlpha(col, alpha)
            canvas.drawCircle(sx, sy, rPx, starPaint)

            if (s.cross && tw > 0.72f) {
                val arm = rPx * 3.0f * tw
                crossPaint.color = withAlpha(col, alpha * 0.75f)
                canvas.drawLine(sx - arm, sy, sx + arm, sy, crossPaint)
                canvas.drawLine(sx, sy - arm, sx, sy + arm, crossPaint)
            }
        }

        // 5. 偶发流星
        if (meteor.active) {
            val t = (meteor.life / meteor.maxLife).coerceIn(0f, 1f)
            val mx = meteor.x + meteor.vx * meteor.life
            val my = meteor.y + meteor.vy * meteor.life
            val tailLen = 58f * density * sin(t * Math.PI).toFloat()
            val norm = hypot(meteor.vx.toDouble(), meteor.vy.toDouble()).toFloat().coerceAtLeast(1f)
            val tx = mx - (meteor.vx / norm) * tailLen
            val ty = my - (meteor.vy / norm) * tailLen
            val a = sin(t * Math.PI).toFloat() * 0.78f
            meteorPaint.strokeWidth = 1.6f * density
            meteorPaint.shader = LinearGradient(
                mx,
                my,
                tx,
                ty,
                intArrayOf(
                    withAlpha(Color.WHITE, a),
                    withAlpha(orbColor, a * 0.65f),
                    withAlpha(particleSubColor, 0f),
                ),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawLine(mx, my, tx, ty, meteorPaint)
        }
    }

    private fun drawNebula(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int, alpha: Float) {
        nebulaPaint.color = withAlpha(color, alpha * 0.28f)
        canvas.drawCircle(cx, cy, radius, nebulaPaint)
        nebulaPaint.color = withAlpha(color, alpha * 0.42f)
        canvas.drawCircle(cx, cy, radius * 0.58f, nebulaPaint)
        nebulaPaint.color = withAlpha(color, alpha * 0.60f)
        canvas.drawCircle(cx, cy, radius * 0.28f, nebulaPaint)
    }

    private fun rebuildBaseGradient() {
        if (width <= 0 || height <= 0) return
        val top = mixColor(0xFF070B18.toInt(), particleSubColor, 0.14f)
        val mid = mixColor(0xFF0C1124.toInt(), particleColor, 0.08f)
        val bot = 0xFF05070E.toInt()
        basePaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            height.toFloat(),
            intArrayOf(top, mid, bot),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    companion object {
        private const val STAR_COUNT = 110

        internal fun withAlpha(color: Int, alpha: Float): Int {
            val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }

        internal fun mixColor(a: Int, b: Int, ratio: Float): Int {
            val k = ratio.coerceIn(0f, 1f)
            val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * k).roundToInt()
            val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * k).roundToInt()
            val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).roundToInt()
            return Color.rgb(r, g, bl)
        }
    }
}
