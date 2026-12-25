package cn.partialy.pm.ui.home.fm.radio

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

/**
 * 左侧大尺寸圆封 + CD 光盘金属托盘外圈 + 最外圈真实歌曲进度环（对齐 `MiniPlayerProgressRingView` 的 195° 单色彗星流光）。
 */
internal class FmRadioCdProgressRenderer {
    private val ringBounds = RectF()
    private val matrix = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var cachedSourceKey: Int = 0
    private var ringShader: SweepGradient? = null
    private var shimmerShader: SweepGradient? = null
    private var cdShader: SweepGradient? = null
    private var cachedCover: Bitmap? = null
    private var coverShader: BitmapShader? = null

    fun updateCover(bitmap: Bitmap?) {
        if (cachedCover === bitmap) return
        cachedCover = bitmap
        coverShader = bitmap?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    }

    fun draw(
        canvas: Canvas,
        pal: FmRadioPalette,
        sourceKey: Int,
        cx: Float,
        cy: Float,
        fraction: Float,
        buffering: Boolean,
        shimmerAlpha: Float,
        shimmerHeadDeg: Float,
        discAngleDeg: Float,
    ) {
        ensureShaders(pal, sourceKey, cx, cy)
        val clamped = fraction.coerceIn(0f, 1f)
        ringBounds.set(cx - RING_R, cy - RING_R, cx + RING_R, cy + RING_R)

        // 1. 进度环底轨
        paint.shader = null
        paint.clearShadowLayer()
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 3.2f
        paint.color = pal.ringTrack
        canvas.drawCircle(cx, cy, RING_R, paint)

        // 2. 纯净单色真实进度弧（缓冲时退至 42% 透明度）
        if (clamped > 0.004f) {
            matrix.setRotate(-90f, cx, cy)
            ringShader?.setLocalMatrix(matrix)
            paint.shader = ringShader
            paint.strokeWidth = 3.4f
            val alphaMul = if (buffering) (1f - 0.58f * shimmerAlpha.coerceIn(0f, 1f)) else 1f
            paint.alpha = (alphaMul * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawArc(ringBounds, -90f, 360f * clamped, false, paint)
            paint.alpha = 255
            paint.shader = null

            if (!buffering) {
                val endRad = Math.toRadians((-90f + 360f * clamped).toDouble())
                val hx = cx + (cos(endRad) * RING_R).toFloat()
                val hy = cy + (sin(endRad) * RING_R).toFloat()
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                paint.setShadowLayer(4f, 0f, 0f, Color.WHITE)
                canvas.drawCircle(hx, hy, 2.2f, paint)
                paint.clearShadowLayer()
            }
        }

        // 3. 195° 单色彗星缓冲流光
        if (shimmerAlpha > 0.005f) {
            matrix.setRotate(shimmerHeadDeg - SHIMMER_ARC_DEG, cx, cy)
            shimmerShader?.setLocalMatrix(matrix)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3.8f
            paint.strokeCap = Paint.Cap.ROUND
            paint.shader = shimmerShader
            paint.alpha = (shimmerAlpha.coerceIn(0f, 1f) * 255f).roundToInt()
            canvas.drawArc(ringBounds, shimmerHeadDeg - SHIMMER_ARC_DEG, SHIMMER_ARC_DEG, false, paint)
            paint.alpha = 255
            paint.shader = null
        }

        // 4. CD 光盘金属托盘外圈
        paint.style = Paint.Style.FILL
        paint.shader = cdShader
        paint.setShadowLayer(8f, 0f, 3f, if (pal.isDark) Color.argb(158, 0, 0, 0) else Color.argb(38, 15, 23, 42))
        canvas.drawCircle(cx, cy, OUTER_R, paint)
        paint.clearShadowLayer()
        paint.shader = null

        // 7 道同心微沟槽
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.65f
        for (i in 0 until 7) {
            val gr = COVER_R + 2.2f + i * 1.45f
            paint.color = if (i % 2 == 0) {
                if (pal.isDark) Color.argb(36, 255, 255, 255) else Color.argb(148, 255, 255, 255)
            } else {
                Color.argb(20, 15, 23, 42)
            }
            canvas.drawCircle(cx, cy, gr, paint)
        }
        paint.strokeWidth = 1.1f
        paint.color = if (pal.isDark) Color.argb(56, 255, 255, 255) else Color.argb(224, 255, 255, 255)
        canvas.drawCircle(cx, cy, OUTER_R - 0.5f, paint)

        // 5. 居中圆形歌曲封面（随播放慢速旋转）
        val bmp = cachedCover
        val shader = coverShader
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(discAngleDeg)
        if (bmp != null && shader != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            val scale = (COVER_R * 2f) / minOf(bmp.width, bmp.height).toFloat()
            matrix.setTranslate(-bmp.width * 0.5f, -bmp.height * 0.5f)
            matrix.postScale(scale, scale)
            shader.setLocalMatrix(matrix)
            coverPaint.shader = shader
            canvas.drawCircle(0f, 0f, COVER_R, coverPaint)
            coverPaint.shader = null
        } else {
            paint.style = Paint.Style.FILL
            paint.color = pal.cdTintA
            canvas.drawCircle(0f, 0f, COVER_R, paint)
        }
        canvas.restore()

        // 封面亮边 + 中心透明微孔环
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = Color.argb(184, 255, 255, 255)
        canvas.drawCircle(cx, cy, COVER_R, paint)

        paint.style = Paint.Style.FILL
        paint.color = Color.argb(92, 0, 0, 0)
        canvas.drawCircle(cx, cy, 8.2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        paint.color = Color.argb(115, 255, 255, 255)
        canvas.drawCircle(cx, cy, 8.2f, paint)
        paint.style = Paint.Style.FILL
        paint.color = pal.holeColor
        canvas.drawCircle(cx, cy, 3.5f, paint)
    }

    private fun ensureShaders(pal: FmRadioPalette, sourceKey: Int, cx: Float, cy: Float) {
        if (cachedSourceKey == sourceKey && ringShader != null && shimmerShader != null && cdShader != null) {
            return
        }
        cachedSourceKey = sourceKey
        ringShader = SweepGradient(
            cx,
            cy,
            intArrayOf(pal.ringStart, pal.accentLight, pal.accent),
            floatArrayOf(0f, 0.45f, 1f),
        )
        val arcSpan = SHIMMER_ARC_DEG / 360f
        shimmerShader = SweepGradient(
            cx,
            cy,
            intArrayOf(
                Color.TRANSPARENT,
                pal.shimmerMid,
                pal.shimmerBright,
                Color.WHITE,
                ColorUtils.setAlphaComponent(Color.WHITE, 0),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, arcSpan * 0.42f, arcSpan * 0.78f, arcSpan * 0.92f, arcSpan, 1f),
        )
        cdShader = SweepGradient(
            cx,
            cy,
            intArrayOf(pal.cdTintA, pal.cdTintB, pal.cdTintC, pal.cdTintA, pal.cdTintB, pal.cdTintC, pal.cdTintA),
            floatArrayOf(0f, 0.18f, 0.36f, 0.54f, 0.72f, 0.88f, 1f),
        )
    }

    companion object {
        const val OUTER_R = 45f
        const val COVER_R = 33.5f
        const val RING_R = 50.2f
        const val SHIMMER_ARC_DEG = 195f
    }
}
