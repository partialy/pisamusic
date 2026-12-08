package cn.partialy.pm.ui.player.theme.render.progress

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.roundToInt

/**
 * 冬日结冰进度条离屏预绘缓存：
 * - 在 onResize 时一次性将半透冰壳底轨、固定种子的细微冰裂纹与边缘菱形霜晶预绘到小尺寸离屏 Bitmap
 * - 每帧仅 drawBitmap，彻底避免在 60fps 进度条绘制循环中每帧重建几十条冰裂 Path
 */
class FrostTrackBitmapCache {

    data class LayerBitmaps(
        val baseTrack: Bitmap,
        val crackAndCrystalOverlay: Bitmap,
        val widthPx: Int,
        val heightPx: Int,
        val trackTopPx: Float,
        val trackHeightPx: Float,
    )

    private var cached: LayerBitmaps? = null
    private var cachedKey: String? = null

    fun getOrCreate(
        widthPx: Int,
        heightPx: Int,
        trackLeftPx: Float,
        trackRightPx: Float,
        centerYPx: Float,
        density: Float,
    ): LayerBitmaps? {
        if (widthPx <= 0 || heightPx <= 0 || trackRightPx <= trackLeftPx + 4f) return null
        val key = "${widthPx}_${heightPx}_${trackLeftPx.roundToInt()}_${trackRightPx.roundToInt()}_${centerYPx.roundToInt()}_${(density * 10f).roundToInt()}"
        val current = cached
        if (key == cachedKey &&
            current != null &&
            !current.baseTrack.isRecycled &&
            !current.crackAndCrystalOverlay.isRecycled
        ) {
            return current
        }

        release()
        val trackH = 7.4f * density
        val trackTop = centerYPx - trackH * 0.5f
        val rect = RectF(trackLeftPx, trackTop, trackRightPx, trackTop + trackH)
        val corner = trackH * 0.5f

        val baseBmp = runCatching { Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888) }.getOrNull()
            ?: return null
        val overlayBmp = runCatching { Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888) }.getOrNull()
            ?: run {
                baseBmp.recycle()
                return null
            }

        // 1. 预绘半透冰壳底层与微霜外描边
        val baseCanvas = Canvas(baseBmp)
        val baseFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                trackLeftPx,
                centerYPx - trackH,
                trackLeftPx,
                centerYPx + trackH,
                intArrayOf(
                    Color.argb(78, 224, 242, 254),
                    Color.argb(42, 147, 197, 253),
                    Color.argb(72, 186, 230, 253),
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        val baseStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = Color.argb(108, 224, 242, 254)
        }
        baseCanvas.drawRoundRect(rect, corner, corner, baseFillPaint)
        baseCanvas.drawRoundRect(rect, corner, corner, baseStrokePaint)

        // 2. 预绘轨道内细微冰裂纹理 + 轨道边缘冰晶小凸起
        val overlayCanvas = Canvas(overlayBmp)
        val clipPath = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }
        val crackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.85f * density
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(132, 255, 255, 255)
        }
        val trackW = trackRightPx - trackLeftPx
        overlayCanvas.save()
        overlayCanvas.clipPath(clipPath)
        val crackPath = Path()
        for (i in 1..11) {
            val cxCrack = trackLeftPx + (trackW * i) / 12f
            val dir = if (i % 2 == 0) 1f else -1f
            crackPath.reset()
            crackPath.moveTo(cxCrack - 4f * density, centerYPx - trackH * 0.45f)
            crackPath.lineTo(cxCrack + dir * 2.5f * density, centerYPx + 0.5f * density)
            crackPath.lineTo(cxCrack + dir * 6f * density, centerYPx + trackH * 0.45f)
            overlayCanvas.drawPath(crackPath, crackPaint)
        }
        overlayCanvas.restore()

        val crystalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(184, 240, 249, 255)
        }
        val diamond = Path()
        val margin = 18f * density
        val usable = (trackW - margin * 2f).coerceAtLeast(1f)
        for (i in 0 until 9) {
            val ix = trackLeftPx + margin + i * (usable / 8f)
            val iy = if (i % 2 == 0) centerYPx - trackH * 0.52f else centerYPx + trackH * 0.52f
            diamond.reset()
            diamond.moveTo(ix, iy - 2.3f * density)
            diamond.lineTo(ix + 1.9f * density, iy)
            diamond.lineTo(ix, iy + 2.3f * density)
            diamond.lineTo(ix - 1.9f * density, iy)
            diamond.close()
            overlayCanvas.drawPath(diamond, crystalPaint)
        }

        val built = LayerBitmaps(
            baseTrack = baseBmp,
            crackAndCrystalOverlay = overlayBmp,
            widthPx = widthPx,
            heightPx = heightPx,
            trackTopPx = trackTop,
            trackHeightPx = trackH,
        )
        cached = built
        cachedKey = key
        return built
    }

    fun release() {
        cached?.let {
            if (!it.baseTrack.isRecycled) it.baseTrack.recycle()
            if (!it.crackAndCrystalOverlay.isRecycled) it.crackAndCrystalOverlay.recycle()
        }
        cached = null
        cachedKey = null
    }
}
