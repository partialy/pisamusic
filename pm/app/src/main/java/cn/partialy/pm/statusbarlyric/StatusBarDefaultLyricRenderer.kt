package cn.partialy.pm.statusbarlyric

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.Shader
import android.text.TextPaint
import cn.partialy.pm.ui.player.lyricstyle.EffectGlyph
import cn.partialy.pm.ui.player.lyricstyle.EffectLineLayout
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfig
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.player.lyricstyle.LyricVisualInsets
import cn.partialy.pm.ui.player.lyricstyle.RowSweepCursor
import cn.partialy.pm.ui.player.lyricstyle.colorWithAlpha
import cn.partialy.pm.ui.player.lyricstyle.computeV2GlyphLiftY
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 状态栏默认歌词渲染器（单 Pass 双色 LinearGradient Shader）：
 * 消除内层 `saveLayer` 与 `DST_IN` 离屏遮罩，对齐播放器默认样式的软边扫光、
 * 700ms 微浮起及长词强调（轻微放大 + 柔和辉光），并支持零 `saveLayer` 的层透明度合成。
 */
internal class StatusBarDefaultLyricRenderer {
    private val clip = Rect()
    private val matrix = Matrix()
    private val cursor = RowSweepCursor()

    private var lastLayout: EffectLineLayout? = null
    private var cachedSweepShader: LinearGradient? = null
    private var cachedFadeWidth = -1f
    private var cachedSungColor = 0
    private var cachedUnsungColor = 0

    private var paletteShader: LinearGradient? = null
    private var paletteWidth = -1f
    private var paletteColors: List<Int>? = null

