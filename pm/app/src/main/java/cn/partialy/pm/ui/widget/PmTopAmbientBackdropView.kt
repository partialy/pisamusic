package cn.partialy.pm.ui.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/**
 * PM 全站通用顶部淡蓝白氛围弥散渐变背景（对齐 UI_DESIGN_SPEC.md §2.2）。
 * 由底层垂直渐变 + 左上/右上双椭圆径向柔光构成，并在底部自然融入页面画布色（#FBFBFD / #111318）。
 * 所有 Shader 在尺寸变化时预构建并缓存，滚动及重绘期间零对象分配。
 */
class PmTopAmbientBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leftGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rightGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val leftGlowMatrix = Matrix()
    private val rightGlowMatrix = Matrix()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawRect(0f, 0f, w, h, basePaint)
        canvas.drawRect(0f, 0f, w, h, rightGlowPaint)
        canvas.drawRect(0f, 0f, w, h, leftGlowPaint)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val fw = w.toFloat()
        val fh = h.toFloat()
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        if (night) {
            basePaint.shader = LinearGradient(
                0f, 0f, 0f, fh,
                intArrayOf(0xFF162238.toInt(), 0xFF131926.toInt(), 0xFF111318.toInt()),
                floatArrayOf(0f, 0.44f, 1f),
                Shader.TileMode.CLAMP,
            )
            // radial-gradient(ellipse 84% 58% at 18% 0%, rgba(56, 189, 248, 0.22) 0%, transparent 72%)
            leftGlowPaint.shader = buildEllipticalGlow(
                cx = fw * 0.18f,
                cy = 0f,
                rx = fw * 0.84f,
                ry = fh * 0.58f,
                startColor = 0x3838BDF8,
                endColor = 0x0038BDF8,
                matrix = leftGlowMatrix,
            )
            // radial-gradient(ellipse 76% 54% at 86% 4%, rgba(96, 165, 250, 0.18) 0%, transparent 72%)
            rightGlowPaint.shader = buildEllipticalGlow(
                cx = fw * 0.86f,
                cy = fh * 0.04f,
                rx = fw * 0.76f,
                ry = fh * 0.54f,
                startColor = 0x2E60A5FA,
                endColor = 0x0060A5FA,
                matrix = rightGlowMatrix,
            )
        } else {
            basePaint.shader = LinearGradient(
                0f, 0f, 0f, fh,
                intArrayOf(0xFFE8F3FF.toInt(), 0xFFF3F8FF.toInt(), 0xFFFBFBFD.toInt()),
                floatArrayOf(0f, 0.46f, 1f),
                Shader.TileMode.CLAMP,
            )
            // radial-gradient(ellipse 86% 62% at 18% 0%, rgba(125, 200, 255, 0.30) 0%, transparent 72%)
            leftGlowPaint.shader = buildEllipticalGlow(
                cx = fw * 0.18f,
                cy = 0f,
                rx = fw * 0.86f,
                ry = fh * 0.62f,
                startColor = 0x4D7DC8FF,
                endColor = 0x007DC8FF,
                matrix = leftGlowMatrix,
            )
            // radial-gradient(ellipse 78% 58% at 86% 4%, rgba(165, 216, 255, 0.28) 0%, transparent 72%)
            rightGlowPaint.shader = buildEllipticalGlow(
                cx = fw * 0.86f,
                cy = fh * 0.04f,
                rx = fw * 0.78f,
                ry = fh * 0.58f,
                startColor = 0x47A5D8FF,
                endColor = 0x00A5D8FF,
                matrix = rightGlowMatrix,
            )
        }
    }

    private fun buildEllipticalGlow(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        startColor: Int,
        endColor: Int,
        matrix: Matrix,
    ): RadialGradient {
        val gradient = RadialGradient(
            0f,
            0f,
            1f,
            intArrayOf(startColor, endColor, endColor),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        matrix.reset()
        matrix.postScale(rx.coerceAtLeast(1f), ry.coerceAtLeast(1f))
        matrix.postTranslate(cx, cy)
        gradient.setLocalMatrix(matrix)
        return gradient
    }
}
