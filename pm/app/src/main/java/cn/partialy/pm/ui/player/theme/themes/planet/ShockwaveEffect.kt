package cn.partialy.pm.ui.player.theme.themes.planet

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 星球进度条右向 U 形弓形冲击波绘制器：
 * - 弧顶朝右冲锋、两翼向左柔和消散
 * - 包含前冲内气辉、主 U 形呼吸激波与脉冲外推次级涟漪
 */
class ShockwaveEffect {
    private val bowGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val wavePath = Path()
    private val bowRect = RectF()

    fun draw(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        phase: Float,
        speed: Float,
        flowFactor: Float,
        isScrubbing: Boolean,
        color: Int,
        intensity: Float,
        density: Float,
    ) {
        if (intensity <= 0.01f || radius <= 1f) return
        val motionBoost = 0.35f + flowFactor.coerceIn(0f, 1f) * 0.65f
        val scrubBoost = if (isScrubbing) 1.32f else 1.0f
        val k = intensity * motionBoost * scrubBoost

        canvas.save()
        canvas.translate(cx, cy)

        // 1. 极淡的前冲弓形内气辉
        bowGlowPaint.shader = RadialGradient(
            radius * 0.52f,
            0f,
            (radius * 1.95f).coerceAtLeast(1f),
            intArrayOf(
                CosmicBackgroundRenderer.withAlpha(Color.WHITE, min(0.22f, 0.11f * k)),
                CosmicBackgroundRenderer.withAlpha(color, min(0.18f, 0.095f * k)),
                CosmicBackgroundRenderer.withAlpha(color, 0f),
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP,
        )
        bowRect.set(
            radius * 0.22f - radius * 1.85f,
            -radius * 1.25f,
            radius * 0.22f + radius * 1.85f,
            radius * 1.25f,
        )
        canvas.drawOval(bowRect, bowGlowPaint)

        // 2. 主 U 形冲击波（柔光底 + 清透细前缘）
        val breathe = 1f + 0.045f * sin(phase * 3.1 * speed).toFloat()
        val nose1 = radius * (1.38f + if (isScrubbing) 0.16f else 0f) * breathe
        val tail1 = -radius * (1.18f + if (isScrubbing) 0.25f else 0f)
        val spread1 = radius * 1.24f * breathe
        val ctrl1 = radius * 0.52f

        traceUWave(nose1, tail1, spread1, ctrl1)
        wavePaint.strokeWidth = max(2.4f * density, radius * 0.34f)
        wavePaint.shader = LinearGradient(
            nose1,
            0f,
            tail1,
            0f,
            intArrayOf(
                CosmicBackgroundRenderer.withAlpha(color, min(0.32f, 0.20f * k)),
                CosmicBackgroundRenderer.withAlpha(color, min(0.16f, 0.09f * k)),
                CosmicBackgroundRenderer.withAlpha(color, 0f),
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(wavePath, wavePaint)

        wavePaint.strokeWidth = 1.25f * density
        wavePaint.shader = LinearGradient(
            nose1,
            0f,
            tail1,
            0f,
            intArrayOf(
                CosmicBackgroundRenderer.withAlpha(Color.WHITE, min(0.46f, 0.34f * k)),
                CosmicBackgroundRenderer.withAlpha(color, min(0.30f, 0.20f * k)),
                CosmicBackgroundRenderer.withAlpha(color, min(0.10f, 0.055f * k)),
                CosmicBackgroundRenderer.withAlpha(color, 0f),
            ),
            floatArrayOf(0f, 0.32f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(wavePath, wavePaint)

        // 3. 动态推进的次级极淡 U 形涟漪
        val waveCycle = ((phase * 0.85f * speed) % 1f).let { if (it < 0f) it + 1f else it }
        val waveAlpha = sin(waveCycle * Math.PI).toFloat() * (1f - waveCycle * 0.55f)
        if (waveAlpha > 0.02f) {
            val nose2 = radius * (1.26f + waveCycle * 0.72f)
            val tail2 = -radius * (0.78f + waveCycle * 0.85f)
            val spread2 = radius * (1.12f + waveCycle * 0.36f)
            val ctrl2 = radius * (0.46f + waveCycle * 0.24f)
            traceUWave(nose2, tail2, spread2, ctrl2)
            wavePaint.strokeWidth = 1.05f * density
            wavePaint.shader = LinearGradient(
                nose2,
                0f,
                tail2,
                0f,
                intArrayOf(
                    CosmicBackgroundRenderer.withAlpha(Color.WHITE, min(0.28f, 0.22f * k * waveAlpha)),
                    CosmicBackgroundRenderer.withAlpha(color, min(0.18f, 0.13f * k * waveAlpha)),
                    CosmicBackgroundRenderer.withAlpha(color, 0f),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(wavePath, wavePaint)
        }

        canvas.restore()
    }

    private fun traceUWave(noseX: Float, tailX: Float, spreadY: Float, ctrlX: Float) {
        wavePath.reset()
        wavePath.moveTo(tailX, -spreadY)
        wavePath.cubicTo(ctrlX, -spreadY * 0.96f, noseX, -spreadY * 0.56f, noseX, 0f)
        wavePath.cubicTo(noseX, spreadY * 0.56f, ctrlX, spreadY * 0.96f, tailX, spreadY)
    }
}