    fun draw(
        canvas: Canvas,
        layout: EffectLineLayout,
        paint: TextPaint,
        positionMs: Long,
        lineProgress: Float,
        wordMode: Boolean,
        sung: Int,
        unsung: Int,
        density: Float,
        animate: Boolean,
        typewriter: Boolean = false,
        staticPalette: List<Int> = emptyList(),
        layerAlpha: Float = 1f,
    ) {
        val alpha = layerAlpha.coerceIn(0f, 1f)
        if (alpha <= MIN_VISIBLE_ALPHA) return
        val row = layout.rows.firstOrNull() ?: return
        val segment = layout.segments.firstOrNull() ?: return
        if (lastLayout !== layout) {
            lastLayout = layout
            cursor.reset()
        }

        val timeline = row.sweepTimeline
        val hasWordTimeline = wordMode && !timeline.isEmpty
        val width = layout.totalLogicalWidth
        val focus = if (hasWordTimeline) {
            timeline.sweepCenter(positionMs, cursor)
        } else {
            width * lineProgress.coerceIn(0f, 1f)
        }
        val fade = if (hasWordTimeline) {
            timeline.fadeWidth.coerceAtLeast(1f)
        } else {
            paint.measureText("M").coerceAtLeast(1f)
        }
        val before = if (hasWordTimeline) positionMs <= timeline.rowStartMs else lineProgress <= 0f
        val complete = if (hasWordTimeline) positionMs >= timeline.rowEndMs else lineProgress >= 1f
        val baseUnsung = if (typewriter) Color.TRANSPARENT else unsung
        val alphaInt = (alpha * 255f).roundToInt().coerceIn(0, 255)
        val usePalette = !animate && staticPalette.size >= 2 && width > 0f

        paint.shader = null
        paint.clearShadowLayer()
        paint.alpha = 255

        try {
            if (usePalette) {
                drawStaticPalette(
                    canvas = canvas,
                    paint = paint,
                    text = segment.text,
                    x = row.left,
                    baselineY = row.baselineY,
                    width = width,
                    focus = focus,
                    before = before,
                    complete = complete,
                    baseUnsung = baseUnsung,
                    staticPalette = staticPalette,
                    layerAlpha = alpha,
                    layerAlphaInt = alphaInt,
                )
                return
            }

            if (!hasWordTimeline) {
                drawLineMode(
                    canvas = canvas,
                    paint = paint,
                    text = segment.text,
                    x = row.left,
                    baselineY = row.baselineY,
                    focus = focus,
                    fade = fade,
                    before = before,
                    complete = complete,
                    sung = sung,
                    baseUnsung = baseUnsung,
                    layerAlpha = alpha,
                    layerAlphaInt = alphaInt,
                )
                return
            }

            val maxLiftPx = if (animate) MAX_LIFT_DP * density else 0f
            val lastGlyphStart = row.glyphs.lastOrNull()?.startTimeMs ?: timeline.rowEndMs
            val settleEndMs = if (animate) maxOf(timeline.rowEndMs, lastGlyphStart + SETTLE_TAIL_MS) else timeline.rowEndMs

            when {
                // 未唱整行快路径：单次 drawText
                before -> {
                    if (!typewriter) {
                        paint.color = colorWithAlpha(unsung, alpha)
                        canvas.drawText(segment.text, row.left, row.baselineY, paint)
                    }
                }

                // 已唱且微浮起/长词强调均已落位快路径：单次 drawText
                positionMs >= settleEndMs -> {
                    paint.color = colorWithAlpha(sung, alpha)
                    canvas.drawText(segment.text, row.left, row.baselineY - maxLiftPx, paint)
                }

                // 扫光已结束但仍在 700ms 微浮起/长词余韵内：无 Shader 单遍逐字
                complete -> {
                    paint.color = colorWithAlpha(sung, alpha)
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        sung = sung,
                        posMs = positionMs,
                        maxLiftPx = maxLiftPx,
                        density = density,
                        animate = animate,
                        layerAlpha = alpha,
                    )
                }

                // 扫光中：单 Pass 双色 LinearGradient Shader（零 saveLayer）
                else -> {
                    val shader = obtainSweepShader(fade, sung, baseUnsung)
                    matrix.setTranslate(focus, 0f)
                    shader.setLocalMatrix(matrix)
                    paint.color = Color.WHITE
                    paint.alpha = alphaInt
                    paint.shader = shader
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        sung = sung,
                        posMs = positionMs,
                        maxLiftPx = maxLiftPx,
                        density = density,
                        animate = animate,
                        layerAlpha = alpha,
                    )
                }
            }
        } finally {
            paint.shader = null
            paint.clearShadowLayer()
            paint.alpha = 255
        }
    }

    private fun drawLineMode(
        canvas: Canvas,
        paint: TextPaint,
        text: String,
        x: Float,
        baselineY: Float,
        focus: Float,
        fade: Float,
        before: Boolean,
        complete: Boolean,
        sung: Int,
        baseUnsung: Int,
        layerAlpha: Float,
        layerAlphaInt: Int,
    ) {
        when {
            before -> if (Color.alpha(baseUnsung) > 0) {
                paint.color = colorWithAlpha(baseUnsung, layerAlpha)
                canvas.drawText(text, x, baselineY, paint)
            }
            complete -> {
                paint.color = colorWithAlpha(sung, layerAlpha)
                canvas.drawText(text, x, baselineY, paint)
            }
            else -> {
                val shader = obtainSweepShader(fade, sung, baseUnsung)
                matrix.setTranslate(focus, 0f)
                shader.setLocalMatrix(matrix)
                paint.color = Color.WHITE
                paint.alpha = layerAlphaInt
                paint.shader = shader
                canvas.drawText(text, x, baselineY, paint)
            }
        }
    }

    private fun drawStaticPalette(
        canvas: Canvas,
        paint: TextPaint,
        text: String,
        x: Float,
        baselineY: Float,
        width: Float,
        focus: Float,
        before: Boolean,
        complete: Boolean,
        baseUnsung: Int,
        staticPalette: List<Int>,
        layerAlpha: Float,
        layerAlphaInt: Int,
    ) {
        if (before) {
            if (Color.alpha(baseUnsung) > 0) {
                paint.color = colorWithAlpha(baseUnsung, layerAlpha)
                canvas.drawText(text, x, baselineY, paint)
            }
            return
        }
        val shader = obtainPaletteShader(width, staticPalette)
        if (complete) {
            paint.color = Color.WHITE
            paint.alpha = layerAlphaInt
            paint.shader = shader
            canvas.drawText(text, x, baselineY, paint)
            return
        }
        if (!canvas.getClipBounds(clip) || clip.isEmpty) return
        val splitX = focus.coerceIn(clip.left.toFloat(), clip.right.toFloat())
        if (Color.alpha(baseUnsung) > 0 && splitX < clip.right.toFloat()) {
            val saveRight = canvas.save()
            canvas.clipRect(splitX, clip.top.toFloat(), clip.right.toFloat(), clip.bottom.toFloat())
            paint.shader = null
            paint.color = colorWithAlpha(baseUnsung, layerAlpha)
            canvas.drawText(text, x, baselineY, paint)
            canvas.restoreToCount(saveRight)
        }
        if (splitX > clip.left.toFloat()) {
            val saveLeft = canvas.save()
            canvas.clipRect(clip.left.toFloat(), clip.top.toFloat(), splitX, clip.bottom.toFloat())
            paint.color = Color.WHITE
            paint.alpha = layerAlphaInt
            paint.shader = shader
            canvas.drawText(text, x, baselineY, paint)
            canvas.restoreToCount(saveLeft)
        }
    }

    private fun drawRowGlyphs(
        canvas: Canvas,
        paint: TextPaint,
        glyphs: List<EffectGlyph>,
        sung: Int,
        posMs: Long,
        maxLiftPx: Float,
        density: Float,
        animate: Boolean,
        layerAlpha: Float,
    ) {
        for (i in glyphs.indices) {
            val glyph = glyphs[i]
            val y = if (animate) {
                glyph.baselineY + computeV2GlyphLiftY(posMs, glyph.startTimeMs, maxLiftPx)
            } else {
                glyph.baselineY
            }
            if (!animate) {
                canvas.drawText(glyph.text, glyph.x, y, paint)
                continue
            }
            val dur = (glyph.endTimeMs - glyph.startTimeMs).coerceAtLeast(1L)
            val isActive = posMs in glyph.startTimeMs until glyph.endTimeMs
            val isLongEmphasize = dur >= EMPHASIZE_MIN_DURATION_MS && glyph.text.trim().isNotEmpty()
            if (isActive && isLongEmphasize) {
                val phase = (posMs - glyph.startTimeMs).toFloat() / dur.toFloat()
                val arc = sin(phase.toDouble() * PI).toFloat()
                val scale = 1f + EMPHASIZE_SCALE_BOOST * arc
                val pivotX = glyph.x + glyph.width * 0.5f
                val useGlow = dur >= EMPHASIZE_GLOW_DURATION_MS
                if (useGlow) {
                    val glowAlpha = (arc * MAX_GLOW_ALPHA).coerceIn(0f, MAX_GLOW_ALPHA) * layerAlpha
                    paint.setShadowLayer(
                        GLOW_RADIUS_DP * density,
                        0f,
                        0f,
                        colorWithAlpha(sung, glowAlpha),
                    )
                }
                canvas.save()
                canvas.translate(pivotX, y)
                canvas.scale(scale, scale)
                canvas.translate(-pivotX, -y)
                canvas.drawText(glyph.text, glyph.x, y, paint)
                canvas.restore()
                if (useGlow) {
                    paint.clearShadowLayer()
                }
            } else {
                canvas.drawText(glyph.text, glyph.x, y, paint)
            }
        }
    }

    private fun obtainSweepShader(
        fadeWidth: Float,
        sungColor: Int,
        unsungColor: Int,
    ): LinearGradient {
        val current = cachedSweepShader
        if (current != null &&
            cachedFadeWidth == fadeWidth &&
            cachedSungColor == sungColor &&
            cachedUnsungColor == unsungColor
        ) {
            return current
        }
        val half = max(fadeWidth * 0.5f, 0.5f)
        val created = LinearGradient(
            -half,
            0f,
            half,
            0f,
            sungColor,
            unsungColor,
            Shader.TileMode.CLAMP,
        )
        cachedFadeWidth = fadeWidth
        cachedSungColor = sungColor
        cachedUnsungColor = unsungColor
        cachedSweepShader = created
        return created
    }

    private fun obtainPaletteShader(width: Float, palette: List<Int>): LinearGradient {
        val current = paletteShader
        if (current != null && paletteWidth == width && paletteColors == palette) {
            return current
        }
        val created = LinearGradient(
            0f,
            0f,
            width,
            0f,
            palette.toIntArray(),
            null,
            Shader.TileMode.CLAMP,
        )
        paletteWidth = width
        paletteColors = palette
        paletteShader = created
        return created
    }

    fun release() {
        cachedSweepShader = null
        cachedFadeWidth = -1f
        cachedSungColor = 0
        cachedUnsungColor = 0
        paletteShader = null
        paletteWidth = -1f
        paletteColors = null
        lastLayout = null
        cursor.reset()
    }

    companion object {
        const val MAX_LIFT_DP = 1.5f
        const val EMPHASIZE_SCALE_BOOST = 0.08f
        const val EMPHASIZE_MIN_DURATION_MS = 1000L
        const val EMPHASIZE_GLOW_DURATION_MS = 1200L
        const val GLOW_RADIUS_DP = 5f
        private const val MAX_GLOW_ALPHA = 0.50f
        private const val SETTLE_TAIL_MS = 750L
        private const val MIN_VISIBLE_ALPHA = 0.004f

        /** 微浮起、长词呼吸放大与柔和辉光所需的保守上下防裁切余量。 */
        fun visualInsets(textSizePx: Float, density: Float): LyricVisualInsets = LyricVisualInsets(
            top = MAX_LIFT_DP * density + textSizePx * EMPHASIZE_SCALE_BOOST + 3f * density,
            bottom = 3f * density,
        )
    }
}

