package cn.partialy.pm.ui.player.lyricstyle

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.text.TextPaint
import cn.partialy.pm.ui.player.LyricDisplayStyle
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * 默认经典歌词渲染器（单 Pass 双色 LinearGradient Shader）：
 * 消除逐行 `canvas.saveLayer` 与 `DST_IN` 双遍绘制，保留整行软边推进、700ms 微浮起、
 * 可选逐字放大与长词强调柔和辉光。
 */
internal class DefaultLyricLineRenderer(
    private val layoutEngine: KaraokeLyricLayoutEngine,
) : LyricEffectRenderer {

    private val sweepMatrix = Matrix()

    private var cachedFadeWidth = -1f
    private var cachedHighlightColor = 0
    private var cachedBaseColor = 0
    private var cachedSweepShader: LinearGradient? = null
    private var cachedCursorsLayoutKey: EffectLineLayout? = null
    private val rowCursors = ArrayList<RowSweepCursor>(4)

    override fun drawCurrentLine(canvas: Canvas, frame: LyricEffectRenderFrame) {
        val paint = frame.paint
        val style = frame.displayStyle
        val baseColor = currentBaseColor(style)
        val highlightColor = style.currentColorArgb
        val segments = frame.layout.segments
        if (segments.isEmpty()) return

        if (!frame.showProgress || !frame.wordMode || !frame.line.hasWordTiming) {
            paint.shader = null
            paint.clearShadowLayer()
            paint.color = if (frame.showProgress) highlightColor else baseColor
            layoutEngine.drawWrappedSegmentsCentered(
                paint = paint,
                segments = segments,
                centerBaseline = frame.centerBaseline,
                wrappedLineGapPx = frame.wrappedLineGapPx,
            ) { segment, segmentBaseline ->
                val x = layoutEngine.lineX(
                    paint = paint,
                    text = segment.text,
                    maxTextWidth = frame.maxTextWidth,
                    viewWidth = frame.viewWidth,
                    paddingLeft = frame.paddingLeft,
                    paddingRight = frame.paddingRight,
                    alignment = style.alignment,
                )
                canvas.drawText(segment.text, x, segmentBaseline, paint)
            }
            return
        }

        val rows = frame.layout.rows
        if (rows.isEmpty()) return
        ensureRowCursors(frame.layout, rows.size)

        val maxLiftPx = MAX_LIFT_DP * frame.density
        val posMs = frame.positionMs
        val scaleEnabled = style.wordScaleEnabled

        for (rowIdx in rows.indices) {
            val row = rows[rowIdx]
            val timeline = row.sweepTimeline
            val segment = segments.getOrNull(rowIdx)

            if (timeline.isEmpty) {
                if (segment == null) continue
                paint.shader = null
                paint.clearShadowLayer()
                paint.color = baseColor
                canvas.drawText(segment.text, row.left, row.baselineY, paint)
                continue
            }

            when {
                // 未唱整行快路径：单次 drawText
                posMs <= timeline.rowStartMs -> {
                    paint.shader = null
                    paint.clearShadowLayer()
                    paint.color = baseColor
                    if (segment != null) {
                        canvas.drawText(segment.text, row.left, row.baselineY, paint)
                    } else {
                        drawRowGlyphsStatic(canvas, paint, row.glyphs, 0f)
                    }
                }

                // 已唱且微浮起/强调均已落位快路径：单次 drawText
                posMs >= timeline.rowEndMs + SETTLE_TAIL_MS -> {
                    paint.shader = null
                    paint.clearShadowLayer()
                    paint.color = highlightColor
                    if (segment != null) {
                        canvas.drawText(segment.text, row.left, row.baselineY - maxLiftPx, paint)
                    } else {
                        drawRowGlyphsStatic(canvas, paint, row.glyphs, -maxLiftPx)
                    }
                }

                // 已唱完但仍在 700ms 上浮/长词强调余韵内：无 Shader 单遍逐字
                posMs >= timeline.rowEndMs -> {
                    paint.shader = null
                    paint.clearShadowLayer()
                    paint.color = highlightColor
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        highlightColor = highlightColor,
                        posMs = posMs,
                        maxLiftPx = maxLiftPx,
                        scaleEnabled = scaleEnabled,
                        density = frame.density,
                    )
                }

                // 扫光中：单 Pass 双色 LinearGradient Shader（零 saveLayer）
                else -> {
                    val sweepCenter = timeline.sweepCenter(posMs, rowCursors[rowIdx])
                    val shader = obtainSweepShader(timeline.fadeWidth, highlightColor, baseColor)
                    sweepMatrix.setTranslate(sweepCenter, 0f)
                    shader.setLocalMatrix(sweepMatrix)
                    paint.color = Color.WHITE
                    paint.shader = shader
                    paint.clearShadowLayer()
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        highlightColor = highlightColor,
                        posMs = posMs,
                        maxLiftPx = maxLiftPx,
                        scaleEnabled = scaleEnabled,
                        density = frame.density,
                    )
                    paint.shader = null
                    paint.clearShadowLayer()
                }
            }
        }
    }

    override fun release() {
        cachedSweepShader = null
        cachedFadeWidth = -1f
        cachedHighlightColor = 0
        cachedBaseColor = 0
        cachedCursorsLayoutKey = null
        rowCursors.clear()
    }

    private fun ensureRowCursors(layout: EffectLineLayout, count: Int) {
        if (cachedCursorsLayoutKey !== layout) {
            cachedCursorsLayoutKey = layout
            for (cursor in rowCursors) {
                cursor.reset()
            }
        }
        while (rowCursors.size < count) {
            rowCursors.add(RowSweepCursor())
        }
    }

    private fun obtainSweepShader(
        fadeWidth: Float,
        highlightColor: Int,
        baseColor: Int,
    ): LinearGradient {
        val current = cachedSweepShader
        if (current != null &&
            cachedFadeWidth == fadeWidth &&
            cachedHighlightColor == highlightColor &&
            cachedBaseColor == baseColor
        ) {
            return current
        }
        val half = max(fadeWidth * 0.5f, 0.5f)
        val created = LinearGradient(
            -half,
            0f,
            half,
            0f,
            highlightColor,
            baseColor,
            Shader.TileMode.CLAMP,
        )
        cachedFadeWidth = fadeWidth
        cachedHighlightColor = highlightColor
        cachedBaseColor = baseColor
        cachedSweepShader = created
        return created
    }

    private fun drawRowGlyphsStatic(
        canvas: Canvas,
        paint: TextPaint,
        glyphs: List<EffectGlyph>,
        offsetY: Float,
    ) {
        for (i in glyphs.indices) {
            val glyph = glyphs[i]
            canvas.drawText(glyph.text, glyph.x, glyph.baselineY + offsetY, paint)
        }
    }

    private fun drawRowGlyphs(
        canvas: Canvas,
        paint: TextPaint,
        glyphs: List<EffectGlyph>,
        highlightColor: Int,
        posMs: Long,
        maxLiftPx: Float,
        scaleEnabled: Boolean,
        density: Float,
    ) {
        for (i in glyphs.indices) {
            val glyph = glyphs[i]
            val dur = (glyph.endTimeMs - glyph.startTimeMs).coerceAtLeast(1L)
            val isActive = posMs in glyph.startTimeMs until glyph.endTimeMs
            val isLongEmphasize = dur >= EMPHASIZE_MIN_DURATION_MS && glyph.text.trim().isNotEmpty()
            val y = glyph.baselineY + computeV2GlyphLiftY(posMs, glyph.startTimeMs, maxLiftPx)

            if (isActive && (scaleEnabled || isLongEmphasize)) {
                val phase = (posMs - glyph.startTimeMs).toFloat() / dur.toFloat()
                val arc = sin(phase.toDouble() * PI).toFloat()
                val boost = if (isLongEmphasize) EMPHASIZE_SCALE_BOOST else ACTIVE_WORD_SCALE_BOOST
                val scale = 1f + boost * arc
                val pivotX = glyph.x + glyph.width * 0.5f

                val useGlow = isLongEmphasize && dur >= EMPHASIZE_GLOW_DURATION_MS
                if (useGlow) {
                    val glowAlpha = (arc * 0.55f).coerceIn(0f, 0.55f)
                    paint.setShadowLayer(
                        8f * density,
                        0f,
                        0f,
                        colorWithAlpha(highlightColor, glowAlpha),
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

    private fun currentBaseColor(style: LyricDisplayStyle): Int = Color.argb(
        UNLIT_BASE_ALPHA,
        Color.red(style.normalColorArgb),
        Color.green(style.normalColorArgb),
        Color.blue(style.normalColorArgb),
    )

    private companion object {
        const val MAX_LIFT_DP = 1.5f
        const val ACTIVE_WORD_SCALE_BOOST = 0.12f
        const val EMPHASIZE_SCALE_BOOST = 0.09f
        const val EMPHASIZE_MIN_DURATION_MS = 1000L
        const val EMPHASIZE_GLOW_DURATION_MS = 1200L
        const val SETTLE_TAIL_MS = 750L
        const val UNLIT_BASE_ALPHA = 110
    }
}
