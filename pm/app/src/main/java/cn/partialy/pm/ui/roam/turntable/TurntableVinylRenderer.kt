package cn.partialy.pm.ui.roam.turntable

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.ui.player.CompactDiscRenderer
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * L2 旋转 3 排频闪点阵 + L3 空转盘止滑垫/高质感黑胶（API 33+ AGSL 多瓣丝缎高光 / 低版本 SweepGradient 降级）+ 中心圆封。
 */
internal class TurntableVinylRenderer {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val strobeDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val alignRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val sheenMatrix = Matrix()
    private val labelMatrix = Matrix()

    private var artworkBitmap: Bitmap? = null
    private var artworkShader: BitmapShader? = null
    private var surfaceTint: Int = Color.parseColor("#38BDF8")
    private var fallbackSurfaceShader: SweepGradient? = null
    private var fallbackSurfaceRadius = 0f
    private var fallbackSurfaceTint = 0
    private var fallbackEdgeShader: RadialGradient? = null
    private var fallbackEdgeRadius = 0f

    private var agslShader: RuntimeShader? = null
    private var agslAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var translucentAgslShader: RuntimeShader? = null
    private var translucentAgslAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private val strobeRowCounts = intArrayOf(60, 44, 60)

    fun snapshotArtwork(): Pair<Bitmap?, Int> = artworkBitmap to surfaceTint