internal data class StatusBarStyleColors(val sung: Int, val unsung: Int, val staticPalette: List<Int> = emptyList()) {
    companion object {
        fun resolve(prefs: StatusBarLyricConfig, config: LyricEffectConfig): StatusBarStyleColors = when (config.styleId) {
            LyricEffectStyleId.DEFAULT, LyricEffectStyleId.ACCOMPANIST -> StatusBarStyleColors(prefs.sungColorArgb, prefs.unsungColorArgb)
            LyricEffectStyleId.TYPEWRITER -> StatusBarStyleColors(config.typewriter.textColorArgb, config.typewriter.textColorArgb)
            LyricEffectStyleId.INK -> StatusBarStyleColors(config.ink.highlightStartColorArgb, config.ink.unlitColorArgb,
                listOf(config.ink.highlightStartColorArgb, config.ink.highlightTipColorArgb))
            LyricEffectStyleId.BOUNCE -> StatusBarStyleColors(config.bounce.sungColorArgb, config.bounce.unlitColorArgb)
            LyricEffectStyleId.SPOTLIGHT -> StatusBarStyleColors(config.spotlight.sungColorArgb, config.spotlight.unlitColorArgb)
            LyricEffectStyleId.NEON -> StatusBarStyleColors(config.neon.colorMidArgb, config.neon.unlitColorArgb,
                listOf(config.neon.colorStartArgb, config.neon.colorMidArgb, config.neon.colorEndArgb))
            LyricEffectStyleId.OCEAN -> StatusBarStyleColors(config.ocean.sungColorArgb, config.ocean.unlitColorArgb)
        }
    }
}

