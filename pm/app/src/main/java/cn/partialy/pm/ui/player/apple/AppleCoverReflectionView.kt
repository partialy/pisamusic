package cn.partialy.pm.ui.player.apple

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
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.util.AttributeSet
import android.view.View
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 极轻量封面镜像倒影视图：
 * - 仅在封面变更时离屏生成一张 144×40 小尺寸倒影位图（提取封面底部条带 -> 垂直翻转 -> 轻量模糊 -> 渐隐遮罩）；
 * - 渲染期每帧仅执行一次 GPU drawBitmap，零逐帧模糊开销，120/144Hz 滑动与缩放流畅无压力；
 * - 同时提供轻量侧边封面柔和虚化位图生成工具给画廊切歌复用。
 */
internal class AppleCoverReflectionView @JvmOverloads constructor(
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

    private var cornerRadiusPx = 14f * resources.displayMetrics.density
    private var reflectionBitmap: Bitmap? = null
    private var lastSourceIdentity: Any? = null

    init {
        setWillNotDraw(false)
        updateCornerRadii()
    }

    fun setCornerRadiusPx(radiusPx: Float) {
        if (cornerRadiusPx == radiusPx) return
        cornerRadiusPx = radiusPx.coerceAtLeast(0f)
        updateCornerRadii()
        invalidate()
    }

    fun setCoverDrawable(drawable: Drawable?) {
        val resolved = unwrapDrawable(drawable)
        val identity: Any? = when (resolved) {
            is BitmapDrawable -> resolved.bitmap
            else -> resolved
        }
        if (identity != null && identity === lastSourceIdentity && reflectionBitmap != null) {
            return
        }
        lastSourceIdentity = identity
        rebuildReflectionBitmap(resolved)
        invalidate()
    }

    fun clearReflection() {
        lastSourceIdentity = null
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
        if (drawRect.width() > 0f && drawRect.height() > 0f) {
            clipPath.addRoundRect(drawRect, topRadii, Path.Direction.CW)
        }
    }

    private fun rebuildReflectionBitmap(source: Drawable?) {
        reflectionBitmap?.recycle()
        reflectionBitmap = null
        if (source == null) return

        val outW = REFLECTION_BMP_WIDTH
        val outH = REFLECTION_BMP_HEIGHT
        val strip = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip)

        val srcBitmap = (source as? BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (srcBitmap != null) {
            val cropH = (srcBitmap.height * SOURCE_BOTTOM_FRACTION).roundToInt().coerceAtLeast(1)
            val srcTop = (srcBitmap.height - cropH).coerceAtLeast(0)
            val srcRect = Rect(0, srcTop, srcBitmap.width, srcBitmap.height)
            val dstRect = RectF(0f, 0f, outW.toFloat(), outH.toFloat())
            canvas.save()
            canvas.scale(1f, -1f, outW * 0.5f, outH * 0.5f)
            canvas.drawBitmap(srcBitmap, srcRect, dstRect, drawPaint)
            canvas.restore()
        } else {
            val fullSize = outW
            val tmp = Bitmap.createBitmap(fullSize, fullSize, Bitmap.Config.ARGB_8888)
            val tmpCanvas = Canvas(tmp)
            val oldBounds = Rect(source.bounds)
            source.setBounds(0, 0, fullSize, fullSize)
            source.draw(tmpCanvas)
            source.bounds = oldBounds

            val cropH = (fullSize * SOURCE_BOTTOM_FRACTION).roundToInt().coerceAtLeast(1)
            val srcRect = Rect(0, fullSize - cropH, fullSize, fullSize)
            val dstRect = RectF(0f, 0f, outW.toFloat(), outH.toFloat())
            canvas.save()
            canvas.scale(1f, -1f, outW * 0.5f, outH * 0.5f)
            canvas.drawBitmap(tmp, srcRect, dstRect, drawPaint)
            canvas.restore()
            tmp.recycle()
        }

        // 两趟轻量盒式模糊，营造通透玻璃台面柔焦倒影
        fastBoxBlurInPlace(strip, radius = 4)
        fastBoxBlurInPlace(strip, radius = 2)

        // 顶部柔和渐隐遮罩：贴近悬浮间隔处清晰通透，向下顺滑融入流光底盘
        maskPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            outH.toFloat(),
            intArrayOf(
                Color.argb(118, 255, 255, 255),
                Color.argb(46, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
            ),
            floatArrayOf(0f, 0.44f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), maskPaint)
        reflectionBitmap = strip
    }

    companion object {
        private const val REFLECTION_BMP_WIDTH = 144
        private const val REFLECTION_BMP_HEIGHT = 40
        private const val SOURCE_BOTTOM_FRACTION = 0.30f

        internal fun unwrapDrawable(drawable: Drawable?): Drawable? {
            var cur = drawable
            while (cur is TransitionDrawable && cur.numberOfLayers > 0) {
                cur = cur.getDrawable(cur.numberOfLayers - 1)
            }
            return cur
        }

        /** 针对极小离屏位图的零分配快速可分离盒式模糊（水平 + 垂直）。 */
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
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (dx in -r..r) {
                    val c = pixels[row + dx.coerceIn(0, w - 1)]
                    sumR += (c ushr 16) and 0xFF
                    sumG += (c ushr 8) and 0xFF
                    sumB += c and 0xFF
                }
                for (x in 0 until w) {
                    temp[row + x] = (0xFF shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val outIdx = (x - r).coerceIn(0, w - 1)
                    val inIdx = (x + r + 1).coerceIn(0, w - 1)
                    val cOut = pixels[row + outIdx]
                    val cIn = pixels[row + inIdx]
                    sumR += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    sumG += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    sumB += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }

            for (x in 0 until w) {
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (dy in -r..r) {
                    val c = temp[dy.coerceIn(0, h - 1) * w + x]
                    sumR += (c ushr 16) and 0xFF
                    sumG += (c ushr 8) and 0xFF
                    sumB += c and 0xFF
                }
                for (y in 0 until h) {
                    pixels[y * w + x] = (0xFF shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val outIdx = (y - r).coerceIn(0, h - 1)
                    val inIdx = (y + r + 1).coerceIn(0, h - 1)
                    val cOut = temp[outIdx * w + x]
                    val cIn = temp[inIdx * w + x]
                    sumR += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    sumG += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    sumB += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }

            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }
}
