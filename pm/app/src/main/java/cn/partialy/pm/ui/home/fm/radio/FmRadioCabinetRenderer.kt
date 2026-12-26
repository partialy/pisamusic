package cn.partialy.pm.ui.home.fm.radio

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import cn.partialy.pm.network.fm.FmSource
import kotlin.math.min

/**
 * 收音机静态外壳离屏烘焙 + 右侧动态滚花音量旋钮与右下角 `VOL x/max · FM X` 铭牌绘制。
 * 几何基准严格对齐定稿逻辑坐标 `348 × 224`。
 */
internal class FmRadioCabinetRenderer {
    private var bakedBitmap: Bitmap? = null
    private var bakedWidth = 0
    private var bakedHeight = 0
    private var bakedSource: FmSource? = null
    private var bakedDark: Boolean = false

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
        textSize = 7.5f
    }
    private val rect = RectF()
    private val knobRect = RectF(KNOB_X, KNOB_Y, KNOB_X + KNOB_W, KNOB_Y + KNOB_H)
    private val knobClipPath = android.graphics.Path().apply {
        addRoundRect(knobRect, 5f, 5f, android.graphics.Path.Direction.CW)
    }

    private var cachedKnobShaderKey: Int = Int.MIN_VALUE
    private var knobFillShader: LinearGradient? = null
    private var knobActiveStrokeShader: LinearGradient? = null
    private var cachedNameplateVolume: Int = Int.MIN_VALUE
    private var cachedNameplateMax: Int = Int.MIN_VALUE
    private var cachedNameplateSource: FmSource? = null
    private var cachedNameplateText: String = ""

    val knobHitRect: RectF = RectF(KNOB_X - 12f, KNOB_Y - 14f, KNOB_X + KNOB_W + 14f, KNOB_Y + KNOB_H + 14f)

    fun drawStaticCabinet(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        source: FmSource,
        pal: FmRadioPalette,
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val needRebuild = bakedBitmap == null ||
            bakedWidth != viewWidth ||
            bakedHeight != viewHeight ||
            bakedSource != source ||
            bakedDark != pal.isDark
        if (needRebuild) {
            bakedBitmap?.recycle()
            bakedBitmap = bakeCabinet(viewWidth, viewHeight, pal)
            bakedWidth = viewWidth
            bakedHeight = viewHeight
            bakedSource = source
            bakedDark = pal.isDark
        }
        bakedBitmap?.let { canvas.drawBitmap(it, 0f, 0f, bitmapPaint) }
    }

    /**
     * 动态前景层：右侧突起金属滚花旋钮（随手势滚动）+ 右下角铭牌（调音时短暂高亮当前主色，无遮罩、无抖动）。
     */
    fun drawDynamicForeground(
        canvas: Canvas,
        source: FmSource,
        pal: FmRadioPalette,
        knobScrollPx: Float,
        knobActive: Boolean,
        volume: Int,
        volumeMax: Int,
        volumeHighlightActive: Boolean,
    ) {
        val shaderKey = (source.ordinal shl 1) or (if (pal.isDark) 1 else 0)
        if (cachedKnobShaderKey != shaderKey || knobFillShader == null || knobActiveStrokeShader == null) {
            cachedKnobShaderKey = shaderKey
            knobFillShader = LinearGradient(
                KNOB_X, KNOB_Y, KNOB_X, KNOB_Y + KNOB_H,
                intArrayOf(pal.metalC, pal.metalA, pal.metalB, pal.metalC, pal.metalB),
                floatArrayOf(0f, 0.22f, 0.54f, 0.84f, 1f),
                Shader.TileMode.CLAMP,
            )
            knobActiveStrokeShader = LinearGradient(
                KNOB_X, KNOB_Y, KNOB_X, KNOB_Y + KNOB_H,
                pal.accentLight, pal.accent,
                Shader.TileMode.CLAMP,
            )
        }

        // 1. 右侧滚花音量旋钮
        canvas.save()
        paint.style = Paint.Style.FILL
        paint.shader = knobFillShader
        paint.setShadowLayer(
            if (knobActive) 10f else 5f,
            2f,
            2f,
            if (knobActive) pal.knobGlow else Color.argb(80, 0, 0, 0),
        )
        canvas.drawRoundRect(knobRect, 5f, 5f, paint)
        paint.clearShadowLayer()
        paint.shader = null

        // 滚花防滑齿纹
        canvas.save()
        canvas.clipPath(knobClipPath)
        val pitch = 5.4f
        val phase = ((knobScrollPx % pitch) + pitch) % pitch
        paint.style = Paint.Style.STROKE
        var y = KNOB_Y - pitch
        while (y < KNOB_Y + KNOB_H + pitch) {
            val gy = y + phase
            paint.color = Color.argb(72, 0, 0, 0)
            paint.strokeWidth = 1.15f
            canvas.drawLine(KNOB_X + 2f, gy, KNOB_X + KNOB_W - 1f, gy, paint)
            paint.color = Color.argb(112, 255, 255, 255)
            paint.strokeWidth = 0.75f
            canvas.drawLine(KNOB_X + 2f, gy + 1.15f, KNOB_X + KNOB_W - 1f, gy + 1.15f, paint)
            y += pitch
        }
        if (knobActive) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.shader = knobActiveStrokeShader
            rect.set(KNOB_X + 0.5f, KNOB_Y + 0.5f, KNOB_X + KNOB_W - 0.5f, KNOB_Y + KNOB_H - 0.5f)
            canvas.drawRoundRect(rect, 5f, 5f, paint)
            paint.shader = null
        }
        canvas.restore()
        canvas.restore()

        // 2. 右下角铭牌
        if (cachedNameplateVolume != volume || cachedNameplateMax != volumeMax || cachedNameplateSource != source) {
            cachedNameplateVolume = volume
            cachedNameplateMax = volumeMax
            cachedNameplateSource = source
            cachedNameplateText = "VOL $volume/$volumeMax  ·  FM ${source.badge}"
        }
        textPaint.color = if (volumeHighlightActive) pal.accent else pal.sub
        canvas.drawText(
            cachedNameplateText,
            BODY_X + BODY_W - 20f,
            BODY_Y + BODY_H - 2.6f,
            textPaint,
        )
    }

    fun release() {
        bakedBitmap?.recycle()
        bakedBitmap = null
        bakedWidth = 0
        bakedHeight = 0
    }

    private fun bakeCabinet(viewWidth: Int, viewHeight: Int, pal: FmRadioPalette): Bitmap {
        val bmp = Bitmap.createBitmap(viewWidth, viewHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val scale = min(viewWidth / LOGICAL_W, viewHeight / LOGICAL_H)
        c.scale(scale, scale)

        // 1. 底部左右防滑橡胶机脚
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = pal.footColor
        rect.set(BODY_X + 28f, BODY_Y + BODY_H - 3f, BODY_X + 56f, BODY_Y + BODY_H + 4f)
        c.drawRoundRect(rect, 3.5f, 3.5f, paint)
        rect.set(BODY_X + BODY_W - 56f, BODY_Y + BODY_H - 3f, BODY_X + BODY_W - 28f, BODY_Y + BODY_H + 4f)
        c.drawRoundRect(rect, 3.5f, 3.5f, paint)

        // 2. 顶部左侧紧凑拉杆天线
        paint.shader = LinearGradient(BODY_X + 32f, BODY_Y - 5f, BODY_X + 48f, BODY_Y - 5f,
            intArrayOf(pal.metalC, pal.metalA, pal.metalC), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        rect.set(BODY_X + 32f, BODY_Y - 4f, BODY_X + 48f, BODY_Y + 3f)
        c.drawRoundRect(rect, 2.5f, 2.5f, paint)
        paint.shader = null

        val ax0 = BODY_X + 40f
        val ay0 = BODY_Y - 3f
        val ax1 = BODY_X + 112f
        val ay1 = 6f
        val ax2 = BODY_X + 160f
        val ay2 = 4.2f
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = pal.metalC
        paint.strokeWidth = 3.6f
        c.drawLine(ax0, ay0, ax1, ay1, paint)
        paint.color = pal.metalA
        paint.strokeWidth = 1.4f
        c.drawLine(ax0, ay0 - 0.6f, ax1, ay1 - 0.6f, paint)
        paint.color = pal.metalC
        paint.strokeWidth = 2.3f
        c.drawLine(ax1, ay1, ax2, ay2, paint)
        paint.color = pal.metalA
        paint.strokeWidth = 0.9f
        c.drawLine(ax1, ay1 - 0.4f, ax2, ay2 - 0.4f, paint)

        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(ax2 - 1f, ay2 - 1f, 3.2f,
            intArrayOf(Color.WHITE, pal.metalB, pal.metalC), floatArrayOf(0.1f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(ax2, ay2, 3.0f, paint)
        paint.shader = null

        // 3. 顶部右侧物理顶键
        paint.shader = LinearGradient(0f, BODY_Y - 5f, 0f, BODY_Y + 1f, pal.metalA, pal.metalC, Shader.TileMode.CLAMP)
        rect.set(BODY_X + BODY_W - 74f, BODY_Y - 4f, BODY_X + BODY_W - 52f, BODY_Y + 2f)
        c.drawRoundRect(rect, 2.5f, 2.5f, paint)
        rect.set(BODY_X + BODY_W - 46f, BODY_Y - 4f, BODY_X + BODY_W - 30f, BODY_Y + 2f)
        c.drawRoundRect(rect, 2.5f, 2.5f, paint)
        paint.shader = null

        // 4. 厚壳体与单色微光阴影
        rect.set(BODY_X, BODY_Y, BODY_X + BODY_W, BODY_Y + BODY_H)
        paint.shader = LinearGradient(BODY_X, BODY_Y, BODY_X + BODY_W, BODY_Y + BODY_H,
            intArrayOf(pal.shellTop, pal.shellMid, pal.shellBot), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        paint.setShadowLayer(14f, 0f, 6f, pal.shadow)
        c.drawRoundRect(rect, BODY_R, BODY_R, paint)
        paint.clearShadowLayer()
        paint.shader = null

        // 壳体单色环境光晕 + 喷砂微粒
        c.save()
        val bodyPath = android.graphics.Path().apply { addRoundRect(rect, BODY_R, BODY_R, android.graphics.Path.Direction.CW) }
        c.clipPath(bodyPath)
        paint.shader = RadialGradient(
            BODY_X + BODY_W - 48f, BODY_Y + BODY_H - 28f, 175f,
            intArrayOf(pal.auraRgba, Color.TRANSPARENT),
            floatArrayOf(0.05f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(rect, paint)
        paint.shader = BitmapShader(sharedNoiseBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        paint.alpha = if (pal.isDark) 132 else 76
        c.drawRect(rect, paint)
        paint.alpha = 255
        paint.shader = null
        c.restore()

        // 5. CNC 倒角亮边
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.3f
        val midRim = if (pal.isDark) Color.argb(16, 255, 255, 255) else Color.argb(184, 255, 255, 255)
        paint.shader = LinearGradient(BODY_X, BODY_Y, BODY_X + BODY_W, BODY_Y + BODY_H,
            intArrayOf(pal.rimHi, midRim, pal.rimLo), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        rect.set(BODY_X + 0.7f, BODY_Y + 0.7f, BODY_X + BODY_W - 0.7f, BODY_Y + BODY_H - 0.7f)
        c.drawRoundRect(rect, BODY_R, BODY_R, paint)
        paint.shader = null

        // 6. 内嵌前面板
        val fx = BODY_X + 7f
        val fy = BODY_Y + 7f
        val fw = BODY_W - 14f
        val fh = BODY_H - 17f
        val fr = 18f
        rect.set(fx, fy, fx + fw, fy + fh)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(fx, fy, fx, fy + fh, pal.faceTop, pal.faceBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, fr, fr, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.1f
        paint.color = pal.faceInsetShadow
        c.drawRoundRect(rect, fr, fr, paint)

        // 7. 底沿 6 孔微扬声器
        paint.style = Paint.Style.FILL
        paint.color = pal.faceInsetShadow
        for (i in 0 until 6) {
            c.drawCircle(BODY_X + 30f + i * 7f, BODY_Y + BODY_H - 5.2f, 1.3f, paint)
        }
        return bmp
    }

    companion object {
        private val sharedNoiseBitmap: Bitmap by lazy { createNoiseTile() }

        private fun createNoiseTile(): Bitmap {
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(size * size)
            var seed = 42197
            for (i in pixels.indices) {
                seed = seed * 1664525 + 1013904223
                val v = (seed ushr 24) and 0xFF
                val a = when {
                    v > 230 -> 24
                    v < 25 -> 20
                    else -> 9
                }
                pixels[i] = Color.argb(a, v, v, v)
            }
            bmp.setPixels(pixels, 0, size, 0, 0, size, size)
            return bmp
        }

        const val LOGICAL_W = 348f
        const val LOGICAL_H = 224f
        const val BODY_X = 8f
        const val BODY_Y = 18f
        const val BODY_W = 324f
        const val BODY_H = 190f
        const val BODY_R = 24f
        const val KNOB_X = BODY_X + BODY_W - 2f
        const val KNOB_Y = BODY_Y + 62f
        const val KNOB_W = 13f
        const val KNOB_H = 62f
    }
}
