package cn.partialy.pm.ui.player.theme.themes.winter

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.BackgroundRenderer
import cn.partialy.pm.ui.player.theme.render.RendererAttachContext
import kotlin.math.sin

/**
 * 冬日初雪背景渲染器：寒夜渐变底盘 + 顶部柔和微极光弧 + 远景雪山剪影 + 底部霜雾。
 */
class WinterBackgroundRenderer : BackgroundRenderer {
    override val rendererId: String = ThemeIds.BG_WINTER

    private var width: Int = 0
    private var height: Int = 0
    private var density: Float = 1f
    private var phase: Float = 0f

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auroraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mountainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(132, 12, 28, 52)
        style = Paint.Style.FILL
    }
    private val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mountainPath = Path()

    override fun onAttach(context: RendererAttachContext) {
        density = context.density.coerceAtLeast(1f)
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
        rebuildStaticShaders()
    }

    override fun update(state: ThemeRenderState) {
        if (!state.reduceMotion) {
            phase += state.deltaSeconds * (0.25f + 0.75f * state.flowFactor)
        }
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()

        // 1. 寒夜渐变底色
        canvas.drawRect(0f, 0f, w, h, basePaint)

        // 2. 顶部柔和微极光弧（平移预构建 Shader 零每帧分配）
        val shiftX = sin(phase * 0.22).toFloat() * w * 0.12f
        canvas.save()
        canvas.translate(shiftX, 0f)
        canvas.drawRect(-shiftX, 0f, w - shiftX, h * 0.62f, auroraPaint)
        canvas.restore()

        // 3. 远景雪山剪影与霜雾
        canvas.drawPath(mountainPath, mountainPaint)
        canvas.drawRect(0f, h * 0.64f, w, h, mistPaint)
    }

    private fun rebuildStaticShaders() {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()

        basePaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h,
            intArrayOf(
                0xFF0B182E.toInt(),
                0xFF193559.toInt(),
                0xFF1D3C60.toInt(),
                0xFF0C1A2E.toInt(),
            ),
            floatArrayOf(0f, 0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )

        auroraPaint.shader = RadialGradient(
            w * 0.52f,
            h * 0.18f,
            (w * 0.68f).coerceAtLeast(1f),
            intArrayOf(
                Color.argb(74, 186, 230, 253),
                Color.argb(32, 125, 211, 252),
                Color.argb(0, 12, 26, 46),
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP,
        )

        mountainPath.reset()
        mountainPath.moveTo(0f, h * 0.76f)
        mountainPath.lineTo(w * 0.24f, h * 0.65f)
        mountainPath.lineTo(w * 0.52f, h * 0.73f)
        mountainPath.lineTo(w * 0.80f, h * 0.62f)
        mountainPath.lineTo(w, h * 0.71f)
        mountainPath.lineTo(w, h)
        mountainPath.lineTo(0f, h)
        mountainPath.close()

        mistPaint.shader = LinearGradient(
            0f,
            h * 0.64f,
            0f,
            h,
            intArrayOf(
                Color.argb(0, 188, 232, 255),
                Color.argb(22, 188, 232, 255),
                Color.argb(140, 8, 18, 34),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}
