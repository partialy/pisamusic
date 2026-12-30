package cn.partialy.pm.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * 支持动态右侧羽化渐隐裁切的水平容器，用于播放页转场共享标题行与右侧控件无缝衔接。
 * 全程仅触发 invalidate，不触发 requestLayout；内容未溢出时直绘无离屏开销。
 */
class PmHorizontalFadeLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var clipRightPx: Float = -1f
    private var fadeWidthPx: Float = 0f

    private val fadeGradient = LinearGradient(
        0f,
        0f,
        1f,
        0f,
        intArrayOf(0x00000000, 0x3D000000, 0xB8000000.toInt(), 0xFF000000.toInt()),
        floatArrayOf(0f, 0.35f, 0.70f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val fadeMatrix = Matrix()
    private val fadeOutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = fadeGradient
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    fun setDynamicRightFade(clipRightPx: Float, fadeWidthPx: Float) {
        val nextClip = clipRightPx.coerceAtLeast(0f)
        val nextFade = fadeWidthPx.coerceAtLeast(0f)
        if (abs(this.clipRightPx - nextClip) < 0.25f && abs(this.fadeWidthPx - nextFade) < 0.25f) {
            return
        }
        this.clipRightPx = nextClip
        this.fadeWidthPx = nextFade
        invalidate()
    }

    fun clearDynamicRightFade() {
        if (clipRightPx < 0f && fadeWidthPx == 0f) return
        clipRightPx = -1f
        fadeWidthPx = 0f
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (clipRightPx <= 0f || width <= 0 || height <= 0 || width <= clipRightPx + 0.5f) {
            super.dispatchDraw(canvas)
            return
        }

        val clipRight = clipRightPx.coerceIn(1f, width.toFloat())
        val overflow = width - clipRight
        val maxFade = fadeWidthPx.coerceAtMost(clipRight * MAX_FADE_RATIO)
        val effectiveFade = (maxFade * (overflow / (FULL_FADE_OVERFLOW_DP * density)).coerceIn(MIN_FADE_SCALE, 1f))
            .coerceAtMost(clipRight * MAX_FADE_RATIO)

        val saveCount = canvas.saveLayer(0f, 0f, clipRight, height.toFloat(), null)
        try {
            canvas.clipRect(0f, 0f, clipRight, height.toFloat())
            super.dispatchDraw(canvas)
            if (effectiveFade > 0.5f) {
                val fadeStart = (clipRight - effectiveFade).coerceAtLeast(0f)
                val span = clipRight - fadeStart
                if (span > 0.5f) {
                    fadeMatrix.reset()
                    fadeMatrix.setScale(span, 1f)
                    fadeMatrix.postTranslate(fadeStart, 0f)
                    fadeGradient.setLocalMatrix(fadeMatrix)
                    canvas.drawRect(fadeStart, 0f, clipRight, height.toFloat(), fadeOutPaint)
                }
            }
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    private companion object {
        const val FULL_FADE_OVERFLOW_DP = 8f
        const val MIN_FADE_SCALE = 0.45f
        const val MAX_FADE_RATIO = 0.45f
    }
}
