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
import androidx.appcompat.widget.AppCompatTextView

/**
 * 迷你播放器单行歌名视图：禁用省略号截断，仅在内容超出可用宽度时
 * 于末尾靠近按钮侧施加 4-stop smoothstep DST_OUT 透明羽化渐隐。
 * 短歌名走直绘路径，零离屏 saveLayer 开销；兼容纯色、磨砂、液态玻璃与气泡水底盘。
 */
class MiniPlayerFadingTitleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle,
) : AppCompatTextView(context, attrs, defStyleAttr) {

    var fadeWidthDp: Float = DEFAULT_FADE_WIDTH_DP
        set(value) {
            val clamped = value.coerceAtLeast(0f)
            if (field == clamped) return
            field = clamped
            invalidate()
        }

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

    init {
        isSingleLine = true
        maxLines = 1
        ellipsize = null
        setHorizontallyScrolling(true)
        isHorizontalFadingEdgeEnabled = false
    }

    override fun onDraw(canvas: Canvas) {
        val textLayout = layout
        val availableW = width - totalPaddingLeft - totalPaddingRight
        if (textLayout == null || textLayout.lineCount <= 0 || availableW <= 0 || text.isNullOrEmpty()) {
            super.onDraw(canvas)
            return
        }

        val lineWidth = textLayout.getLineWidth(0)
        val overflow = lineWidth - availableW
        if (overflow <= 0.5f) {
            super.onDraw(canvas)
            return
        }

        val density = resources.displayMetrics.density
        val maxFade = (fadeWidthDp * density).coerceAtMost(availableW * MAX_FADE_RATIO)
        val effectiveFade = (maxFade * (overflow / (FULL_FADE_OVERFLOW_DP * density)).coerceIn(MIN_FADE_SCALE, 1f))
            .coerceAtMost(availableW * MAX_FADE_RATIO)
        if (effectiveFade <= 0.5f) {
            super.onDraw(canvas)
            return
        }

        val layerLeft = scrollX.toFloat()
        val layerTop = scrollY.toFloat()
        val layerRight = layerLeft + width
        val layerBottom = layerTop + height
        val saveCount = canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, null)
        try {
            super.onDraw(canvas)
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
            if (isRtl) {
                val fadeStart = layerLeft + totalPaddingLeft
                val fadeEnd = (fadeStart + effectiveFade).coerceAtMost(layerRight - totalPaddingRight)
                val span = fadeEnd - fadeStart
                if (span > 0.5f) {
                    fadeMatrix.reset()
                    fadeMatrix.setScale(-span, 1f)
                    fadeMatrix.postTranslate(fadeEnd, 0f)
                    fadeGradient.setLocalMatrix(fadeMatrix)
                    canvas.drawRect(fadeStart, layerTop, fadeEnd, layerBottom, fadeOutPaint)
                }
            } else {
                val fadeEnd = layerRight - totalPaddingRight
                val fadeStart = (fadeEnd - effectiveFade).coerceAtLeast(layerLeft + totalPaddingLeft)
                val span = fadeEnd - fadeStart
                if (span > 0.5f) {
                    fadeMatrix.reset()
                    fadeMatrix.setScale(span, 1f)
                    fadeMatrix.postTranslate(fadeStart, 0f)
                    fadeGradient.setLocalMatrix(fadeMatrix)
                    canvas.drawRect(fadeStart, layerTop, fadeEnd, layerBottom, fadeOutPaint)
                }
            }
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    companion object {
        const val DEFAULT_FADE_WIDTH_DP = 26f
        private const val FULL_FADE_OVERFLOW_DP = 8f
        private const val MIN_FADE_SCALE = 0.45f
        private const val MAX_FADE_RATIO = 0.45f
    }
}
