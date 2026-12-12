package cn.partialy.pm.ui.player.theme.themes.rainysea

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.ForegroundRenderer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 暗夜雨海前景轻特效渲染器（置于歌词层上方，非交互，零 onDraw 分配）：
 * - 仅绘制少量低透明度、高速度的近景雨丝，营造歌词悬浮于雨幕中的空间纵深感
 */
class RainySeaForegroundRenderer : ForegroundRenderer {

    override val rendererId: String = "${ThemeIds.BG_RAINY_SEA}-foreground"

    var sharedStateProvider: (() -> RainySeaSharedState?)? = null

    private var width: Int = 0
    private var height: Int = 0

    private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        val shared = sharedStateProvider?.invoke() ?: return
        if (!shared.foregroundRain || width < 2 || height < 2) return
        val count = shared.activeNearCount
        if (count <= 0) return

        val w = width.toFloat()
        val flash = shared.flashIntensity
        val sinA = sin(shared.smoothWindRad.toDouble()).toFloat()
        val cosA = cos(shared.smoothWindRad.toDouble()).toFloat()
        val dropScale = shared.smoothDropScale
        val cR = (165f + flash * 75f).roundToInt().coerceIn(0, 255)
        val cG = (192f + flash * 55f).roundToInt().coerceIn(0, 255)
        val cB = (225f + flash * 30f).roundToInt().coerceIn(0, 255)
        val headR = (cR + 28).coerceAtMost(255)
        val headG = (cG + 24).coerceAtMost(255)

        val pool = shared.nearDrops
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

            val alpha = (r.baseAlpha * (1f + flash * 1.45f)).coerceIn(0f, 0.52f)
            val mx = tx + (hx - tx) * 0.56f
            val my = ty + (hy - ty) * 0.56f

            rainPaint.strokeWidth = strokeW
            rainPaint.color = Color.argb((alpha * 0.32f * 255f).roundToInt(), cR, cG, cB)
            canvas.drawLine(tx, ty, mx, my, rainPaint)
            rainPaint.color = Color.argb((alpha * 255f).roundToInt(), headR, headG, 255)
            canvas.drawLine(mx, my, hx, hy, rainPaint)
        }
    }
}