/**
 * 状态栏副歌词渲染器：单 Pass 双色 LinearGradient Shader（零 saveLayer），
 * 轻量低功耗地跟随主歌词行进度柔和扫光。
 */
internal class StatusBarSecondaryLyricRenderer {
    private val matrix = Matrix()
    private var cachedShader: LinearGradient? = null
    private var cachedFade = -1f
    private var cachedSung = 0
    private var cachedUnsung = 0

    fun draw(
        canvas: Canvas,
        text: String,
        width: Float,
        baselineY: Float,
        paint: TextPaint,
        progress: Float,
        sung: Int,
        unsung: Int,
        layerAlpha: Float = 1f,
    ) {
        val alpha = layerAlpha.coerceIn(0f, 1f)
        if (alpha <= 0.004f || text.isEmpty() || width <= 0f) return
        val p = progress.coerceIn(0f, 1f)
        val softSung = colorWithAlpha(sung, SUNG_ALPHA_FACTOR)
        val softUnsung = colorWithAlpha(unsung, UNSUNG_ALPHA_FACTOR)
        paint.shader = null
        paint.clearShadowLayer()
        try {
            when {
                p <= 0f -> {
                    paint.color = colorWithAlpha(softUnsung, alpha)
                    canvas.drawText(text, 0f, baselineY, paint)
                }
                p >= 1f -> {
                    paint.color = colorWithAlpha(softSung, alpha)
                    canvas.drawText(text, 0f, baselineY, paint)
                }
                else -> {
                    val fade = paint.measureText("M").coerceAtLeast(1f)
                    val half = fade * 0.5f
                    val focus = -half + (width + fade) * p
                    val shader = obtainShader(fade, softSung, softUnsung)
                    matrix.setTranslate(focus, 0f)
                    shader.setLocalMatrix(matrix)
                    paint.color = Color.WHITE
                    paint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                    paint.shader = shader
                    canvas.drawText(text, 0f, baselineY, paint)
                }
            }
        } finally {
            paint.shader = null
            paint.alpha = 255
        }
    }

    private fun obtainShader(fade: Float, sung: Int, unsung: Int): LinearGradient {
        val current = cachedShader
        if (current != null && cachedFade == fade && cachedSung == sung && cachedUnsung == unsung) {
            return current
        }
        val half = max(fade * 0.5f, 0.5f)
        return LinearGradient(-half, 0f, half, 0f, sung, unsung, Shader.TileMode.CLAMP).also {
            cachedShader = it
            cachedFade = fade
            cachedSung = sung
            cachedUnsung = unsung
        }
    }

    fun release() {
        cachedShader = null
        cachedFade = -1f
        cachedSung = 0
        cachedUnsung = 0
    }

    private companion object {
        const val SUNG_ALPHA_FACTOR = 0.92f
        const val UNSUNG_ALPHA_FACTOR = 0.72f
    }
}