    fun setArtwork(bitmap: Bitmap?, tint: Int? = null) {
        if (tint != null) {
            surfaceTint = tint
        }
        if (artworkBitmap === bitmap) return
        artworkBitmap = bitmap
        artworkShader = if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        } else {
            null
        }
    }

    fun release() {
        artworkBitmap = null
        artworkShader = null
        fallbackSurfaceShader = null
        fallbackSurfaceRadius = 0f
        fallbackEdgeShader = null
        fallbackEdgeRadius = 0f
        agslShader = null
        translucentAgslShader = null
    }

    fun draw(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        vinylR: Float,
        strobeOuterR: Float,
        angleDeg: Float,
        lightDirX: Float,
        lightDirY: Float,
        sheenTint: Int,
        coverAccent: Int,
        strobeColor: Int,
        strobePower: Float,
        hasRecord: Boolean,
        ambientLightEnabled: Boolean = false,
        vinylTranslucentEnabled: Boolean = true,
        recordScale: Float,
        recordOffsetX: Float,
        recordOffsetY: Float,
        recordAlpha: Float,
        dragAnticipation: Float,
    ) {
        if (vinylR <= 4f) return

        if (ambientLightEnabled) {
            val palette = TurntableAmbientColorSpec.resolve(coverAccent, hasRecord)
            if (!hasRecord) {
                drawAmbientEmptyPlatter(canvas, cx, cy, vinylR, palette)
            } else {
                val playingBoost = 0.78f + 0.22f * strobePower.coerceIn(0f, 1f)
                drawAmbientElevatedRim(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    vinylR = vinylR,
                    strobeOuterR = strobeOuterR,
                    palette = palette,
                    playingBoost = playingBoost,
                    dimForTranslucent = vinylTranslucentEnabled,
                )
                if (recordAlpha > 0.01f) {
                    val save = canvas.save()
                    canvas.translate(cx + recordOffsetX, cy + recordOffsetY)
                    canvas.scale(recordScale, recordScale)

                    val alphaInt = (recordAlpha * 255f).toInt().coerceIn(0, 255)
                    val useLayer = alphaInt < 255
                    val layerSave = if (useLayer) {
                        canvas.saveLayerAlpha(-vinylR - 4f, -vinylR - 4f, vinylR + 4f, vinylR + 4f, alphaInt)
                    } else -1

                    if (vinylTranslucentEnabled) {
                        drawTranslucentVinylSurface(
                            canvas = canvas,
                            vinylR = vinylR,
                            angleDeg = angleDeg,
                            lightDirX = lightDirX,
                            lightDirY = lightDirY,
                            palette = palette,
                            playingBoost = playingBoost,
                        )
                    } else {
                        // 黑胶与发光白环之间极细贴合阴影，凸显立体抬高层次
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = maxOf(1.6f, vinylR * 0.020f)
                        paint.color = Color.argb(120, 0, 0, 0)
                        canvas.drawCircle(0f, 0f, vinylR + paint.strokeWidth * 0.22f, paint)
                        paint.style = Paint.Style.FILL

                        drawVinylSurface(canvas, vinylR, angleDeg, lightDirX, lightDirY, sheenTint, coverAccent)

                        // 黑胶最外沿淡淡白彩反光边，自然衔接下方发光环
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = maxOf(0.9f, vinylR * 0.009f)
                        paint.color = TurntableAmbientColorSpec.withAlpha(palette.rimCoreColor, 58)
                        canvas.drawCircle(0f, 0f, vinylR - paint.strokeWidth * 0.5f, paint)
                        paint.style = Paint.Style.FILL
                    }
                    drawCenterLabel(canvas, vinylR, angleDeg, coverAccent)

                    if (layerSave != -1) canvas.restoreToCount(layerSave)
                    canvas.restoreToCount(save)
                }
            }
        } else {
            // L2：拉丝铝制斜边 + 3 排错位频闪点阵（60 / 44 / 60）
            drawStrobeRim(canvas, cx, cy, vinylR, strobeOuterR, angleDeg, strobeColor, strobePower)

            // 空转盘橡胶止滑垫 + 裸露不锈钢中心轴
            if (!hasRecord) {
                drawEmptyPlatterMat(canvas, cx, cy, vinylR)
            } else if (recordAlpha > 0.01f) {
                // L3：黑胶唱片主体（支持落轴弹性回弹）
                val save = canvas.save()
                canvas.translate(cx + recordOffsetX, cy + recordOffsetY)
                canvas.scale(recordScale, recordScale)

                val alphaInt = (recordAlpha * 255f).toInt().coerceIn(0, 255)
                val useLayer = alphaInt < 255
                val layerSave = if (useLayer) {
                    canvas.saveLayerAlpha(-vinylR - 4f, -vinylR - 4f, vinylR + 4f, vinylR + 4f, alphaInt)
                } else -1

                drawVinylSurface(canvas, vinylR, angleDeg, lightDirX, lightDirY, sheenTint, coverAccent)
                drawCenterLabel(canvas, vinylR, angleDeg, coverAccent)

                if (layerSave != -1) canvas.restoreToCount(layerSave)
                canvas.restoreToCount(save)
            }
        }

        // 迎碟中心轴对准虚线环
        if (dragAnticipation > 0.35f) {
            val p = ((dragAnticipation - 0.35f) / 0.65f).coerceIn(0f, 1f)
            alignRingPaint.color = Color.argb((p * 195).toInt(), 56, 189, 248)
            alignRingPaint.strokeWidth = maxOf(1.6f, vinylR * 0.018f)
            canvas.drawCircle(cx, cy, vinylR * (0.94f - 0.03f * p), alignRingPaint)
        }
    }

    private fun drawEmptyPlatterMat(canvas: Canvas, cx: Float, cy: Float, vinylR: Float) {
        val save = canvas.save()
        canvas.translate(cx, cy)

        // 深哑光炭灰橡胶止滑垫
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            0f, 0f, vinylR,
            intArrayOf(
                Color.parseColor("#171A22"),
                Color.parseColor("#13161D"),
                Color.parseColor("#101218"),
            ),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, vinylR, paint)
        paint.shader = null

        // 细腻同心橡胶垫纹理圈
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.8f, vinylR * 0.008f)
        for (i in 0..9) {
            val r = vinylR * (0.42f + i * 0.056f)
            paint.color = if (i % 2 == 0) Color.argb(14, 255, 255, 255) else Color.argb(46, 0, 0, 0)
            canvas.drawCircle(0f, 0f, r, paint)
        }

        // 内圈 45RPM 凹槽环
        val adapterR = vinylR * 0.34f
        paint.strokeWidth = maxOf(1.2f, vinylR * 0.012f)
        paint.color = Color.argb(95, 0, 0, 0)
        canvas.drawCircle(0f, 0f, adapterR, paint)
        paint.strokeWidth = maxOf(0.7f, vinylR * 0.006f)
        paint.color = Color.argb(26, 255, 255, 255)
        canvas.drawCircle(0f, 0f, adapterR + 1.2f, paint)

        // 外圈微暗内沿阴影
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            0f, 0f, vinylR,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(105, 0, 0, 0)),
            floatArrayOf(0f, 0.90f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, vinylR, paint)
        paint.shader = null

        // 中心凸起拉丝不锈钢主轴及柔投影
        val spindleR = vinylR * 0.064f
        paint.color = Color.argb(120, 0, 0, 0)
        canvas.drawCircle(spindleR * 0.25f, spindleR * 0.35f, spindleR * 1.18f, paint)
        paint.shader = RadialGradient(
            -spindleR * 0.3f, -spindleR * 0.3f, spindleR,
            intArrayOf(Color.WHITE, Color.parseColor("#B0BAC9"), Color.parseColor("#334155"), Color.parseColor("#0F172A")),
            floatArrayOf(0f, 0.45f, 0.85f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, spindleR, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.8f, vinylR * 0.008f)
        paint.color = Color.argb(38, 255, 255, 255)
        canvas.drawCircle(0f, 0f, vinylR - 0.5f, paint)
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(save)
    }

    /** 图 3 空盘：居中较小哑光黑圆盘 + 盘缘密集发光 LED 白核灯珠环 + 外溢柔和马卡龙光晕 + 中心金属顶针。 */
    private fun drawAmbientEmptyPlatter(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        vinylR: Float,
        palette: TurntableAmbientPalette,
    ) {
        val subR = vinylR * 0.56f
        val haloOuterR = vinylR * 1.10f

        // 外溢柔和霓虹光晕（白光夹杂极淡暖粉马卡龙色）
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, haloOuterR,
            intArrayOf(
                Color.TRANSPARENT,
                TurntableAmbientColorSpec.withAlpha(palette.rimCoreColor, 180),
                TurntableAmbientColorSpec.withAlpha(palette.haloSpillColor, 118),
                TurntableAmbientColorSpec.withAlpha(palette.haloSpillColor, 34),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0.38f, 0.50f, 0.59f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, haloOuterR, paint)
        paint.shader = null

        // 乳白发亮环形灯带
        val ringR = subR * 0.99f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(4.2f, vinylR * 0.052f)
        paint.color = palette.rimCoreColor
        canvas.drawCircle(cx, cy, ringR, paint)

        // 沿灯环排布 48 颗高亮点状 LED 白核灯珠
        paint.style = Paint.Style.FILL
        val ledCount = 48
        val ledR = maxOf(1.1f, vinylR * 0.014f)
        paint.color = Color.WHITE
        for (i in 0 until ledCount) {
            val a = (i.toDouble() / ledCount) * Math.PI * 2.0
            val lx = cx + (cos(a) * ringR).toFloat()
            val ly = cy + (sin(a) * ringR).toFloat()
            canvas.drawCircle(lx, ly, ledR, paint)
        }

        // 居中较小哑光黑副转盘
        val discR = subR * 0.92f
        paint.shader = RadialGradient(
            cx - discR * 0.18f, cy - discR * 0.22f, discR,
            intArrayOf(Color.parseColor("#1D2028"), Color.parseColor("#101217"), Color.parseColor("#08090D")),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, discR, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.8f, vinylR * 0.008f)
        paint.color = Color.argb(62, 255, 255, 255)
        canvas.drawCircle(cx, cy, discR - 0.5f, paint)
        paint.style = Paint.Style.FILL

        // 中心金属法兰基座 + 拉丝不锈钢顶针（带立体微阴影）
        val flangeR = vinylR * 0.105f
        paint.color = Color.argb(145, 0, 0, 0)
        canvas.drawCircle(cx + 1.4f, cy + 2.0f, flangeR * 1.12f, paint)
        paint.shader = RadialGradient(
            cx - flangeR * 0.28f, cy - flangeR * 0.28f, flangeR,
            intArrayOf(Color.parseColor("#E2E8F0"), Color.parseColor("#64748B"), Color.parseColor("#1E293B")),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, flangeR, paint)
        paint.shader = null

        val pinR = vinylR * 0.056f
        paint.color = Color.argb(110, 0, 0, 0)
        canvas.drawCircle(cx + 0.9f, cy + 1.4f, pinR * 1.15f, paint)
        paint.shader = RadialGradient(
            cx - pinR * 0.3f, cy - pinR * 0.32f, pinR,
            intArrayOf(Color.WHITE, Color.parseColor("#CBD5E1"), Color.parseColor("#475569"), Color.parseColor("#0F172A")),
            floatArrayOf(0f, 0.42f, 0.80f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, pinR, paint)
        paint.shader = null
    }

    /** 图 1 / 图 2 有盘外围：抬高乳白微彩发光亚克力厚环 + 机身外溢马卡龙柔光晕。 */
    private fun drawAmbientElevatedRim(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        vinylR: Float,
        strobeOuterR: Float,
        palette: TurntableAmbientPalette,
        playingBoost: Float,
        dimForTranslucent: Boolean,
    ) {
        val outerRimR = strobeOuterR + vinylR * 0.028f
        val haloOuterR = strobeOuterR + vinylR * 0.145f

        // 1. 抬高阴影（轻微向下偏移，呈现悬浮厚环质感）
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy + vinylR * 0.022f, outerRimR + vinylR * 0.055f,
            intArrayOf(Color.argb(160, 0, 0, 0), Color.argb(95, 0, 0, 0), Color.TRANSPARENT),
            floatArrayOf(0.84f, 0.93f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy + vinylR * 0.022f, outerRimR + vinylR * 0.055f, paint)
        paint.shader = null

        // 2. 机身外溢马卡龙霓虹柔光晕（透光模式柔和收敛，不抢封面视觉）
        val baseHaloAlpha = if (dimForTranslucent) 92f else 142f
        val haloAlpha = (baseHaloAlpha * playingBoost).toInt().coerceIn(56, 175)
        paint.shader = RadialGradient(
            cx, cy, haloOuterR,
            intArrayOf(
                Color.TRANSPARENT,
                TurntableAmbientColorSpec.withAlpha(palette.haloSpillColor, haloAlpha),
                TurntableAmbientColorSpec.withAlpha(palette.haloSpillColor, (haloAlpha * 0.40f).toInt()),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0.76f, 0.86f, 0.94f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, haloOuterR, paint)
        paint.shader = null

        // 3. 饱满通透的乳白微彩发光亚克力厚环
        val rimTint = TurntableAmbientColorSpec.blendArgb(palette.rimCoreColor, palette.haloSpillColor, 0.22f)
        val rimPeak = if (dimForTranslucent) palette.rimCoreColor else Color.WHITE
        paint.shader = RadialGradient(
            cx, cy, outerRimR,
            intArrayOf(
                rimTint,
                palette.rimCoreColor,
                rimPeak,
                palette.rimCoreColor,
                TurntableAmbientColorSpec.withAlpha(palette.haloSpillColor, if (dimForTranslucent) 186 else 228),
            ),
            floatArrayOf(0.80f, 0.90f, 0.955f, 0.985f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, outerRimR, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.9f, vinylR * 0.009f)
        paint.color = Color.argb(if (dimForTranslucent) 115 else 185, 255, 255, 255)
        canvas.drawCircle(cx, cy, outerRimR - 0.4f, paint)
        paint.style = Paint.Style.FILL
    }

    /** 图 2 / 首张参考图：半透马卡龙背光胶片（内环 LED 强透白彩光 + 外圈清新马卡龙 + 旋转磨砂流光 + 清晰沟槽）。 */
    private fun drawTranslucentVinylSurface(
        canvas: Canvas,
        vinylR: Float,
        angleDeg: Float,
        lightDirX: Float,
        lightDirY: Float,
        palette: TurntableAmbientPalette,
        playingBoost: Float,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && translucentAgslAvailable) {
            val shader = translucentAgslShader ?: try {
                RuntimeShader(TRANSLUCENT_VINYL_AGSL_SOURCE).also { translucentAgslShader = it }
            } catch (_: Throwable) {
                translucentAgslAvailable = false
                null
            }
            if (shader != null) {
                val len = sqrt(lightDirX * lightDirX + lightDirY * lightDirY)
                val lx = if (len > 1e-4f) lightDirX / len else 0.866f
                val ly = if (len > 1e-4f) lightDirY / len else 0.5f
                shader.setFloatUniform("radius", vinylR)
                shader.setFloatUniform("spinRad", Math.toRadians(angleDeg.toDouble()).toFloat())
                shader.setFloatUniform("lightDir", lx, ly)
                shader.setFloatUniform("glowBoost", playingBoost)
                shader.setColorUniform("innerGlow", palette.vinylInnerGlowColor)
                shader.setColorUniform("outerMacaron", palette.vinylOuterMacaronColor)
                shader.setColorUniform("analogousTint", palette.vinylAnalogousTintColor)
                paint.style = Paint.Style.FILL
                paint.shader = shader
                canvas.drawCircle(0f, 0f, vinylR, paint)
                paint.shader = null
                return
            }
        }

        // API ≤ 32 平滑降级：柔和收敛背光亮度 + 旋转磨砂扇区流光 + 24 条半透同心沟槽
        val softInner = TurntableAmbientColorSpec.blendArgb(palette.vinylInnerGlowColor, palette.vinylOuterMacaronColor, 0.25f)
        val midMacaron = TurntableAmbientColorSpec.blendArgb(palette.vinylInnerGlowColor, palette.vinylOuterMacaronColor, 0.58f)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            0f, 0f, vinylR,
            intArrayOf(
                softInner,
                palette.vinylInnerGlowColor,
                softInner,
                midMacaron,
                palette.vinylOuterMacaronColor,
                TurntableAmbientColorSpec.blendArgb(palette.vinylOuterMacaronColor, Color.BLACK, 0.14f),
            ),
            floatArrayOf(0.45f, 0.54f, 0.62f, 0.74f, 0.90f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, vinylR, paint)
        paint.shader = null

        val raySave = canvas.save()
        canvas.rotate(angleDeg)
        val rayTint = TurntableAmbientColorSpec.withAlpha(palette.vinylAnalogousTintColor, 28)
        val clear = Color.TRANSPARENT
        paint.shader = SweepGradient(
            0f, 0f,
            intArrayOf(clear, rayTint, clear, Color.argb(24, 255, 255, 255), clear, rayTint, clear),
            floatArrayOf(0f, 0.14f, 0.28f, 0.50f, 0.66f, 0.82f, 1f),
        )
        canvas.drawCircle(0f, 0f, vinylR * 0.985f, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        val baseStroke = maxOf(0.65f, vinylR * 0.0052f)
        for (i in 0..23) {
            val isGap = i == 8 || i == 16
            paint.strokeWidth = if (isGap) baseStroke * 1.4f else baseStroke
            paint.color = when {
                isGap -> Color.argb(46, 255, 255, 255)
                i % 3 == 0 -> Color.argb(44, 255, 255, 255)
                i % 3 == 1 -> TurntableAmbientColorSpec.withAlpha(palette.vinylOuterMacaronColor, 85)
                else -> Color.argb(22, 255, 255, 255)
            }
            canvas.drawCircle(0f, 0f, vinylR * (0.535f + i * 0.019f), paint)
        }
        canvas.restoreToCount(raySave)

        // 柔和压暗层，确保暗环境下温润不刺眼
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(58, 8, 10, 18)
        canvas.drawCircle(0f, 0f, vinylR, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.95f, vinylR * 0.009f)
        paint.color = Color.argb(105, 255, 255, 255)
        canvas.drawCircle(0f, 0f, vinylR - paint.strokeWidth * 0.5f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawStrobeRim(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        vinylR: Float,
        strobeOuterR: Float,
        angleDeg: Float,
        strobeColor: Int,
        strobePower: Float,
    ) {
        paint.shader = LinearGradient(
            cx - strobeOuterR, cy - strobeOuterR, cx + strobeOuterR, cy + strobeOuterR,
            intArrayOf(
                Color.parseColor("#CFD8E6"),
                Color.parseColor("#5A6375"),
                Color.parseColor("#9CA6B8"),
                Color.parseColor("#2B313E"),
            ),
            floatArrayOf(0f, 0.35f, 0.7f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, strobeOuterR, paint)
        paint.shader = null

        val angleRad = Math.toRadians(angleDeg.toDouble())
        val rowSpan = (strobeOuterR - vinylR).coerceAtLeast(3f)
        val radii = floatArrayOf(
            strobeOuterR - rowSpan * 0.24f,
            vinylR + rowSpan * 0.54f,
            vinylR + rowSpan * 0.20f,
        )
        val dotRadii = floatArrayOf(rowSpan * 0.17f, rowSpan * 0.21f, rowSpan * 0.14f)
        strobeDotPaint.color = Color.argb(188, 16, 19, 27)

        for (rIdx in 0..2) {
            val n = strobeRowCounts[rIdx]
            val rad = radii[rIdx]
            val dr = dotRadii[rIdx].coerceAtLeast(0.75f)
            val phaseOffset = if (rIdx == 1) (Math.PI / n) else 0.0
            for (i in 0 until n) {
                val a = angleRad + phaseOffset + (i.toDouble() / n) * Math.PI * 2.0
                val dx = (cos(a) * rad).toFloat()
                val dy = (sin(a) * rad).toFloat()
                canvas.drawCircle(cx + dx, cy + dy, dr, strobeDotPaint)
            }
        }
    }

    private fun drawVinylSurface(
        canvas: Canvas,
        vinylR: Float,
        angleDeg: Float,
        lightDirX: Float,
        lightDirY: Float,
        sheenTint: Int,
        coverAccent: Int,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslAvailable) {
            val shader = agslShader ?: try {
                RuntimeShader(VINYL_AGSL_SOURCE).also { agslShader = it }
            } catch (_: Throwable) {
                agslAvailable = false
                null
            }
            if (shader != null) {
                val len = sqrt(lightDirX * lightDirX + lightDirY * lightDirY)
                val lx = if (len > 1e-4f) lightDirX / len else 0.866f
                val ly = if (len > 1e-4f) lightDirY / len else 0.5f
                shader.setFloatUniform("radius", vinylR)
                shader.setFloatUniform("spinRad", Math.toRadians(angleDeg.toDouble()).toFloat())
                shader.setFloatUniform("lightDir", lx, ly)
                shader.setColorUniform("sheenTint", sheenTint)
                shader.setColorUniform("coverBounce", coverAccent)
                paint.shader = shader
                canvas.drawCircle(0f, 0f, vinylR, paint)
                paint.shader = null
                return
            }
        }

        // API ≤ 32 降级：9 段深曜石 SweepGradient（随光向旋转）+ 24 条清晰同心沟槽 + 3D 倒角
        val sweep = ensureFallbackSurface(vinylR, coverAccent)
        val lightAngleDeg = Math.toDegrees(kotlin.math.atan2(lightDirY.toDouble(), lightDirX.toDouble())).toFloat()
        sheenMatrix.setRotate(lightAngleDeg)
        sweep.setLocalMatrix(sheenMatrix)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader = sweep
        canvas.drawCircle(0f, 0f, vinylR, paint)
        paint.shader = null

        val rotSave = canvas.save()
        canvas.rotate(angleDeg)
        paint.style = Paint.Style.STROKE
        val baseStroke = maxOf(0.65f, vinylR * 0.0052f)
        for (i in 0..23) {
            val isGap = i == 8 || i == 16
            paint.strokeWidth = if (isGap) baseStroke * 1.35f else baseStroke
            paint.color = when {
                isGap -> 0x68000000
                i % 3 == 0 -> 0x28FFFFFF
                i % 3 == 1 -> 0x3E000000
                else -> 0x12FFFFFF
            }
            canvas.drawCircle(0f, 0f, vinylR * (0.535f + i * 0.019f), paint)
        }
        canvas.restoreToCount(rotSave)

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader = ensureFallbackEdge(vinylR)
        canvas.drawCircle(0f, 0f, vinylR, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.85f, vinylR * 0.008f)
        paint.color = 0x5AFFFFFF
        canvas.drawCircle(0f, 0f, vinylR - paint.strokeWidth / 2f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun ensureFallbackSurface(vinylR: Float, coverAccent: Int): SweepGradient {
        val existing = fallbackSurfaceShader
        if (existing != null && fallbackSurfaceRadius == vinylR && fallbackSurfaceTint == coverAccent) {
            return existing
        }
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(coverAccent, hsl)
        val monochrome = hsl[1] < 0.08f
        hsl[1] = (hsl[1] * 0.28f).coerceAtMost(0.24f)
        hsl[2] = if (monochrome) 0.13f else 0.105f + hsl[2] * 0.045f
        val base = ColorUtils.HSLToColor(hsl)
        val shade = ColorUtils.blendARGB(base, 0xFF07080B.toInt(), 0.45f)
        val light = ColorUtils.blendARGB(base, 0xFFC8D4E8.toInt(), 0.32f)
        val bright = ColorUtils.blendARGB(base, 0xFFEEF4FF.toInt(), 0.48f)
        return SweepGradient(
            0f, 0f,
            intArrayOf(base, shade, light, base, bright, shade, base, light, base),
            floatArrayOf(0f, 0.12f, 0.23f, 0.34f, 0.47f, 0.59f, 0.72f, 0.86f, 1f),
        ).also {
            fallbackSurfaceShader = it
            fallbackSurfaceRadius = vinylR
            fallbackSurfaceTint = coverAccent
        }
    }

    private fun ensureFallbackEdge(vinylR: Float): RadialGradient {
        val existing = fallbackEdgeShader
        if (existing != null && fallbackEdgeRadius == vinylR) return existing
        return RadialGradient(
            0f, 0f, vinylR,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0x28FFFFFF, 0x58000000),
            floatArrayOf(0f, 0.89f, 0.968f, 1f),
            Shader.TileMode.CLAMP,
        ).also {
            fallbackEdgeShader = it
            fallbackEdgeRadius = vinylR
        }
    }

    private fun drawCenterLabel(canvas: Canvas, vinylR: Float, angleDeg: Float, coverAccent: Int) {
        val labelR = vinylR * CompactDiscRenderer.VINYL_LABEL_RADIUS
        val save = canvas.save()
        canvas.rotate(angleDeg)
        val shader = artworkShader
        val bmp = artworkBitmap
        if (shader != null && bmp != null && !bmp.isRecycled) {
            val scale = maxOf(labelR * 2f / bmp.width, labelR * 2f / bmp.height)
            labelMatrix.setTranslate(-bmp.width * 0.5f, -bmp.height * 0.5f)
            labelMatrix.postScale(scale, scale)
            shader.setLocalMatrix(labelMatrix)
            labelPaint.shader = shader
            canvas.drawCircle(0f, 0f, labelR, labelPaint)
            labelPaint.shader = null
        } else {
            paint.shader = LinearGradient(
                -labelR, -labelR, labelR, labelR,
                intArrayOf(Color.parseColor("#1E3A8A"), coverAccent, Color.parseColor("#0F172A")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(0f, 0f, labelR, paint)
            paint.shader = null
        }
        // 中心圆封压边高光（对齐 CompactDiscRenderer VINYL）
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.8f, vinylR * 0.008f)
        paint.color = 0x58FFFFFF
        canvas.drawCircle(0f, 0f, labelR, paint)

        // 半透明暗色亚克力内环 + 内轴圈高光 + 金属中心主轴
        val ringR = vinylR * CompactDiscRenderer.VINYL_CENTER_RING_RADIUS
        paint.style = Paint.Style.FILL
        paint.color = CompactDiscRenderer.CENTER_RING_COLOR
        canvas.drawCircle(0f, 0f, ringR, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.7f, vinylR * 0.007f)
        paint.color = 0x42FFFFFF
        canvas.drawCircle(0f, 0f, ringR, paint)
        paint.color = 0x66FFFFFF
        canvas.drawCircle(0f, 0f, vinylR * 0.072f, paint)
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(save)

        val spindleR = vinylR * CompactDiscRenderer.VINYL_CENTER_HOLE_RADIUS
        paint.shader = RadialGradient(
            -spindleR * 0.28f, -spindleR * 0.28f, spindleR,
            intArrayOf(Color.WHITE, Color.parseColor("#94A3B8"), Color.parseColor("#0F172A")),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, spindleR, paint)
        paint.shader = null
    }

    private fun blendColor(c1: Int, c2: Int, ratio: Float): Int {
        val inv = 1f - ratio
        return Color.argb(
            (Color.alpha(c1) * inv + Color.alpha(c2) * ratio).toInt().coerceIn(0, 255),
            (Color.red(c1) * inv + Color.red(c2) * ratio).toInt().coerceIn(0, 255),
            (Color.green(c1) * inv + Color.green(c2) * ratio).toInt().coerceIn(0, 255),
            (Color.blue(c1) * inv + Color.blue(c2) * ratio).toInt().coerceIn(0, 255),
        )
    }

    companion object {
        // 单 Pass AGSL 高质感黑胶：对齐原版 CD 的饱满多瓣丝缎扫光 + 防摩尔纹同心沟槽 + 3D 倒角外沿
        private const val VINYL_AGSL_SOURCE = """
            uniform float radius;
            uniform float spinRad;
            uniform float2 lightDir;
            layout(color) uniform half4 sheenTint;
            layout(color) uniform half4 coverBounce;

            half4 main(float2 coord) {
                float d = length(coord);
                if (d > radius) return half4(0.0);
                float rNorm = d / max(radius, 1.0);
                float aa = clamp((radius - d) / 1.4, 0.0, 1.0);

                // 基础深曜石黑胶底色（带微弱封面色相，保证暗环境下有层次感）
                half3 tintBase = mix(half3(0.095, 0.105, 0.135), coverBounce.rgb * 0.22, 0.24);
                half3 base = mix(tintBase * 1.18, tintBase * 0.62, smoothstep(0.50, 0.98, rNorm));

                // 0.505 ~ 0.975 同心沟槽与两条曲目静音间缝
                float grooveMask = smoothstep(0.502, 0.518, rNorm) * (1.0 - smoothstep(0.968, 0.992, rNorm));
                float grooveFreq1 = sin(rNorm * 185.0);
                float grooveFreq2 = sin(rNorm * 68.0 + sin(atan(coord.y, coord.x) + spinRad) * 0.25);
                float grooves = (grooveFreq1 * 0.58 + grooveFreq2 * 0.42) * 0.5 + 0.5;
                float gap1 = 1.0 - smoothstep(0.0, 0.0085, abs(rNorm - 0.67));
                float gap2 = 1.0 - smoothstep(0.0, 0.0085, abs(rNorm - 0.83));
                float trackBand = 1.0 - max(gap1, gap2) * 0.58;

                base *= (0.82 + 0.34 * grooves) * trackBand;

                // 多瓣丝缎高光（主蝴蝶高光 + 副高光瓣，响应重力光源方向）
                float2 dir = coord / max(d, 0.001);
                float cosA = dot(dir, lightDir);
                float perp = abs(dir.x * lightDir.y - dir.y * lightDir.x);
                float primaryLobe = pow(abs(cosA), 5.2);
                float secondaryLobe = pow(perp, 6.0) * 0.36;
                float softSweep = pow(abs(cosA), 2.2) * 0.26;

                float dispShift = sin((rNorm * 16.0) + cosA * 2.8);
                half3 dispTint = half3(0.95 + 0.07 * dispShift, 0.98, 1.0 - 0.05 * dispShift);
                half3 sheen = sheenTint.rgb * dispTint * ((primaryLobe * 0.44 + secondaryLobe + softSweep) * (0.76 + 0.34 * grooves));

                // 封面漫反射
                half3 bounce = coverBounce.rgb * 0.11 * (0.45 + 0.55 * abs(cosA));
                half3 finalCol = base + (sheen + bounce) * grooveMask;

                // 3D 外沿倒角（0.90 ~ 0.99）与清晰外缘白边高光
                float bevelBright = smoothstep(0.90, 0.968, rNorm) * (1.0 - smoothstep(0.968, 0.992, rNorm)) * 0.18;
                float bevelShade = smoothstep(0.968, 1.0, rNorm) * 0.32;
                float outerRim = smoothstep(0.982, 0.998, rNorm) * 0.36;
                finalCol = finalCol * (1.0 - bevelShade) + half3(bevelBright + outerRim);

                return half4(finalCol * aa, aa);
            }
        """

        // 单 Pass AGSL 半透马卡龙背光黑胶：模拟底部 rNorm=0.56 LED 灯环向上穿透半透唱片
        private const val TRANSLUCENT_VINYL_AGSL_SOURCE = """
            uniform float radius;
            uniform float spinRad;
            uniform float2 lightDir;
            uniform float glowBoost;
            layout(color) uniform half4 innerGlow;
            layout(color) uniform half4 outerMacaron;
            layout(color) uniform half4 analogousTint;

            half4 main(float2 coord) {
                float d = length(coord);
                if (d > radius) return half4(0.0);
                float rNorm = d / max(radius, 1.0);
                float aa = clamp((radius - d) / 1.4, 0.0, 1.0);

                // 高斯背光带峰值落在中心圆标外围 rNorm = 0.56（LED 环正上方），柔和收敛不刺眼
                float ledDist = (rNorm - 0.56) / 0.145;
                float ledCore = exp(-ledDist * ledDist) * (0.62 + 0.14 * glowBoost);

                // 从内环柔和马卡龙平滑过渡到外圈温润马卡龙封面主色，并整体压暗到 0.74 系数
                float radialGrad = smoothstep(0.51, 0.90, rNorm);
                half3 base = mix(innerGlow.rgb, outerMacaron.rgb, radialGrad);
                base = mix(base, innerGlow.rgb, clamp(ledCore * 0.38, 0.0, 0.45));
                base *= 0.74;

                // 0.505 ~ 0.975 清晰半透同心沟槽与 2 条曲目间缝
                float grooveMask = smoothstep(0.502, 0.518, rNorm) * (1.0 - smoothstep(0.968, 0.992, rNorm));
                float grooveFreq1 = sin(rNorm * 185.0);
                float grooveFreq2 = sin(rNorm * 68.0 + sin(atan(coord.y, coord.x) + spinRad) * 0.22);
                float grooves = (grooveFreq1 * 0.58 + grooveFreq2 * 0.42) * 0.5 + 0.5;
                float gap1 = 1.0 - smoothstep(0.0, 0.0085, abs(rNorm - 0.67));
                float gap2 = 1.0 - smoothstep(0.0, 0.0085, abs(rNorm - 0.83));
                float trackBand = 1.0 - max(gap1, gap2) * 0.22;

                base *= (0.90 + 0.18 * grooves) * trackBand;

                // 旋转磨砂亚克力微光束（邻近 +26° 马卡龙微色）
                float ang = atan(coord.y, coord.x) + spinRad * 0.6;
                float rays = pow(max(0.0, sin(ang * 4.0 + rNorm * 2.2)), 3.0) * 0.08 * grooveMask;
                base = mix(base, analogousTint.rgb * 0.78, rays);

                // 清透丝缎高光（响应重力光源方向）
                float2 dir = coord / max(d, 0.001);
                float cosA = dot(dir, lightDir);
                float satin = (pow(abs(cosA), 4.6) * 0.13 + pow(abs(cosA), 2.0) * 0.05) * grooveMask;
                base += half3(satin);

                // 外缘晶透倒角，与下方发光厚环自然衔接
                float rimGlow = smoothstep(0.945, 0.996, rNorm) * 0.14;
                base = clamp(base + half3(rimGlow), 0.0, 1.0);
                return half4(base * aa, aa);
            }
        """
    }
}
