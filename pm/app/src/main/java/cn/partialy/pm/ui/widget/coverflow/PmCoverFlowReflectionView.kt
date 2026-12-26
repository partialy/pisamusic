package cn.partialy.pm.ui.widget.coverflow

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import cn.partialy.pm.ui.player.CompactDiscRenderer
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 轻量悬浮倒影视图：
 * - 仅在位图、CD 状态、圆形状态或主色变化时离屏生成小尺寸倒影位图；
 * - 模糊使用预乘 Alpha 盒式模糊，保证圆形/CD 盘面外透明区域不产生黑边；
 * - 圆形普通图先按内切圆 CENTER_CROP 裁剪再翻转倒影，裁剪路径贴合圆底正中物理镜像弧面。
 */
internal class PmCoverFlowReflectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val clipPath = Path()
    private val drawRect = RectF()
    private val topRadii = FloatArray(8)

    private var cornerRadiusPx = PmCoverFlowConfig.DEFAULT_CORNER_RADIUS_DP * resources.displayMetrics.density
    private var isCircular = false
    private var reflectionBitmap: Bitmap? = null
    private var lastSourceIdentity: Bitmap? = null
    private var lastIsCd = false
    private var lastCdTint: Int? = null
    private var lastCircular = false

    init {
        setWillNotDraw(false)
        updateCornerRadii()
    }

    fun setShape(radiusPx: Float, circular: Boolean) {
        val safeRadius = radiusPx.coerceAtLeast(0f)
        if (cornerRadiusPx == safeRadius && isCircular == circular) return
        cornerRadiusPx = safeRadius
        isCircular = circular
        updateCornerRadii()
        if (lastCircular != circular && lastSourceIdentity != null) {
            lastCircular = circular
            rebuildReflectionBitmap(lastSourceIdentity, lastIsCd, lastCdTint)
        }
        invalidate()
    }

    fun setSourceBitmap(bitmap: Bitmap?, isCd: Boolean, cdTint: Int?) {
        val safeBitmap = bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (safeBitmap === lastSourceIdentity &&
            isCd == lastIsCd &&
            cdTint == lastCdTint &&
            isCircular == lastCircular &&
            (reflectionBitmap != null || safeBitmap == null)
        ) {
            return
        }
        lastSourceIdentity = safeBitmap
        lastIsCd = isCd
        lastCdTint = cdTint
        lastCircular = isCircular
        rebuildReflectionBitmap(safeBitmap, isCd, cdTint)
        invalidate()
    }

    fun clear() {
        lastSourceIdentity = null
        lastIsCd = false
        lastCdTint = null
        reflectionBitmap?.recycle()
        reflectionBitmap = null
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        drawRect.set(0f, 0f, w.toFloat(), h.toFloat())
        rebuildClipPath()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = reflectionBitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawBitmap(bmp, null, drawRect, drawPaint)
        canvas.restoreToCount(save)
    }

    private fun updateCornerRadii() {
        topRadii[0] = cornerRadiusPx
        topRadii[1] = cornerRadiusPx
        topRadii[2] = cornerRadiusPx
        topRadii[3] = cornerRadiusPx
        topRadii[4] = 0f
        topRadii[5] = 0f
        topRadii[6] = 0f
        topRadii[7] = 0f
        rebuildClipPath()
    }

    private fun rebuildClipPath() {
        clipPath.reset()
        val w = drawRect.width()
        val h = drawRect.height()
        if (w <= 0f || h <= 0f) return
        if (isCircular) {
            // 物理镜像圆弧：圆顶在 (w/2, 0) 处贴近卡片底部正中，向两侧自然沿圆弧收走
            clipPath.addOval(0f, 0f, w, w, Path.Direction.CW)
        } else {
            clipPath.addRoundRect(drawRect, topRadii, Path.Direction.CW)
        }
    }

    private fun rebuildReflectionBitmap(source: Bitmap?, isCd: Boolean, cdTint: Int?) {
        reflectionBitmap?.recycle()
        reflectionBitmap = null
        if (source == null) return

        val circularMode = isCd || isCircular
        val outW = REFLECTION_BMP_WIDTH
        val outH = if (circularMode) CIRCLE_REFLECTION_BMP_HEIGHT else RECT_REFLECTION_BMP_HEIGHT
        val strip = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip)

        var tempSrcBitmap: Bitmap? = null
        val srcBitmap = when {
            isCd -> {
                val cdSize = REFLECTION_BMP_WIDTH
                Bitmap.createBitmap(cdSize, cdSize, Bitmap.Config.ARGB_8888).also { discBmp ->
                    tempSrcBitmap = discBmp
                    val renderer = CompactDiscRenderer(1f)
                    renderer.setStyle(CompactDiscRenderer.DiscStyle.COMPACT_DISC)
                    renderer.setSize(cdSize, cdSize)
                    renderer.setArtwork(source)
                    renderer.setSurfaceTint(cdTint)
                    renderer.draw(Canvas(discBmp), 0f)
                }
            }
            isCircular -> {
                // 普通圆形图片先按内切圆 CENTER_CROP 绘入透明底画布，避免圆外像素渗入倒影
                val circleSize = REFLECTION_BMP_WIDTH
                Bitmap.createBitmap(circleSize, circleSize, Bitmap.Config.ARGB_8888).also { circleBmp ->
                    tempSrcBitmap = circleBmp
                    val c = Canvas(circleBmp)
                    val circlePath = Path().apply {
                        addCircle(circleSize * 0.5f, circleSize * 0.5f, circleSize * 0.5f, Path.Direction.CW)
                    }
                    c.save()
                    c.clipPath(circlePath)
                    val side = min(source.width, source.height)
                    val srcLeft = (source.width - side) / 2
                    val srcTop = (source.height - side) / 2
                    val cropRect = Rect(srcLeft, srcTop, srcLeft + side, srcTop + side)
                    c.drawBitmap(source, cropRect, Rect(0, 0, circleSize, circleSize), drawPaint)
                    c.restore()
                }
            }
            else -> source
        }

        try {
            val cropFraction = if (circularMode) CIRCLE_SOURCE_BOTTOM_FRACTION else RECT_SOURCE_BOTTOM_FRACTION
            val cropH = (srcBitmap.height * cropFraction).roundToInt().coerceAtLeast(1)
            val srcTop = (srcBitmap.height - cropH).coerceAtLeast(0)
            val srcRect = Rect(0, srcTop, srcBitmap.width, srcBitmap.height)
            val dstRect = RectF(0f, 0f, outW.toFloat(), outH.toFloat())
            canvas.save()
            canvas.scale(1f, -1f, outW * 0.5f, outH * 0.5f)
            canvas.drawBitmap(srcBitmap, srcRect, dstRect, drawPaint)
            canvas.restore()
        } finally {
            tempSrcBitmap?.recycle()
        }

        fastBoxBlurInPlace(strip, radius = if (circularMode) 3 else 4)
        fastBoxBlurInPlace(strip, radius = 2)

        val topAlpha: Int
        val midAlpha: Int
        val midStop: Float
        when {
            isCd -> {
                topAlpha = 92
                midAlpha = 32
                midStop = 0.42f
            }
            isCircular -> {
                topAlpha = 96
                midAlpha = 36
                midStop = 0.44f
            }
            else -> {
                topAlpha = 118
                midAlpha = 46
                midStop = 0.44f
            }
        }
        maskPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            outH.toFloat(),
            intArrayOf(
                Color.argb(topAlpha, 255, 255, 255),
                Color.argb(midAlpha, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
            ),
            floatArrayOf(0f, midStop, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), maskPaint)
        reflectionBitmap = strip
    }

    companion object {
        private const val REFLECTION_BMP_WIDTH = 144
        private const val RECT_REFLECTION_BMP_HEIGHT = 40
        private const val CIRCLE_REFLECTION_BMP_HEIGHT = 36
        private const val RECT_SOURCE_BOTTOM_FRACTION = 0.30f
        private const val CIRCLE_SOURCE_BOTTOM_FRACTION = 0.25f

        /**
         * 预乘 Alpha 可分离盒式模糊：
         * 彻底避免透明像素被写成不透明黑（0xFF000000）导致圆形/CD 边缘出现黑色倒影。
         */
        private fun fastBoxBlurInPlace(bitmap: Bitmap, radius: Int) {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 2 || h <= 2 || radius <= 0) return
            val pixels = IntArray(w * h)
            val temp = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val r = min(radius, min(w, h) - 1)
            val div = r * 2 + 1

            for (y in 0 until h) {
                val row = y * w
                var sumA = 0
                var sumPR = 0
                var sumPG = 0
                var sumPB = 0
                for (dx in -r..r) {
                    val c = pixels[row + dx.coerceIn(0, w - 1)]
                    val a = (c ushr 24) and 0xFF
                    sumA += a
                    sumPR += ((c ushr 16) and 0xFF) * a
                    sumPG += ((c ushr 8) and 0xFF) * a
                    sumPB += (c and 0xFF) * a
                }
                for (x in 0 until w) {
                    val outA = sumA / div
                    temp[row + x] = if (outA <= 0 || sumA <= 0) {
                        0
                    } else {
                        val outR = (sumPR / sumA).coerceIn(0, 255)
                        val outG = (sumPG / sumA).coerceIn(0, 255)
                        val outB = (sumPB / sumA).coerceIn(0, 255)
                        (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                    }
                    val outIdx = (x - r).coerceIn(0, w - 1)
                    val inIdx = (x + r + 1).coerceIn(0, w - 1)
                    val cOut = pixels[row + outIdx]
                    val aOut = (cOut ushr 24) and 0xFF
                    val cIn = pixels[row + inIdx]
                    val aIn = (cIn ushr 24) and 0xFF
                    sumA += aIn - aOut
                    sumPR += ((cIn ushr 16) and 0xFF) * aIn - ((cOut ushr 16) and 0xFF) * aOut
                    sumPG += ((cIn ushr 8) and 0xFF) * aIn - ((cOut ushr 8) and 0xFF) * aOut
                    sumPB += (cIn and 0xFF) * aIn - (cOut and 0xFF) * aOut
                }
            }

            for (x in 0 until w) {
                var sumA = 0
                var sumPR = 0
                var sumPG = 0
                var sumPB = 0
                for (dy in -r..r) {
                    val c = temp[dy.coerceIn(0, h - 1) * w + x]
                    val a = (c ushr 24) and 0xFF
                    sumA += a
                    sumPR += ((c ushr 16) and 0xFF) * a
                    sumPG += ((c ushr 8) and 0xFF) * a
                    sumPB += (c and 0xFF) * a
                }
                for (y in 0 until h) {
                    val outA = sumA / div
                    pixels[y * w + x] = if (outA <= 0 || sumA <= 0) {
                        0
                    } else {
                        val outR = (sumPR / sumA).coerceIn(0, 255)
                        val outG = (sumPG / sumA).coerceIn(0, 255)
                        val outB = (sumPB / sumA).coerceIn(0, 255)
                        (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                    }
                    val outIdx = (y - r).coerceIn(0, h - 1)
                    val inIdx = (y + r + 1).coerceIn(0, h - 1)
                    val cOut = temp[outIdx * w + x]
                    val aOut = (cOut ushr 24) and 0xFF
                    val cIn = temp[inIdx * w + x]
                    val aIn = (cIn ushr 24) and 0xFF
                    sumA += aIn - aOut
                    sumPR += ((cIn ushr 16) and 0xFF) * aIn - ((cOut ushr 16) and 0xFF) * aOut
                    sumPG += ((cIn ushr 8) and 0xFF) * aIn - ((cOut ushr 8) and 0xFF) * aOut
                    sumPB += (cIn and 0xFF) * aIn - (cOut and 0xFF) * aOut
                }
            }

            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }
}
