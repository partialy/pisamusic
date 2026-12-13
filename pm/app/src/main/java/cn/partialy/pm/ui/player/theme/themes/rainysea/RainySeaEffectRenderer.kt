package cn.partialy.pm.ui.player.theme.themes.rainysea

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.EffectRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 暗夜雨海中景氛围粒子渲染器（位于歌词与控件下方、背景上方，严格零 onDraw 分配）：
 * - 远景细密暗淡雨幕 + 中景尾隐头亮雨幕（落至对应海面透视深度 targetY 自然截断）
 * - 水面匹配透视压扁比例的 1-2 道椭圆微光波纹 + 极轻水花雾气
 */
class RainySeaEffectRenderer : EffectRenderer {

    override val rendererId: String = "${ThemeIds.BG_RAINY_SEA}-effect"

    var sharedStateProvider: (() -> RainySeaSharedState?)? = null

    private var width: Int = 0
    private var height: Int = 0
    private var densityScale: Float = 1f

    private val rectF = RectF()
    private val shaderMatrix = Matrix()

    private val rippleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val splashMistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val unitSplashShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(255, 210, 232, 252), Color.argb(0, 180, 210, 240)),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val rainStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onAttach(context: RendererAttachContext) {
        densityScale = context.density.coerceAtLeast(1f)
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        val shared = sharedStateProvider?.invoke() ?: return
        if (width < 2 || height < 2) return
        val w = width.toFloat()
        val flash = shared.flashIntensity

        drawRipples(canvas, shared, flash)
        drawRainPool(canvas, shared, shared.farDrops, shared.activeFarCount, isFar = true, w = w, flash = flash)
        drawRainPool(canvas, shared, shared.midDrops, shared.activeMidCount, isFar = false, w = w, flash = flash)
    }

    private fun drawRipples(canvas: Canvas, shared: RainySeaSharedState, flash: Float) {
        if (shared.activeRippleCount <= 0) return
        val brightBoost = 1f + flash * 1.35f
        val rCol = (176 + flash * 68f).roundToInt().coerceIn(0, 255)
        val gCol = (205 + flash * 45f).roundToInt().coerceIn(0, 255)
        val bCol = (236 + flash * 19f).roundToInt().coerceIn(0, 255)
        val pxScale = (densityScale * 0.55f).coerceIn(0.85f, 1.85f)

        val ripples = shared.ripples
        for (i in ripples.indices) {
            val rp = ripples[i]
            if (!rp.active) continue
            val p = (rp.age / rp.duration).coerceIn(0f, 1f)

            for (k in 0 until rp.rings) {
                val ringP = p - k * 0.16f
                if (ringP <= 0f || ringP >= 1f) continue
                val ringEase = 1f - (1f - ringP).toDouble().pow(2.2).toFloat()
                val ringFade = (1f - ringP).toDouble().pow(1.65).toFloat() * (if (k == 0) 1f else 0.62f)
                val rx = max(1.2f, rp.maxRx * ringEase)
                val ry = rx * rp.aspect
                val alpha = (RainySeaSharedState.lerp(0.14f, 0.34f, rp.depth) * ringFade * brightBoost)
                    .coerceIn(0f, 0.65f)
                rippleStrokePaint.color = Color.argb((alpha * 255f).roundToInt(), rCol, gCol, bCol)
                rippleStrokePaint.strokeWidth = RainySeaSharedState.lerp(0.75f, 1.45f, rp.depth) * pxScale * (1f - ringP * 0.45f)
                rectF.set(rp.x - rx, rp.y - ry, rp.x + rx, rp.y + ry)
                canvas.drawOval(rectF, rippleStrokePaint)
            }

            if (p < 0.28f) {
                val sp = p / 0.28f
                val spFade = sin(sp * PI).toFloat()
                val mistR = (RainySeaSharedState.lerp(2.2f, 7.0f, rp.depth) * shared.smoothDropScale * pxScale * (0.6f + sp * 0.7f))
                    .coerceAtLeast(1f)
                val cy = rp.y - rp.splashH * sp * 0.35f
                shaderMatrix.reset()
                shaderMatrix.setScale(mistR, mistR)
                shaderMatrix.postTranslate(rp.x, cy)
                unitSplashShader.setLocalMatrix(shaderMatrix)
                splashMistPaint.shader = unitSplashShader
                splashMistPaint.alpha = ((rp.splashAlpha * spFade * 0.45f * brightBoost).coerceIn(0f, 0.7f) * 255f).roundToInt()
                canvas.drawCircle(rp.x, cy, mistR, splashMistPaint)
            }
        }
    }

    private fun drawRainPool(
        canvas: Canvas,
        shared: RainySeaSharedState,
        pool: Array<RainySeaSharedState.RainDropItem>,
        count: Int,
        isFar: Boolean,
        w: Float,
        flash: Float,
    ) {
        if (count <= 0) return
        val sinA = sin(shared.smoothWindRad.toDouble()).toFloat()
        val cosA = cos(shared.smoothWindRad.toDouble()).toFloat()
        val dropScale = shared.smoothDropScale
        val cR = (165f + flash * 75f).roundToInt().coerceIn(0, 255)
        val cG = (192f + flash * 55f).roundToInt().coerceIn(0, 255)
        val cB = (225f + flash * 30f).roundToInt().coerceIn(0, 255)
        val headR = (cR + 28).coerceAtMost(255)
        val headG = (cG + 24).coerceAtMost(255)

        for (i in 0 until count) {
            val r = pool[i]
            if (r.x < -40f || r.x > w + 40f || r.y < -60f) continue

            val len = r.baseLen * (0.68f + dropScale * 0.36f) * (1f + abs(sinA) * 0.25f)
            val strokeW = r.baseWidth * (0.58f + dropScale * 0.42f)

            var hx = r.x
            var hy = r.y
            val tx = hx - sinA * len
            val ty = hy - cosA * len

            if (hy > r.targetY) {
                val ratio = ((r.targetY - ty) / max(0.001f, hy - ty)).coerceIn(0f, 1f)
                hx = tx + (hx - tx) * ratio
                hy = r.targetY
            }

            val alpha = (r.baseAlpha * (1f + flash * 1.45f)).coerceIn(0f, 0.72f)
            rainStrokePaint.strokeWidth = strokeW

            if (isFar) {
                rainStrokePaint.color = Color.argb((alpha * 255f).roundToInt(), cR, cG, cB)
                canvas.drawLine(tx, ty, hx, hy, rainStrokePaint)
            } else {
                // 两段式尾隐头亮绘制（零每滴 LinearGradient 分配）
                val mx = tx + (hx - tx) * 0.58f
                val my = ty + (hy - ty) * 0.58f
                rainStrokePaint.color = Color.argb((alpha * 0.36f * 255f).roundToInt(), cR, cG, cB)
                canvas.drawLine(tx, ty, mx, my, rainStrokePaint)
                rainStrokePaint.color = Color.argb((alpha * 255f).roundToInt(), headR, headG, 255)
                canvas.drawLine(mx, my, hx, hy, rainStrokePaint)
            }
        }
    }
}
