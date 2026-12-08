package cn.partialy.pm.ui.player.theme.themes.water

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.BackgroundRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 气泡水深海背景渲染器：
 * - 深海苏打渐变底盘 + 顶部柔和摇曳水下光束 + 流动焦散柔光斑
 * - 点击全屏只读旁路触发同款单道折射水波（波峰高光、波谷暗影、定向焦散弧与惊起微泡）
 */
class UnderwaterBackgroundRenderer(
    val ripplePhysics: WaterRipplePhysics = WaterRipplePhysics(),
) : BackgroundRenderer {
    override val rendererId: String = ThemeIds.BG_UNDERWATER

    private var width: Int = 0
    private var height: Int = 0
    private var density: Float = 1f
    private var phase: Float = 0f

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val causticPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rippleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rippleHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rippleArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dimplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val beamPath = Path()

    override fun onAttach(context: RendererAttachContext) {
        density = context.density.coerceAtLeast(1f)
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
        rebuildStaticShaders()
    }

    override fun onEvent(event: ThemePlaybackEvent) {
        if (event is ThemePlaybackEvent.TouchRipple && width > 0 && height > 0) {
            ripplePhysics.spawn(event.x, event.y, width.toFloat(), height.toFloat(), density)
        }
    }

    override fun update(state: ThemeRenderState) {
        if (!state.reduceMotion) {
            phase += state.deltaSeconds * (0.28f + 0.72f * state.flowFactor)
            ripplePhysics.step(state.deltaSeconds, density)
        }
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()

        // 1. 深海苏打渐变底盘
        canvas.drawRect(0f, 0f, w, h, basePaint)

        // 2. 顶部倾泻水下光束（柔和摇曳）
        for (i in 0 until 4) {
            val xTop = w * (0.14f + i * 0.25f) + sin(phase * 0.42 + i * 1.4).toFloat() * 24f * density
            val beamW = (54f + (i % 2) * 28f) * density
            beamPath.reset()
            beamPath.moveTo(xTop - beamW * 0.45f, 0f)
            beamPath.lineTo(xTop + beamW * 0.45f, 0f)
            beamPath.lineTo(xTop + beamW * 1.45f, h * 0.76f)
            beamPath.lineTo(xTop - beamW * 0.70f, h * 0.76f)
            beamPath.close()
            canvas.drawPath(beamPath, beamPaint)
        }

        // 3. 流动焦散柔光斑
        drawCausticSpot(canvas, w * (0.28f + 0.12f * sin(phase * 0.35).toFloat()), h * 0.28f, 175f * density, 40, 56, 189, 248)
        drawCausticSpot(canvas, w * (0.76f + 0.10f * cos(phase * 0.28).toFloat()), h * 0.56f, 200f * density, 36, 14, 165, 233)
        drawCausticSpot(canvas, w * (0.45f + 0.14f * sin(phase * 0.22 + 2.0).toFloat()), h * 0.88f, 210f * density, 42, 125, 211, 252)

        // 4. 点击单道拟真折射水波
        drawWaterRipples(canvas)
    }

    override fun release() {
        ripplePhysics.clear()
    }

    private fun drawCausticSpot(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        alpha: Int,
        r: Int,
        g: Int,
        b: Int,
    ) {
        causticPaint.color = Color.argb(alpha / 3, r, g, b)
        canvas.drawCircle(cx, cy, radius, causticPaint)
        causticPaint.color = Color.argb(alpha / 2, r, g, b)
        canvas.drawCircle(cx, cy, radius * 0.62f, causticPaint)
        causticPaint.color = Color.argb(alpha, r, g, b)
        canvas.drawCircle(cx, cy, radius * 0.32f, causticPaint)
    }

    private fun drawWaterRipples(canvas: Canvas) {
        val ripples = ripplePhysics.activeRipples()
        if (ripples.isEmpty()) return
        val twoPi = (PI * 2.0).toFloat()

        for (rp in ripples) {
            val t = rp.progress
            if (t <= 0f || t >= 1f) continue

            // A. 落点惊起微泡
            for (sp in rp.sparks) {
                if (!sp.active) continue
                val a = sin(min(1f, sp.life / sp.maxLife) * PI).toFloat() * 0.72f
                if (a <= 0.01f) continue
                sparkPaint.color = Color.argb((a * 184f).roundToInt().coerceIn(0, 255), 255, 255, 255)
                canvas.drawCircle(sp.x, sp.y, sp.radius, sparkPaint)
            }

            // B. 落点水窝散光
            if (rp.elapsedMs < 420f) {
                val dt0 = rp.elapsedMs / 420f
                val dR = (6f + 26f * (1f - (1f - dt0).toDouble().pow(2.2).toFloat())) * density
                val dA = (1f - dt0).toDouble().pow(1.4).toFloat()
                dimplePaint.color = Color.argb((dA * 56f).roundToInt().coerceIn(0, 255), 186, 236, 255)
                canvas.drawCircle(rp.x, rp.y, dR, dimplePaint)
                dimplePaint.color = Color.argb((dA * 64f).roundToInt().coerceIn(0, 255), 4, 16, 34)
                canvas.drawCircle(rp.x, rp.y, dR * 0.45f, dimplePaint)
            }

            // C. 单道折射波谷暗影 + 左上波峰高光环
            val radius = rp.currentRadius
            val alpha = rp.alpha
            val bandW = 14f * density * (0.75f + 0.55f * t)

            rippleShadowPaint.strokeWidth = bandW
            rippleShadowPaint.color = Color.argb((alpha * 70f).roundToInt().coerceIn(0, 255), 4, 14, 28)
            canvas.drawCircle(rp.x + 2f * density, rp.y + 2.4f * density, radius, rippleShadowPaint)

            rippleHighlightPaint.strokeWidth = bandW * 0.65f
            rippleHighlightPaint.color = Color.argb((alpha * 64f).roundToInt().coerceIn(0, 255), 186, 236, 255)
            canvas.drawCircle(rp.x - 1.6f * density, rp.y - 2f * density, radius, rippleHighlightPaint)

            // D. 定向受光焦散高光弧
            val segs = 32
            for (s in 0 until segs) {
                val a0 = (s.toFloat() / segs) * twoPi
                val a1 = ((s + 1).toFloat() / segs) * twoPi
                val aMid = (a0 + a1) * 0.5f
                val (d1, d2) = WaterRipplePhysics.directionalHighlight(aMid)
                val dir = d1 + d2
                if (dir < 0.06f) continue

                rippleArcPaint.strokeWidth = max(0.8f, (2.4f - 1.1f * t) * (0.6f + 0.6f * dir)) * density
                val arcAlpha = (dir * alpha * (if (d1 >= d2) 174f else 132f)).roundToInt().coerceIn(0, 255)
                rippleArcPaint.color = if (d1 >= d2) {
                    Color.argb(arcAlpha, 255, 255, 255)
                } else {
                    Color.argb(arcAlpha, 186, 236, 255)
                }
                canvas.drawLine(
                    rp.x + cos(a0.toDouble()).toFloat() * radius,
                    rp.y + sin(a0.toDouble()).toFloat() * radius,
                    rp.x + cos(a1.toDouble()).toFloat() * radius,
                    rp.y + sin(a1.toDouble()).toFloat() * radius,
                    rippleArcPaint,
                )
            }
        }
    }

    private fun rebuildStaticShaders() {
        if (width <= 0 || height <= 0) return
        val h = height.toFloat()
        basePaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h,
            intArrayOf(
                0xFF072A4F.toInt(),
                0xFF0A4775.toInt(),
                0xFF082948.toInt(),
                0xFF041426.toInt(),
            ),
            floatArrayOf(0f, 0.36f, 0.74f, 1f),
            Shader.TileMode.CLAMP,
        )
        beamPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h * 0.76f,
            intArrayOf(
                Color.argb(48, 186, 236, 255),
                Color.argb(20, 56, 189, 248),
                Color.argb(0, 56, 189, 248),
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}
