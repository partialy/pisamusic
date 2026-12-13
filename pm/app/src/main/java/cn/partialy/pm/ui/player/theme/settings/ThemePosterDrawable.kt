package cn.partialy.pm.ui.player.theme.settings

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import cn.partialy.pm.ui.player.theme.cover.VinylCenterHoleRenderer
import cn.partialy.pm.ui.player.theme.themes.winter.SnowflakeDrawer
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.VinylFrameId
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonStylePolicy
import kotlin.math.min

/**
 * 纯矢量轻量 9:16 静态预览海报 Drawable：
 * - 用于外层 3 列网格与底部常驻当前使用条，0 帧耗电、零位图缓存占用
 * - 精准呈现背景渐变、粒子意象、方封+CD / 黑胶+装饰框、歌词槽、进度条与 5 键底壳材质
 */
class ThemePosterDrawable(
    private val config: PlayerThemeConfigSpec,
    private val detail: Detail? = null,
) : Drawable() {

    enum class Detail { COVER, PARTICLES }

    private data class PosterPalette(
        val g1: Int,
        val g2: Int,
        val g3: Int,
        val accent: Int,
        val cover: Int,
    )

    private val palette: PosterPalette = resolvePalette(config)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val centerHoleRenderer = VinylCenterHoleRenderer()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rectF = RectF()
    private var lastW = 0
    private var lastH = 0

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width()
        val h = bounds.height()
        if (w > 0 && h > 0 && (w != lastW || h != lastH)) {
            lastW = w
            lastH = h
            bgPaint.shader = LinearGradient(
                bounds.left.toFloat(),
                bounds.top.toFloat(),
                bounds.left + w * 0.3f,
                bounds.bottom.toFloat(),
                intArrayOf(palette.g1, palette.g2, palette.g3),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return

        val sx = w / 120f
        val sy = h / 208f
        val sc = min(sx, sy)

        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())

        // 1. 背景渐变
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        if (detail != null) {
            val scale = min(w / 120f, h / 94f)
            canvas.translate(w * 0.5f, h * 0.5f)
            canvas.scale(scale, scale)
            canvas.translate(-60f, -78f)
            when (detail) {
                Detail.COVER -> if (config.coverStage.stageType == CoverStageType.VINYL_PLAYER) {
                    drawVinylStage(canvas, 1f, 1f, 1f, showFrameDetail = true)
                } else {
                    drawClassicDiscStage(canvas, 1f, 1f, 1f)
                }
                Detail.PARTICLES -> drawParticleDetail(canvas)
            }
            canvas.restore()
            return
        }

        // 2. 粒子装饰意象
        drawParticleMotif(canvas, sx, sy, sc)

        // 3. 封面舞台（黑胶唱片机 vs 默认方封+CD）
        if (config.coverStage.stageType == CoverStageType.VINYL_PLAYER) {
            drawVinylStage(canvas, sx, sy, sc)
        } else {
            drawClassicDiscStage(canvas, sx, sy, sc)
        }

        // 4. 紧凑歌词模拟条
        fillPaint.color = Color.argb(220, 255, 255, 255)
        rectF.set(26f * sx, 132f * sy, 94f * sx, 136.5f * sy)
        canvas.drawRoundRect(rectF, 2.2f * sc, 2.2f * sc, fillPaint)

        fillPaint.color = Color.argb(108, 255, 255, 255)
        rectF.set(36f * sx, 141f * sy, 84f * sx, 144.2f * sy)
        canvas.drawRoundRect(rectF, 1.6f * sc, 1.6f * sc, fillPaint)

        // 5. 进度条
        val progY = 158f * sy
        val trackW = (if (config.progress.rendererId == ThemeIds.PROGRESS_WINTER) 4f else 3f) * sc
        strokePaint.pathEffect = null
        strokePaint.strokeWidth = trackW
        strokePaint.color = Color.argb(56, 255, 255, 255)
        canvas.drawLine(16f * sx, progY, 104f * sx, progY, strokePaint)

        strokePaint.strokeWidth = trackW * 1.05f
        strokePaint.color = palette.accent
        canvas.drawLine(16f * sx, progY, 62f * sx, progY, strokePaint)

        fillPaint.color = Color.WHITE
        val thumbR = (if (config.progress.rendererId == ThemeIds.PROGRESS_CLASSIC) 3.5f else 4.8f) * sc
        canvas.drawCircle(62f * sx, progY, thumbR, fillPaint)

        // 6. 底部 5 控制键（映射底壳材质）
        drawBottomButtons(canvas, sx, sy, sc)

        canvas.restore()
    }

    private fun drawParticleMotif(canvas: Canvas, sx: Float, sy: Float, sc: Float) {
        when (config.particles.presetId) {
            ParticlePresetId.SNOW -> {
                fillPaint.color = Color.argb(215, 255, 255, 255)
                canvas.drawCircle(24f * sx, 34f * sy, 1.4f * sc, fillPaint)
                canvas.drawCircle(78f * sx, 24f * sy, 1.8f * sc, fillPaint)
                canvas.drawCircle(102f * sx, 58f * sy, 1.2f * sc, fillPaint)
                canvas.drawCircle(18f * sx, 112f * sy, 1.6f * sc, fillPaint)
                canvas.drawCircle(96f * sx, 126f * sy, 1.5f * sc, fillPaint)
            }
            ParticlePresetId.BUBBLES -> {
                strokePaint.pathEffect = null
                strokePaint.strokeWidth = 1f * sc
                strokePaint.color = Color.argb(184, 224, 248, 255)
                canvas.drawCircle(22f * sx, 126f * sy, 5f * sc, strokePaint)
                canvas.drawCircle(96f * sx, 50f * sy, 4f * sc, strokePaint)
                canvas.drawCircle(88f * sx, 122f * sy, 6.8f * sc, strokePaint)
                canvas.drawCircle(30f * sx, 46f * sy, 2.8f * sc, strokePaint)
            }
            ParticlePresetId.LEAVES -> {
                fillPaint.color = withAlpha(palette.accent, 200)
                drawTinyOval(canvas, 26f * sx, 34f * sy, 4f * sc, 2f * sc, 35f)
                drawTinyOval(canvas, 94f * sx, 48f * sy, 4.2f * sc, 2.2f * sc, -28f)
                drawTinyOval(canvas, 24f * sx, 120f * sy, 3.8f * sc, 2f * sc, 20f)
            }
            ParticlePresetId.RAIN -> {
                strokePaint.pathEffect = null
                strokePaint.strokeWidth = 1f * sc
                strokePaint.color = Color.argb(122, 186, 230, 253)
                canvas.drawLine(22f * sx, 22f * sy, 18f * sx, 38f * sy, strokePaint)
                canvas.drawLine(88f * sx, 30f * sy, 84f * sx, 48f * sy, strokePaint)
                canvas.drawLine(34f * sx, 112f * sy, 30f * sx, 128f * sy, strokePaint)
            }
            ParticlePresetId.STARDUST -> {
                fillPaint.color = Color.argb(210, 255, 255, 255)
                canvas.drawCircle(20f * sx, 28f * sy, 1.2f * sc, fillPaint)
                canvas.drawCircle(96f * sx, 34f * sy, 1.5f * sc, fillPaint)
                canvas.drawCircle(82f * sx, 18f * sy, 0.9f * sc, fillPaint)
                canvas.drawCircle(28f * sx, 122f * sy, 1.3f * sc, fillPaint)
            }
            ParticlePresetId.NONE -> Unit
        }
    }

    /** 静态粒子示意，不启动独立动画或粒子引擎。 */
    private fun drawParticleDetail(canvas: Canvas) {
        val points = listOf(30f to 60f, 75f to 51f, 98f to 77f, 46f to 96f, 80f to 108f)
        strokePaint.pathEffect = null
        points.forEachIndexed { index, (x, y) ->
            val r = if (index % 2 == 0) 8f else 5f
            when (config.particles.presetId) {
                ParticlePresetId.SNOW -> {
                    canvas.save()
                    canvas.translate(x, y)
                    SnowflakeDrawer.drawSnowflake(canvas, r, 1.1f, 0xFFD9F2FF.toInt(), true)
                    canvas.restore()
                }
                ParticlePresetId.BUBBLES -> {
                    strokePaint.color = 0xFF99E8FF.toInt()
                    strokePaint.strokeWidth = 1.4f
                    canvas.drawCircle(x, y, r, strokePaint)
                    fillPaint.color = 0xB3FFFFFF.toInt()
                    canvas.drawCircle(x - r * .35f, y - r * .4f, 1.5f, fillPaint)
                }
                ParticlePresetId.LEAVES -> {
                    fillPaint.color = if (index % 2 == 0) 0xFFF5BA72.toInt() else 0xFFDA795B.toInt()
                    drawTinyOval(canvas, x, y, r, r * .45f, if (index % 2 == 0) 35f else -35f)
                }
                ParticlePresetId.RAIN -> {
                    strokePaint.color = 0xFF9ACDFB.toInt()
                    strokePaint.strokeWidth = 1.8f
                    canvas.drawLine(x, y - r, x - 5f, y + r, strokePaint)
                }
                ParticlePresetId.STARDUST -> {
                    fillPaint.color = 0xFFFFE6A8.toInt()
                    canvas.drawCircle(x, y, r * .3f, fillPaint)
                    strokePaint.color = fillPaint.color
                    strokePaint.strokeWidth = 1f
                    canvas.drawLine(x - r, y, x + r, y, strokePaint)
                    canvas.drawLine(x, y - r, x, y + r, strokePaint)
                }
                ParticlePresetId.NONE -> Unit
            }
        }
        if (config.particles.presetId == ParticlePresetId.NONE) {
            strokePaint.color = 0xFFB9C8D9.toInt()
            strokePaint.strokeWidth = 2f
            canvas.drawCircle(60f, 78f, 18f, strokePaint)
            canvas.drawLine(47f, 65f, 73f, 91f, strokePaint)
        }
    }


    private fun drawTinyOval(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, deg: Float) {
        canvas.save()
        canvas.rotate(deg, cx, cy)
        rectF.set(cx - rx, cy - ry, cx + rx, cy + ry)
        canvas.drawOval(rectF, fillPaint)
        canvas.restore()
    }

    private fun drawVinylStage(canvas: Canvas, sx: Float, sy: Float, sc: Float, showFrameDetail: Boolean = false) {
        val cx = 60f * sx
        val cy = 78f * sy
        val layerR = 35f * sc
        val discLayer = canvas.saveLayer(cx - layerR, cy - layerR, cx + layerR, cy + layerR, null)

        fillPaint.color = 0xFF10141F.toInt()
        canvas.drawCircle(cx, cy, 33f * sc, fillPaint)

        strokePaint.pathEffect = null
        strokePaint.strokeWidth = 1.4f * sc
        strokePaint.color = Color.argb(56, 255, 255, 255)
        canvas.drawCircle(cx, cy, 33f * sc, strokePaint)

        strokePaint.strokeWidth = 1f * sc
        strokePaint.color = Color.argb(22, 255, 255, 255)
        canvas.drawCircle(cx, cy, 27f * sc, strokePaint)

        fillPaint.color = palette.cover
        canvas.drawCircle(cx, cy, 17f * sc, fillPaint)
        strokePaint.strokeWidth = 1.2f * sc
        strokePaint.color = palette.accent
        canvas.drawCircle(cx, cy, 17f * sc, strokePaint)

        centerHoleRenderer.draw(canvas, cx, cy, 33f * sc)
        canvas.restoreToCount(discLayer)

        if (config.coverStage.vinylFrameId != VinylFrameId.NONE) {
            strokePaint.strokeWidth = 1.2f * sc
            val frame = config.coverStage.vinylFrameId
            strokePaint.color = if (showFrameDetail) when (frame) {
                VinylFrameId.ICE_CRYSTAL -> 0xFFD5F1FF.toInt()
                VinylFrameId.WATER_RING -> 0xFF79DBF5.toInt()
                VinylFrameId.GOLD_RING -> 0xFFFFD58A.toInt()
                else -> palette.accent
            } else withAlpha(palette.accent, 200)
            strokePaint.pathEffect = if (!showFrameDetail || frame == VinylFrameId.ICE_CRYSTAL)
                DashPathEffect(floatArrayOf(10f * sc, 5f * sc), 0f) else null
            canvas.drawCircle(cx, cy, 37f * sc, strokePaint)
            strokePaint.pathEffect = null
            if (showFrameDetail) {
                strokePaint.strokeWidth = 0.8f * sc
                canvas.drawCircle(cx, cy, 40f * sc, strokePaint)
                if (frame == VinylFrameId.ICE_CRYSTAL) {
                    for (i in 0 until 6) {
                        canvas.save()
                        canvas.rotate(i * 60f, cx, cy)
                        canvas.translate(cx, cy - 37f * sc)
                        SnowflakeDrawer.drawSnowflake(canvas, 5f * sc, 0.8f * sc, strokePaint.color, false)
                        canvas.restore()
                    }
                }
            }
        }
    }

    private fun drawClassicDiscStage(canvas: Canvas, sx: Float, sy: Float, sc: Float) {
        val cdX = 80f * sx
        val cdY = 78f * sy
        fillPaint.color = 0xFF121826.toInt()
        canvas.drawCircle(cdX, cdY, 28f * sc, fillPaint)
        strokePaint.pathEffect = null
        strokePaint.strokeWidth = 1f * sc
        strokePaint.color = Color.argb(42, 255, 255, 255)
        canvas.drawCircle(cdX, cdY, 28f * sc, strokePaint)

        rectF.set(24f * sx, 46f * sy, 86f * sx, 108f * sy)
        fillPaint.color = palette.cover
        canvas.drawRoundRect(rectF, 10f * sc, 10f * sc, fillPaint)
        strokePaint.strokeWidth = 1.1f * sc
        strokePaint.color = Color.argb(66, 255, 255, 255)
        canvas.drawRoundRect(rectF, 10f * sc, 10f * sc, strokePaint)

        fillPaint.color = withAlpha(palette.accent, 82)
        canvas.drawCircle(55f * sx, 77f * sy, 14f * sc, fillPaint)
    }

    private fun drawBottomButtons(canvas: Canvas, sx: Float, sy: Float, sc: Float) {
        val cy = 180f * sy
        val shell = config.buttons.shellStyle
        val btnFill = if (shell == ButtonShellStyle.NONE) {
            Color.argb(16, 255, 255, 255)
        } else {
            Color.argb(52, 255, 255, 255)
        }
        val btnStroke = when (shell) {
            ButtonShellStyle.FROZEN -> 0xFFE0F2FE.toInt()
            ButtonShellStyle.LIQUID -> Color.argb(166, 255, 255, 255)
            ButtonShellStyle.FROSTED -> Color.argb(98, 255, 255, 255)
            ButtonShellStyle.NONE -> Color.TRANSPARENT
        }
        val strokeW = when (shell) {
            ButtonShellStyle.FROZEN -> 1.2f * sc
            ButtonShellStyle.LIQUID -> 1.0f * sc
            ButtonShellStyle.FROSTED -> 0.8f * sc
            ButtonShellStyle.NONE -> 0f
        }
        strokePaint.pathEffect = null

        val xs = floatArrayOf(24f, 42f, 60f, 78f, 96f)
        for (i in xs.indices) {
            val cx = xs[i] * sx
            val r = (if (i == 2) 10.5f else 7f) * sc
            fillPaint.color = if (i == 2) Color.argb(82, 255, 255, 255) else btnFill
            canvas.drawCircle(cx, cy, r, fillPaint)
            if (strokeW > 0f) {
                strokePaint.strokeWidth = strokeW
                strokePaint.color = btnStroke
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        bgPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    companion object {
        private fun resolvePalette(config: PlayerThemeConfigSpec): PosterPalette =
            when (config.background.rendererId) {
                ThemeIds.BG_UNDERWATER -> PosterPalette(
                    g1 = 0xFF062C54.toInt(),
                    g2 = 0xFF0B659E.toInt(),
                    g3 = 0xFF051A33.toInt(),
                    accent = 0xFFA5F3FC.toInt(),
                    cover = 0xFF0D5488.toInt(),
                )
                ThemeIds.BG_RAINY_SEA -> PosterPalette(
                    g1 = 0xFF050911.toInt(),
                    g2 = 0xFF132033.toInt(),
                    g3 = 0xFF020408.toInt(),
                    accent = 0xFF8EC5FF.toInt(),
                    cover = 0xFF101D30.toInt(),
                )
                ThemeIds.BG_COSMIC -> PosterPalette(
                    g1 = 0xFF090D20.toInt(),
                    g2 = 0xFF2B205E.toInt(),
                    g3 = 0xFF070A16.toInt(),
                    accent = PlayerButtonStylePolicy.parseColorOrDefault(config.progress.orbColor, 0xFFFEF08A.toInt()),
                    cover = 0xFF232056.toInt(),
                )
                ThemeIds.BG_IMAGE -> PosterPalette(
                    g1 = 0xFF2F1630.toInt(),
                    g2 = 0xFF7A3D61.toInt(),
                    g3 = 0xFF181022.toInt(),
                    accent = 0xFFFBCFE8.toInt(),
                    cover = 0xFF5C2B4C.toInt(),
                )
                ThemeIds.BG_CUSTOM_PHOTO -> PosterPalette(
                    g1 = 0xFF1B3556.toInt(),
                    g2 = 0xFF46749E.toInt(),
                    g3 = 0xFF102138.toInt(),
                    accent = 0xFFDBEAFE.toInt(),
                    cover = 0xFF28527A.toInt(),
                )
                ThemeIds.BG_FLOWING, ThemeIds.BG_CLASSIC -> PosterPalette(
                    g1 = 0xFF13244A.toInt(),
                    g2 = 0xFF312E81.toInt(),
                    g3 = 0xFF0C1324.toInt(),
                    accent = 0xFF7DD3FC.toInt(),
                    cover = 0xFF1E3A8A.toInt(),
                )
                ThemeIds.BG_BLUR -> PosterPalette(
                    g1 = 0xFF1E3A5F.toInt(),
                    g2 = 0xFF1B2848.toInt(),
                    g3 = 0xFF0C1322.toInt(),
                    accent = 0xFFBAE6FD.toInt(),
                    cover = 0xFF1D3557.toInt(),
                )
                ThemeIds.BG_BLACK -> PosterPalette(
                    g1 = 0xFF050608.toInt(),
                    g2 = 0xFF090B10.toInt(),
                    g3 = 0xFF000000.toInt(),
                    accent = 0xFFE2E8F0.toInt(),
                    cover = 0xFF181C26.toInt(),
                )
                else -> PosterPalette(
                    g1 = 0xFF0C1B33.toInt(),
                    g2 = 0xFF234A78.toInt(),
                    g3 = 0xFF0A1628.toInt(),
                    accent = 0xFFE0F2FE.toInt(),
                    cover = 0xFF1D406B.toInt(),
                )
            }

        private fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}

/**
 * 经典模式三张卡片的轻量静态缩略图（cover-flow / cover-blur / black）。
 */
class ClassicThumbDrawable(
    private val style: ClassicBackgroundStyle,
) : Drawable() {

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaintA = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaintB = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat().coerceAtLeast(1f)
        val h = bounds.height().toFloat().coerceAtLeast(1f)
        when (style) {
            ClassicBackgroundStyle.COVER_FLOW -> {
                basePaint.shader = null
                basePaint.color = 0xFF0E1628.toInt()
                glowPaintA.shader = RadialGradient(
                    w * 0.25f,
                    h * 0.25f,
                    w * 0.85f,
                    0xFF38BDF8.toInt(),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
                glowPaintB.shader = RadialGradient(
                    w * 0.80f,
                    h * 0.75f,
                    w * 0.85f,
                    0xFF6366F1.toInt(),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            ClassicBackgroundStyle.COVER_BLUR -> {
                basePaint.shader = LinearGradient(
                    0f,
                    0f,
                    0f,
                    h,
                    0xFF1E3A5F.toInt(),
                    0xFF0F172A.toInt(),
                    Shader.TileMode.CLAMP,
                )
                glowPaintA.shader = RadialGradient(
                    w * 0.50f,
                    h * 0.35f,
                    w * 0.75f,
                    Color.argb(115, 125, 211, 252),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
                glowPaintB.shader = null
            }
            ClassicBackgroundStyle.BLACK -> {
                basePaint.shader = null
                basePaint.color = Color.BLACK
                glowPaintA.shader = null
                glowPaintB.shader = null
            }
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        canvas.drawRect(0f, 0f, w, h, basePaint)
        if (glowPaintA.shader != null) canvas.drawRect(0f, 0f, w, h, glowPaintA)
        if (glowPaintB.shader != null) canvas.drawRect(0f, 0f, w, h, glowPaintB)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        basePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        basePaint.colorFilter = colorFilter
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
