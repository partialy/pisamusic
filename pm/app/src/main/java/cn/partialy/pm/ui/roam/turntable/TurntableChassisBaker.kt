package cn.partialy.pm.ui.roam.turntable

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import cn.partialy.pm.ui.roam.skin.TurntableAnchorSpec
import cn.partialy.pm.ui.roam.skin.TurntableHardwareStyle
import cn.partialy.pm.ui.roam.skin.TurntableSkinSpec
import kotlin.math.cos
import kotlin.math.sin

/**
 * L1 静态机身底盘 1:1 离屏烘焙器（不打包 WebP 贴图，零色带 Dither）：
 * 稳态播放每帧仅需 1 次 drawBitmap。
 */
internal class TurntableChassisBaker {

    private var bakedBitmap: Bitmap? = null
    private var bakedSkinId: String? = null
    private var bakedW: Int = 0
    private var bakedH: Int = 0
    private var noiseBitmap: Bitmap? = null
    private var noiseShader: BitmapShader? = null

    fun ensureBaked(width: Int, height: Int, skin: TurntableSkinSpec): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val current = bakedBitmap
        if (current != null && !current.isRecycled && bakedW == width && bakedH == height && bakedSkinId == skin.id) {
            return current
        }
        recycleBaked()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawChassis(canvas, width.toFloat(), height.toFloat(), skin)
        bakedBitmap = bitmap
        bakedW = width
        bakedH = height
        bakedSkinId = skin.id
        return bitmap
    }

    fun release() {
        recycleBaked()
        noiseShader = null
        noiseBitmap?.takeIf { !it.isRecycled }?.recycle()
        noiseBitmap = null
    }

    private fun recycleBaked() {
        bakedBitmap?.takeIf { !it.isRecycled }?.recycle()
        bakedBitmap = null
        bakedW = 0
        bakedH = 0
        bakedSkinId = null
    }

    private fun getNoiseShader(): BitmapShader {
        noiseShader?.let { return it }
        val size = 128
        val pixels = IntArray(size * size)
        var seed = 133791L
        for (i in pixels.indices) {
            seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL
            val n = ((seed ushr 24) and 0xFFL).toInt()
            val sparkle = n > 236
            val pit = n < 24
            val v = if (sparkle) 255 else if (pit) 0 else n
            val a = if (sparkle) 44 else if (pit) 36 else 16
            pixels[i] = Color.argb(a, v, v, v)
        }
        val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        noiseBitmap = bmp
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            noiseShader = it
        }
    }

    private fun drawChassis(canvas: Canvas, width: Float, height: Float, skin: TurntableSkinSpec) {
        val sx = width / TurntableAnchorSpec.LOGICAL_WIDTH
        val sy = height / TurntableAnchorSpec.LOGICAL_HEIGHT
        val unit = minOf(sx, sy)
        val save = canvas.save()
        canvas.scale(sx, sy)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        val hw = skin.hardwareStyle
        val plinthRect = RectF(16f, 14f, 328f, 270f)
        val plinthR = 24f

        // 1. 双层外投影（留白在画布内）
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            color = if (skin.id == "clear_acrylic") Color.argb(90, 8, 12, 22) else Color.parseColor("#090B10")
            setShadowLayer(20f, 0f, 10f, Color.argb(190, 0, 0, 0))
        }
        canvas.drawRoundRect(
            plinthRect.left + 2f, plinthRect.top + 3f,
            plinthRect.right - 2f, plinthRect.bottom - 1f,
            plinthR, plinthR, shadowPaint,
        )

        // 2. 机身材质层
        val clipPath = Path().apply { addRoundRect(plinthRect, plinthR, plinthR, Path.Direction.CW) }
        val matSave = canvas.save()
        canvas.clipPath(clipPath)
        drawSkinSurface(canvas, plinthRect, plinthR, skin, paint)
        canvas.restoreToCount(matSave)

        // 3. CNC 倒角描边
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f
        paint.shader = LinearGradient(
            plinthRect.left, plinthRect.top, plinthRect.left, plinthRect.bottom,
            intArrayOf(skin.rimTopColor, skin.rimMidColor, skin.rimBottomColor),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(
            plinthRect.left + 0.5f, plinthRect.top + 0.5f,
            plinthRect.right - 0.5f, plinthRect.bottom - 0.5f,
            plinthR, plinthR, paint,
        )
        paint.shader = null
        paint.style = Paint.Style.FILL

        // 4. 四角微型螺丝
        if (skin.showScrews) {
            drawCornerScrew(canvas, 29f, 27f, hw, paint)
            drawCornerScrew(canvas, 315f, 27f, hw, paint)
            drawCornerScrew(canvas, 29f, 257f, hw, paint)
            drawCornerScrew(canvas, 315f, 257f, hw, paint)
        }

        // 5. 下沉盘井阴影 + 金属口沿
        val cx = 146f
        val cy = 142f
        val wellR = 116f
        paint.shader = RadialGradient(
            cx, cy, wellR,
            intArrayOf(
                Color.argb(224, 0, 0, 0),
                Color.argb(174, 0, 0, 0),
                Color.argb(240, 0, 0, 0),
            ),
            floatArrayOf(0f, 0.82f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, wellR, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = if (hw == TurntableHardwareStyle.BRASS) Color.argb(92, 245, 200, 128) else Color.argb(46, 255, 255, 255)
        canvas.drawCircle(cx, cy, wellR + 0.8f, paint)
        paint.style = Paint.Style.FILL

        // 6. 唱臂固定云台底座 + 阶梯环
        val px = 286f
        val py = 66f
        val baseR = 23f
        val gimbalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = if (hw == TurntableHardwareStyle.BRASS) {
                RadialGradient(px - 6f, py - 6f, baseR, intArrayOf(Color.parseColor("#F3D8A3"), Color.parseColor("#9D7640"), Color.parseColor("#33230F")), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            } else {
                RadialGradient(px - 6f, py - 6f, baseR, intArrayOf(Color.parseColor("#CFD8E6"), Color.parseColor("#4B5568"), Color.parseColor("#181C26")), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            }
            setShadowLayer(9f, 0f, 3.5f, Color.argb(175, 0, 0, 0))
        }
        canvas.drawCircle(px, py, baseR, gimbalPaint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = Color.argb(72, 255, 255, 255)
        canvas.drawCircle(px, py, baseR - 4.5f, paint)
        paint.strokeWidth = 1.2f
        paint.color = Color.argb(132, 0, 0, 0)
        canvas.drawCircle(px, py, baseR - 7.5f, paint)
        paint.style = Paint.Style.FILL

        // 8. 24 齿滚花防滑旋钮 Anti-Skate
        drawAntiSkateDial(canvas, hw, if (hw == TurntableHardwareStyle.BRASS) Color.parseColor("#FBBF24") else Color.parseColor("#38BDF8"), paint)

        // 9. 唱臂停靠卡扣
        paint.color = if (hw == TurntableHardwareStyle.BRASS) Color.parseColor("#9E7743") else Color.parseColor("#586274")
        canvas.drawRoundRect(290f, 152f, 302f, 158f, 3f, 3f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.7f
        paint.color = Color.argb(62, 255, 255, 255)
        canvas.drawRoundRect(290f, 152f, 302f, 158f, 3f, 3f, paint)
        paint.style = Paint.Style.FILL

        // 10. 音调推子滑槽、刻度与金属推钮
        val fx = 289f
        val ft = 180f
        val fh = 56f
        paint.color = Color.argb(158, 0, 0, 0)
        canvas.drawRoundRect(fx - 2.5f, ft, fx + 2.5f, ft + fh, 2.5f, 2.5f, paint)
        for (t in 0..8) {
            val ty = ft + 4f + (t / 8f) * (fh - 8f)
            val mid = t == 4
            paint.color = if (mid) Color.argb(140, 255, 255, 255) else Color.argb(56, 255, 255, 255)
            paint.strokeWidth = if (mid) 1.1f else 0.75f
            canvas.drawLine(fx - 9.5f, ty, fx - 5f, ty, paint)
            canvas.drawLine(fx + 5f, ty, fx + 9.5f, ty, paint)
        }
        paint.shader = LinearGradient(
            fx - 8f, 203f, fx + 8f, 213f,
            intArrayOf(
                if (hw == TurntableHardwareStyle.BRASS) Color.parseColor("#F5DCA8") else Color.parseColor("#CBD5E1"),
                if (hw == TurntableHardwareStyle.BRASS) Color.parseColor("#9D7640") else Color.parseColor("#475569"),
                Color.parseColor("#1E2430"),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(fx - 8f, 203f, fx + 8f, 213f, 2.5f, 2.5f, paint)
        paint.shader = null
        paint.color = Color.argb(115, 255, 255, 255)
        paint.strokeWidth = 0.9f
        canvas.drawLine(fx - 6f, 208f, fx + 6f, 208f, paint)

        // 11. 机身微刻字
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (hw == TurntableHardwareStyle.BRASS) Color.argb(122, 245, 210, 155) else Color.argb(92, 255, 255, 255)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 7.6f
        }
        canvas.drawText("33⅓ RPM", plinthRect.left + 56f, plinthRect.bottom - 12f, textPaint)
        canvas.drawText("PM HI-FI", plinthRect.left + 26f, plinthRect.top + 21f, textPaint)

        // 防止未使用的 unit 告警
        if (unit > 0f) {
            canvas.restoreToCount(save)
        } else {
            canvas.restoreToCount(save)
        }
    }

    private fun drawSkinSurface(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        skin: TurntableSkinSpec,
        paint: Paint,
    ) {
        val noisePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = getNoiseShader()
        }
        when (skin.id) {
            "walnut_hifi" -> {
                paint.shader = LinearGradient(
                    rect.left, rect.top, rect.left, rect.bottom,
                    intArrayOf(Color.parseColor("#5E3922"), Color.parseColor("#3E2313"), Color.parseColor("#241308")),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(rect, paint)
                paint.shader = null
                paint.style = Paint.Style.STROKE
                val grainPath = Path()
                for (i in 0 until 64) {
                    val y0 = rect.top + (i / 64f) * rect.height()
                    paint.color = if (i % 3 == 0) Color.argb(18, 255, 200, 145) else Color.argb(62, 18, 7, 2)
                    paint.strokeWidth = if (i % 4 == 0) 2.2f else 1.0f
                    grainPath.rewind()
                    grainPath.moveTo(rect.left, y0)
                    var px = rect.left
                    while (px <= rect.right) {
                        val wave = sin(px * 0.018f + i * 0.45f) * 2.8f + cos(px * 0.045f - i) * 1.1f
                        grainPath.lineTo(px, y0 + wave)
                        px += 18f
                    }
                    canvas.drawPath(grainPath, paint)
                }
                noisePaint.alpha = 92
                canvas.drawRect(rect, noisePaint)
                paint.color = Color.argb(78, 245, 196, 114)
                paint.strokeWidth = 1.0f
                canvas.drawRoundRect(rect.left + 6f, rect.top + 6f, rect.right - 6f, rect.bottom - 6f, radius - 5f, radius - 5f, paint)
                paint.style = Paint.Style.FILL
            }
            "clear_acrylic" -> {
                // 低 Alpha 透底表层，配合 L0 TurntableAcrylicBackdropView 呈现厚亚克力折射
                paint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(Color.argb(56, 255, 255, 255), Color.argb(24, 215, 232, 255), Color.argb(38, 120, 150, 210)),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(rect, paint)
                paint.shader = LinearGradient(
                    rect.left, rect.top, rect.left + 210f, rect.top + 230f,
                    intArrayOf(Color.argb(62, 255, 255, 255), Color.argb(8, 255, 255, 255), Color.argb(22, 165, 218, 255), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.42f, 0.75f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(rect, paint)
                paint.shader = null
                noisePaint.alpha = 98
                canvas.drawRect(rect, noisePaint)
                paint.style = Paint.Style.STROKE
                paint.color = Color.argb(58, 255, 255, 255)
                paint.strokeWidth = 1.25f
                canvas.drawRoundRect(rect.left + 5f, rect.top + 5f, rect.right - 5f, rect.bottom - 5f, radius - 4f, radius - 4f, paint)
                paint.style = Paint.Style.FILL
            }
            "midnight_neon" -> {
                paint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(Color.parseColor("#171B32"), Color.parseColor("#0C0F1E"), Color.parseColor("#070812")),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(rect, paint)
                paint.shader = null
                noisePaint.alpha = 185
                canvas.drawRect(rect, noisePaint)
            }
            else -> {
                // obsidian 默认阳极氧化拉丝 + 喷砂微噪点
                paint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(Color.parseColor("#2D3340"), Color.parseColor("#1A1F29"), Color.parseColor("#0F1219")),
                    floatArrayOf(0f, 0.42f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(rect, paint)
                paint.shader = null
                paint.color = Color.argb(7, 255, 255, 255)
                paint.strokeWidth = 0.9f
                var py = rect.top
                while (py < rect.bottom) {
                    canvas.drawLine(rect.left, py, rect.right, py, paint)
                    py += 2.2f
                }
                noisePaint.alpha = 216
                canvas.drawRect(rect, noisePaint)
            }
        }
    }

    private fun drawCornerScrew(canvas: Canvas, x: Float, y: Float, hw: TurntableHardwareStyle, paint: Paint) {
        paint.color = Color.argb(122, 0, 0, 0)
        canvas.drawCircle(x, y, 4.2f, paint)
        paint.shader = RadialGradient(
            x - 1f, y - 1f, 3.2f,
            if (hw == TurntableHardwareStyle.BRASS) {
                intArrayOf(Color.parseColor("#F3D499"), Color.parseColor("#8C6632"), Color.parseColor("#36230D"))
            } else {
                intArrayOf(Color.parseColor("#CBD5E1"), Color.parseColor("#475569"), Color.parseColor("#151922"))
            },
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, 3.1f, paint)
        paint.shader = null
        paint.color = Color.argb(148, 0, 0, 0)
        paint.strokeWidth = 0.9f
        canvas.drawLine(x - 1.5f, y - 0.8f, x + 1.5f, y + 0.8f, paint)
    }

    private fun drawAntiSkateDial(canvas: Canvas, hw: TurntableHardwareStyle, accentColor: Int, paint: Paint) {
        val x = 306f
        val y = 97f
        val r = 10.5f
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0C0F16")
            setShadowLayer(6f, 0f, 2f, Color.argb(165, 0, 0, 0))
        }
        canvas.drawCircle(x, y, r + 1.4f, shadow)
        for (i in 0 until 24) {
            val a = (i / 24f) * Math.PI * 2.0
            paint.color = if (i % 2 == 0) {
                if (hw == TurntableHardwareStyle.BRASS) Color.argb(188, 245, 212, 152) else Color.argb(174, 226, 232, 240)
            } else {
                Color.argb(216, 10, 13, 20)
            }
            paint.strokeWidth = 1.25f
            canvas.drawLine(
                x + (cos(a) * (r - 1.5f)).toFloat(),
                y + (sin(a) * (r - 1.5f)).toFloat(),
                x + (cos(a) * (r + 1.2f)).toFloat(),
                y + (sin(a) * (r + 1.2f)).toFloat(),
                paint,
            )
        }
        paint.shader = RadialGradient(
            x - 3f, y - 3f, r,
            if (hw == TurntableHardwareStyle.BRASS) {
                intArrayOf(Color.parseColor("#F3D8A3"), Color.parseColor("#8A6430"), Color.parseColor("#2F1F0C"))
            } else {
                intArrayOf(Color.parseColor("#DBE4F0"), Color.parseColor("#475569"), Color.parseColor("#161B24"))
            },
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, r, paint)
        paint.shader = null
        paint.color = Color.parseColor("#121620")
        canvas.drawCircle(x, y, r - 2.6f, paint)
        for (t in 0..6) {
            val a = Math.toRadians((-140 + t * 44).toDouble())
            val major = t % 2 == 0
            paint.color = if (major) Color.argb(184, 255, 255, 255) else Color.argb(72, 255, 255, 255)
            paint.strokeWidth = if (major) 1.0f else 0.7f
            canvas.drawLine(
                x + (cos(a) * (r - 5.2f)).toFloat(),
                y + (sin(a) * (r - 5.2f)).toFloat(),
                x + (cos(a) * (r - 2.9f)).toFloat(),
                y + (sin(a) * (r - 2.9f)).toFloat(),
                paint,
            )
        }
        val pa = Math.toRadians(-52.0)
        paint.color = accentColor
        paint.strokeWidth = 1.6f
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(x, y, x + (cos(pa) * (r - 3f)).toFloat(), y + (sin(pa) * (r - 3f)).toFloat(), paint)
        paint.color = Color.parseColor("#E2E8F0")
        canvas.drawCircle(x, y, 1.5f, paint)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (hw == TurntableHardwareStyle.BRASS) Color.argb(132, 245, 212, 152) else Color.argb(96, 255, 255, 255)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 5.8f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("ANTI-SKATE", x, y + r + 8.5f, labelPaint)
    }
}
