package cn.partialy.pm.ui.player.theme.themes.winter

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 冬日主题公用矢量绘制工具：
 * - 二级分叉精细六角冰晶雪花
 * - 亮芯柔焦中雪粒
 * - 3D 柔和起伏积雪脊（供进度条冰轨与默认方封顶缘共用）
 */
object SnowflakeDrawer {

    private val ridgePath = Path()
    private val ridgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val crystalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /**
     * 以局部原点 (0, 0) 绘制六角冰晶雪花；调用方负责 translate / rotate。
     */
    fun drawSnowflake(
        canvas: Canvas,
        radius: Float,
        strokeWidth: Float,
        color: Int,
        detailed: Boolean,
    ) {
        if (radius <= 0.5f) return
        crystalPaint.color = color
        crystalPaint.strokeWidth = strokeWidth

        for (i in 0 until 6) {
            val angle = i * (Math.PI / 3.0)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            canvas.drawLine(0f, 0f, cosA * radius, sinA * radius, crystalPaint)

            val b1 = radius * 0.56f
            val b1Len = radius * 0.34f
            val bx1 = cosA * b1
            val by1 = sinA * b1
            canvas.drawLine(
                bx1,
                by1,
                bx1 + cos(angle + 0.62).toFloat() * b1Len,
                by1 + sin(angle + 0.62).toFloat() * b1Len,
                crystalPaint,
            )
            canvas.drawLine(
                bx1,
                by1,
                bx1 + cos(angle - 0.62).toFloat() * b1Len,
                by1 + sin(angle - 0.62).toFloat() * b1Len,
                crystalPaint,
            )

            if (detailed) {
                val b2 = radius * 0.80f
                val b2Len = radius * 0.20f
                val bx2 = cosA * b2
                val by2 = sinA * b2
                canvas.drawLine(
                    bx2,
                    by2,
                    bx2 + cos(angle + 0.58).toFloat() * b2Len,
                    by2 + sin(angle + 0.58).toFloat() * b2Len,
                    crystalPaint,
                )
                canvas.drawLine(
                    bx2,
                    by2,
                    bx2 + cos(angle - 0.58).toFloat() * b2Len,
                    by2 + sin(angle - 0.58).toFloat() * b2Len,
                    crystalPaint,
                )
            }
        }
    }

    /**
     * 绘制亮芯柔焦中雪粒（免每帧分配 RadialGradient：采用双层柔和同心圆晕，兼顾质感与 60fps 零 GC）。
     */
    fun drawSoftSnowDot(
        canvas: Canvas,
        x: Float,
        y: Float,
        radius: Float,
        alpha: Float,
    ) {
        val safeA = alpha.coerceIn(0f, 1f)
        if (safeA <= 0.01f || radius <= 0.2f) return
        dotPaint.color = Color.argb((safeA * 72f).roundToInt(), 186, 230, 253)
        canvas.drawCircle(x, y, radius * 1.75f, dotPaint)
        dotPaint.color = Color.argb((safeA * 140f).roundToInt(), 224, 245, 255)
        canvas.drawCircle(x, y, radius * 1.15f, dotPaint)
        dotPaint.color = Color.argb((safeA * 245f).roundToInt(), 255, 255, 255)
        canvas.drawCircle(x, y, radius * 0.68f, dotPaint)
    }

    /**
     * 绘制柔和 3D 起伏积雪脊（顶白、底微淡冰蓝）。
     */
    fun drawWavySnowRidge(
        canvas: Canvas,
        x0: Float,
        x1: Float,
        baseY: Float,
        maxThickness: Float,
        seed: Float,
        density: Float,
    ) {
        if (maxThickness <= 0.35f * density || x1 <= x0 + 2f) return
        val span = x1 - x0
        val steps = (span / (5f * density)).roundToInt().coerceIn(10, 48)
        ridgePath.reset()
        ridgePath.moveTo(x0, baseY + 0.6f * density)
        for (i in 0..steps) {
            val u = i.toFloat() / steps
            val x = x0 + span * u
            val edgeEnv = sin(u * Math.PI).toFloat().coerceAtLeast(0f).pow(0.72f)
            val wave = 0.58f +
                0.24f * sin(u * Math.PI * 3.2 + seed).toFloat() +
                0.18f * cos(u * Math.PI * 6.5 - seed * 1.7).toFloat()
            val h = maxThickness * edgeEnv * wave
            ridgePath.lineTo(x, baseY - h)
        }
        ridgePath.lineTo(x1, baseY + 0.6f * density)
        ridgePath.close()

        ridgePaint.shader = LinearGradient(
            0f,
            baseY - maxThickness - density,
            0f,
            baseY + density,
            intArrayOf(
                Color.argb(245, 255, 255, 255),
                Color.argb(235, 232, 245, 255),
                Color.argb(184, 186, 224, 252),
            ),
            floatArrayOf(0f, 0.68f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(ridgePath, ridgePaint)
    }

    /**
     * 供需要单次精细冰晶光晕的滑块或大雪花使用。
     */
    fun createSnowGlowShader(cx: Float, cy: Float, radius: Float, alpha: Float): RadialGradient {
        val safeA = alpha.coerceIn(0f, 1f)
        return RadialGradient(
            cx,
            cy,
            radius.coerceAtLeast(1f),
            intArrayOf(
                Color.argb((safeA * 190f).roundToInt(), 255, 255, 255),
                Color.argb((safeA * 102f).roundToInt(), 188, 232, 255),
                Color.argb(0, 188, 232, 255),
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}
