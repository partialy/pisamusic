package cn.partialy.pm.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RenderNode
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.FrameLayout
import kotlin.math.ceil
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
    private val contentNode = RenderNode("lyrics_fade_content")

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

    override fun onDetachedFromWindow() {
        contentNode.discardDisplayList()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (dynamicBottomInsetPx <= 0.5f || width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        val clipBottom = (height - dynamicBottomInsetPx).coerceIn(0f, height.toFloat())
        if (clipBottom <= 1f) return
        val fadeLen = (28f * resources.displayMetrics.density).coerceAtMost(clipBottom * 0.25f)
        if (!canvas.isHardwareAccelerated || fadeLen <= 0.5f) {
            val save = canvas.saveLayer(0f, 0f, width.toFloat(), clipBottom, null)
            super.dispatchDraw(canvas)
            if (fadeLen > 0.5f) {
                val fadeTop = clipBottom - fadeLen
                fadeMatrix.setScale(1f, fadeLen)
                fadeMatrix.postTranslate(0f, fadeTop)
                fadeGradient.setLocalMatrix(fadeMatrix)
                canvas.drawRect(0f, fadeTop, width.toFloat(), clipBottom, fadeOutPaint)
            }
            canvas.restoreToCount(save)
            return
        }

        // 仅录制一次子视图 DisplayList：上半区直绘主缓冲（零 saveLayer），仅在底部 28dp 羽化窄带开离屏层
        val clipBottomInt = ceil(clipBottom.toDouble()).toInt().coerceIn(1, height)
        val fadeTop = (clipBottom - fadeLen).coerceAtLeast(0f)
        contentNode.setPosition(0, 0, width, clipBottomInt)
        val recCanvas = contentNode.beginRecording(width, clipBottomInt)
        try {
            super.dispatchDraw(recCanvas)
        } finally {
            contentNode.endRecording()
        }

        if (fadeTop > 0.5f) {
            val saveTop = canvas.save()
            canvas.clipRect(0f, 0f, width.toFloat(), fadeTop)
            canvas.drawRenderNode(contentNode)
            canvas.restoreToCount(saveTop)
        }

        val saveFade = canvas.saveLayer(0f, fadeTop, width.toFloat(), clipBottom, null)
        canvas.drawRenderNode(contentNode)
        fadeMatrix.setScale(1f, fadeLen)
        fadeMatrix.postTranslate(0f, fadeTop)
        fadeGradient.setLocalMatrix(fadeMatrix)
        canvas.drawRect(0f, fadeTop, width.toFloat(), clipBottom, fadeOutPaint)
        canvas.restoreToCount(saveFade)
    }
}
