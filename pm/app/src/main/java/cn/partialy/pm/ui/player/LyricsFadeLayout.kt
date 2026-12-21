package cn.partialy.pm.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** 两种完整歌词共用硬件垂直边缘淡出，只对顶底窄条做透明遮罩，避免全屏 saveLayer 开销；并支持纯 GPU 底部动态裁剪羽化。 */
class LyricsFadeLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private val fadeGradient = LinearGradient(
        0f,
        0f,
        0f,
        1f,
        Color.TRANSPARENT,
        Color.BLACK,
        Shader.TileMode.CLAMP,
    )
    private val fadeMatrix = Matrix()
    private val fadeOutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = fadeGradient
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    /** 纯 GPU 底部避让距离（像素）：仅触发 invalidate，不触发 requestLayout，供纯歌词态丝滑展开/收起。 */
    var dynamicBottomInsetPx: Float = 0f
        set(value) {
            val clamped = value.coerceAtLeast(0f)
            if (kotlin.math.abs(field - clamped) < 0.25f) return
            field = clamped
            invalidate()
        }

    init {
        setWillNotDraw(false)
        isVerticalFadingEdgeEnabled = true
    }

    override fun getTopFadingEdgeStrength(): Float = 1f

    override fun getBottomFadingEdgeStrength(): Float =
        if (dynamicBottomInsetPx > 0.5f) 0f else 1f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h <= 0) return
        val fadePx = (24f * resources.displayMetrics.density).roundToInt()
            .coerceAtMost((h * 0.25f).roundToInt())
        setFadingEdgeLength(fadePx)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (dynamicBottomInsetPx <= 0.5f || width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        val clipBottom = (height - dynamicBottomInsetPx).coerceIn(0f, height.toFloat())
        if (clipBottom <= 1f) return
        val save = canvas.saveLayer(0f, 0f, width.toFloat(), clipBottom, null)
        super.dispatchDraw(canvas)
        val fadeLen = (28f * resources.displayMetrics.density).coerceAtMost(clipBottom * 0.25f)
        if (fadeLen > 0.5f) {
            val fadeTop = clipBottom - fadeLen
            fadeMatrix.setScale(1f, fadeLen)
            fadeMatrix.postTranslate(0f, fadeTop)
            fadeGradient.setLocalMatrix(fadeMatrix)
            canvas.drawRect(0f, fadeTop, width.toFloat(), clipBottom, fadeOutPaint)
        }
        canvas.restoreToCount(save)
    }
}
