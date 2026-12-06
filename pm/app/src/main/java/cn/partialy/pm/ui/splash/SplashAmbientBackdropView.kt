package cn.partialy.pm.ui.splash

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import cn.partialy.pm.utils.SettingsPrefs

/**
 * 焕新启动页全屏氛围背景：底层线性渐变 + 顶部双侧与底部中央三处椭圆柔光。
 * 仅在尺寸或配色变化时构建 Shader，绘制阶段零对象分配。
 */
class SplashAmbientBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint2 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint3 = Paint(Paint.ANTI_ALIAS_FLAG)

    private val glowMatrix1 = Matrix()
    private val glowMatrix2 = Matrix()
    private val glowMatrix3 = Matrix()

    private var currentPalette: SplashThemePalette =
        SplashThemePalettes.forScheme(SettingsPrefs.SplashColorScheme.Sky)
    private var nightMode: Boolean = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setPalette(palette: SplashThemePalette, isNight: Boolean) {
        if (currentPalette == palette && nightMode == isNight) return
        currentPalette = palette
        nightMode = isNight
        if (width > 0 && height > 0) {
            rebuildShaders(width, height)
            invalidate()
        }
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
        canvas.drawRect(0f, 0f, w, h, glowPaint3)
        canvas.drawRect(0f, 0f, w, h, glowPaint2)
        canvas.drawRect(0f, 0f, w, h, glowPaint1)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val fw = w.toFloat()
        val fh = h.toFloat()
        val p = currentPalette

        if (nightMode) {
            basePaint.shader = LinearGradient(
                0f, 0f, 0f, fh,
                intArrayOf(0xFF162238.toInt(), 0xFF131926.toInt(), 0xFF111318.toInt()),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP,
            )
            glowPaint1.shader = buildEllipticalGlow(
                cx = fw * 0.16f,
                cy = 0f,
                rx = fw * 0.92f,
                ry = fh * 0.46f,
                startColor = p.glowDark1,
                stopFade = 0.72f,
                matrix = glowMatrix1,
            )
            glowPaint2.shader = buildEllipticalGlow(
                cx = fw * 0.88f,
                cy = fh * 0.04f,
                rx = fw * 0.84f,
                ry = fh * 0.44f,
                startColor = p.glowDark2,
                stopFade = 0.72f,
                matrix = glowMatrix2,
            )
            glowPaint3.shader = buildEllipticalGlow(
                cx = fw * 0.50f,
                cy = fh * 0.96f,
                rx = fw * 0.76f,
                ry = fh * 0.32f,
                startColor = p.glowDark3,
                stopFade = 0.74f,
                matrix = glowMatrix3,
            )
        } else {
            basePaint.shader = LinearGradient(
                0f, 0f, 0f, fh,
                intArrayOf(0xFFE8F3FF.toInt(), 0xFFF3F8FF.toInt(), 0xFFFBFBFD.toInt()),
                floatArrayOf(0f, 0.36f, 1f),
                Shader.TileMode.CLAMP,
            )
            glowPaint1.shader = buildEllipticalGlow(
                cx = fw * 0.16f,
                cy = 0f,
                rx = fw * 0.92f,
                ry = fh * 0.48f,
                startColor = p.glowLight1,
                stopFade = 0.72f,
                matrix = glowMatrix1,
            )
            glowPaint2.shader = buildEllipticalGlow(
                cx = fw * 0.88f,
                cy = fh * 0.04f,
                rx = fw * 0.84f,
                ry = fh * 0.46f,
                startColor = p.glowLight2,
                stopFade = 0.72f,
                matrix = glowMatrix2,
            )
            glowPaint3.shader = buildEllipticalGlow(
                cx = fw * 0.50f,
                cy = fh * 0.96f,
                rx = fw * 0.80f,
                ry = fh * 0.34f,
                startColor = p.glowLight3,
                stopFade = 0.74f,
                matrix = glowMatrix3,
            )
        }
    }

    private fun buildEllipticalGlow(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        startColor: Int,
        stopFade: Float,
        matrix: Matrix,
    ): RadialGradient {
        val transparentColor = startColor and 0x00FFFFFF
        val gradient = RadialGradient(
            0f,
            0f,
            1f,
            intArrayOf(startColor, transparentColor, transparentColor),
            floatArrayOf(0f, stopFade, 1f),
            Shader.TileMode.CLAMP,
        )
        matrix.reset()
        matrix.postScale(rx.coerceAtLeast(1f), ry.coerceAtLeast(1f))
        matrix.postTranslate(cx, cy)
        gradient.setLocalMatrix(matrix)
        return gradient
    }
}
