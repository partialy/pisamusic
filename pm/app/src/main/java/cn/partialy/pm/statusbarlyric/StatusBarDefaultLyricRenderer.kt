package cn.partialy.pm.statusbarlyric

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.text.TextPaint
import cn.partialy.pm.ui.player.lyricstyle.*

/** 颜色直接使用原 ARGB；渐变遮罩仅合成可见视口。 */
internal class StatusBarDefaultLyricRenderer {
    private val clip = Rect()
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private var gradient: LinearGradient? = null
    private var fadeWidth = -1f
    private val matrix = Matrix()
    private var cursor = RowSweepCursor()
    private var lastLayout: EffectLineLayout? = null
    private var paletteShader: LinearGradient? = null
    private var paletteKey: Pair<Float, List<Int>>? = null

    fun draw(canvas: Canvas, layout: EffectLineLayout, paint: TextPaint, positionMs: Long,
        lineProgress: Float, wordMode: Boolean, sung: Int, unsung: Int, density: Float,
        animate: Boolean, typewriter: Boolean = false, staticPalette: List<Int> = emptyList()) {
        val row = layout.rows.firstOrNull() ?: return
        if (lastLayout !== layout) {
            lastLayout = layout
            cursor.reset()
        }
        val timeline = row.sweepTimeline
        val width = layout.totalLogicalWidth
        val focus = if (wordMode && !timeline.isEmpty) timeline.sweepCenter(positionMs, cursor)
            else width * lineProgress.coerceIn(0f, 1f)
        val fade = if (wordMode && !timeline.isEmpty) timeline.fadeWidth.coerceAtLeast(1f)
            else paint.measureText("M").coerceAtLeast(1f)
        val complete = if (wordMode && !timeline.isEmpty) positionMs >= timeline.rowEndMs else lineProgress >= 1f
        val before = if (wordMode && !timeline.isEmpty) positionMs <= timeline.rowStartMs else lineProgress <= 0f
        paint.shader = null
        paint.clearShadowLayer()
        fun drawGlyphs(color: Int, lit: Boolean = false) {
            val usePalette = lit && !animate && staticPalette.size >= 2 && width > 0f
            if (usePalette) {
                val key = width to staticPalette
                if (paletteKey != key) {
                    paletteKey = key
                    paletteShader = LinearGradient(0f, 0f, width, 0f, staticPalette.toIntArray(), null, Shader.TileMode.CLAMP)
                }
                paint.color = Color.WHITE
                paint.shader = paletteShader
            } else {
                paint.color = color
                paint.shader = null
            }
            if (animate && wordMode) {
                for (glyph in row.glyphs) {
                    val y = glyph.baselineY + computeV2GlyphLiftY(positionMs, glyph.startTimeMs, density * 1.5f)
                    canvas.drawText(glyph.text, glyph.x, y, paint)
                }
            } else {
                canvas.drawText(layout.segments.first().text, row.left, row.baselineY, paint)
            }
            paint.shader = null
        }
        if (!typewriter) drawGlyphs(unsung)
        if (before) return
        if (complete) {
            drawGlyphs(sung, lit = true)
            return
        }
        if (!canvas.getClipBounds(clip) || clip.isEmpty) return
        val save = canvas.saveLayer(clip.left.toFloat(), clip.top.toFloat(), clip.right.toFloat(), clip.bottom.toFloat(), null)
        drawGlyphs(sung, lit = true)
        if (gradient == null || fadeWidth != fade) {
            fadeWidth = fade
            gradient = LinearGradient(-fade / 2f, 0f, fade / 2f, 0f, -1, 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
        matrix.setTranslate(focus, 0f)
        gradient?.setLocalMatrix(matrix)
        maskPaint.shader = gradient
        canvas.drawRect(clip.left.toFloat(), clip.top.toFloat(), clip.right.toFloat(), clip.bottom.toFloat(), maskPaint)
        canvas.restoreToCount(save)
        maskPaint.shader = null
    }

    fun release() {
        gradient = null
        paletteShader = null
        paletteKey = null
        maskPaint.shader = null
        lastLayout = null
        cursor.reset()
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
