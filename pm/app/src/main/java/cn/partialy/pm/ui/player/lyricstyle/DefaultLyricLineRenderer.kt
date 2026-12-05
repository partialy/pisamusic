package cn.partialy.pm.ui.player.lyricstyle

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.text.TextPaint
import cn.partialy.pm.ui.player.LyricDisplayStyle
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * 默认经典歌词渲染器：
 * 移植 Accompanist v2 整行软边渐变遮罩推进（局部 saveLayer + DST_IN）与 700ms 轻盈微浮起，
 * 同时兼容用户可选的逐字正弦放大效果。
 */
internal class DefaultLyricLineRenderer(
    private val layoutEngine: KaraokeLyricLayoutEngine,
) : LyricEffectRenderer {

    private val layerPaint = Paint()
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val maskMatrix = Matrix()

    private var cachedMaskFadeWidth = -1f
    private var cachedMaskShader: LinearGradient? = null
    private var cachedCursorsLayoutKey: EffectLineLayout? = null
    private val rowCursors = ArrayList<RowSweepCursor>(4)

    override fun drawCurrentLine(canvas: Canvas, frame: LyricEffectRenderFrame) {
        val paint = frame.paint
        val style = frame.displayStyle
        val baseColor = currentBaseColor(style)
        val segments = frame.layout.segments
        if (segments.isEmpty()) return

        if (!frame.showProgress || !frame.wordMode || !frame.line.hasWordTiming) {
            val color = if (frame.showProgress) style.currentColorArgb else baseColor
            paint.color = color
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
            if (timeline.isEmpty) {
                val segment = segments.getOrNull(rowIdx) ?: continue
                paint.color = baseColor
                canvas.drawText(segment.text, row.left, row.baselineY, paint)
                continue
            }

            when {
                posMs <= timeline.rowStartMs -> {
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        color = baseColor,
                        posMs = posMs,
                        maxLiftPx = maxLiftPx,
                        scaleEnabled = false,
                    )
                }

                posMs >= timeline.rowEndMs -> {
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        color = style.currentColorArgb,
                        posMs = posMs,
                        maxLiftPx = maxLiftPx,
                        scaleEnabled = scaleEnabled,
                    )
                }

                else -> {
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        color = baseColor,
                        posMs = posMs,
                        maxLiftPx = maxLiftPx,
                        scaleEnabled = scaleEnabled,
                    )

                    val textSize = paint.textSize
                    val padX = max(timeline.fadeWidth * 0.5f, textSize)
                    val layerLeft = timeline.rowLeft - padX
                    val layerRight = timeline.rowRight + padX
                    val layerTop = row.baselineY + paint.ascent() - textSize * 0.6f
                    val layerBottom = row.baselineY + paint.descent() + textSize * 0.4f

                    val saveCount = canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, layerPaint)
                    drawRowGlyphs(
                        canvas = canvas,
                        paint = paint,
                        glyphs = row.glyphs,
                        color = style.currentColorArgb,
                        posMs = posMs,
                        maxLiftPx = maxLiftPx,
                        scaleEnabled = scaleEnabled,
                    )

                    val sweepCenter = timeline.sweepCenter(posMs, rowCursors[rowIdx])
                    val shader = obtainMaskShader(timeline.fadeWidth)
                    maskMatrix.setTranslate(sweepCenter, 0f)
                    shader.setLocalMatrix(maskMatrix)
                    maskPaint.shader = shader
                    canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, maskPaint)
                    canvas.restoreToCount(saveCount)
                }
            }
        }
    }

    override fun release() {
        cachedMaskShader = null
        cachedMaskFadeWidth = -1f
        cachedCursorsLayoutKey = null
        rowCursors.clear()
        maskPaint.shader = null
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

    private fun obtainMaskShader(fadeWidth: Float): LinearGradient {
        val current = cachedMaskShader
        if (current != null && cachedMaskFadeWidth == fadeWidth) {
            return current
        }
        val half = max(fadeWidth * 0.5f, 0.5f)
        val created = LinearGradient(
            -half,
            0f,
            half,
            0f,
            0xFFFFFFFF.toInt(),
            0x00FFFFFF,
            Shader.TileMode.CLAMP,
        )
        cachedMaskFadeWidth = fadeWidth
        cachedMaskShader = created
        return created
    }

    private fun drawRowGlyphs(
        canvas: Canvas,
        paint: TextPaint,
        glyphs: List<EffectGlyph>,
        color: Int,
        posMs: Long,
        maxLiftPx: Float,
        scaleEnabled: Boolean,
    ) {
        paint.color = color
        for (i in glyphs.indices) {
            val glyph = glyphs[i]
            val y = glyph.baselineY + computeV2GlyphLiftY(posMs, glyph.startTimeMs, maxLiftPx)
            if (scaleEnabled && posMs in glyph.startTimeMs until glyph.endTimeMs) {
                val dur = (glyph.endTimeMs - glyph.startTimeMs).coerceAtLeast(1L)
                val phase = (posMs - glyph.startTimeMs).toFloat() / dur.toFloat()
                val scale = 1f + ACTIVE_WORD_SCALE_BOOST * sin(phase.toDouble() * PI).toFloat()
                val pivotX = glyph.x + glyph.width * 0.5f
                canvas.save()
                canvas.translate(pivotX, y)
                canvas.scale(scale, scale)
                canvas.translate(-pivotX, -y)
                canvas.drawText(glyph.text, glyph.x, y, paint)
                canvas.restore()
            } else {
                canvas.drawText(glyph.text, glyph.x, y, paint)
            }
        }
    }

    private fun currentBaseColor(style: LyricDisplayStyle): Int = Color.argb(
        255,
        Color.red(style.normalColorArgb),
        Color.green(style.normalColorArgb),
        Color.blue(style.normalColorArgb),
    )

    private companion object {
        const val MAX_LIFT_DP = 1.5f
        const val ACTIVE_WORD_SCALE_BOOST = 0.12f
    }
}
