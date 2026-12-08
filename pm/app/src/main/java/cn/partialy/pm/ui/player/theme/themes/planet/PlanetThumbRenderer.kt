package cn.partialy.pm.ui.player.theme.themes.planet

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import kotlin.math.min
import kotlin.math.sin

/**
 * 星球滑块分层绘制器：
 * 呼吸星光外光晕 -> 后半星环 -> 12 种星体球体 -> 前半星环。
 */
class PlanetThumbRenderer(
    private val shapes: PlanetShapeLibrary = PlanetShapeLibrary(),
) {
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun draw(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseRadiusPx: Float,
        thumbScale: Float,
        phase: Float,
        shapeId: String,
        bodyTintMode: String,
        orbColor: Int,
        glow: Float,
        haloScale: Float = 1f,
        isScrubbing: Boolean,
        density: Float,
    ) {
        val r = (baseRadiusPx * thumbScale).coerceAtLeast(3f * density)
        val customTint = bodyTintMode == ThemeProgressSpec.BODY_TINT_CUSTOM
        val glowPower = glow * (if (isScrubbing) 1.25f else 1.0f)
        val normalizedShape = ThemeIds.normalizePlanetShape(shapeId)

        canvas.save()
        canvas.translate(cx, cy)

        // 1. 呼吸星光外光晕（预览态 glow=0 时跳过，保持星体边缘利落）
        if (glowPower > 0.005f && haloScale > 0.01f) {
            val pulse = 1f + 0.08f * sin(phase * 2.8).toFloat()
            val haloR = (r * 2.55f * pulse * haloScale).coerceAtLeast(1f)
            haloPaint.shader = RadialGradient(
                0f,
                0f,
                haloR,
                intArrayOf(
                    CosmicBackgroundRenderer.withAlpha(orbColor, min(0.85f, 0.48f * glowPower)),
                    CosmicBackgroundRenderer.withAlpha(orbColor, min(0.45f, 0.20f * glowPower)),
                    CosmicBackgroundRenderer.withAlpha(orbColor, 0f),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(0f, 0f, haloR, haloPaint)
        }

        // 2. 后半星环 -> 3. 星体本体 -> 4. 前半星环
        shapes.drawBackRing(canvas, normalizedShape, r, orbColor, customTint, density)
        shapes.drawBody(canvas, normalizedShape, r, phase, orbColor, customTint, density)
        shapes.drawFrontRing(canvas, normalizedShape, r, orbColor, customTint, density)

        canvas.restore()
    }

    fun drawFourPointStar(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, alpha: Float) {
        shapes.drawFourPointStar(canvas, x, y, radius, color, alpha)
    }

    fun release() {
        shapes.release()
    }
}
