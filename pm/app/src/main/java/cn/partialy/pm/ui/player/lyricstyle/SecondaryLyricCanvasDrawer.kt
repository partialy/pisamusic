package cn.partialy.pm.ui.player.lyricstyle

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.text.TextPaint
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.LyricDisplayStyle
import kotlin.math.max
import kotlin.math.roundToInt

internal data class SecondaryPalette(
    val baseColor: Int,
    val highlightColors: IntArray,
)

/**
 * 副歌词（翻译 / 音译）Canvas 绘制辅助：
 * 字号比主词小 1sp（下限 11sp）、宽松垂直间距、跟随主词进度的平滑裁剪染色。
 */
internal object SecondaryLyricCanvasDrawer {

    fun secondaryTextSizePx(mainTextSizePx: Float, scaledDensity: Float): Float =
        (mainTextSizePx - scaledDensity).coerceAtLeast(11f * scaledDensity)

    fun secondaryGapPx(mainTextSizePx: Float, density: Float): Float =
        max(8f * density, mainTextSizePx * 0.36f)

    fun computeMainLineProgress(
        line: LyricLine,
        lineEndMs: Long,
        positionMs: Long,
        wordMode: Boolean,
    ): Float {
        if (wordMode && line.words.size > 1) {
            var totalWeight = 0f
            var sungWeight = 0f
            for (word in line.words) {
                val weight = word.word.length.coerceAtLeast(1).toFloat()
                totalWeight += weight
                val start = word.startTime
                val end = word.endTime.coerceAtLeast(start)
                when {
                    positionMs >= end -> sungWeight += weight
                    positionMs > start -> {
                        val dur = (end - start).coerceAtLeast(1L)
                        sungWeight += weight * ((positionMs - start).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    }
                }
            }
            return if (totalWeight > 0f) (sungWeight / totalWeight).coerceIn(0f, 1f) else 0f
        }
        val dur = (lineEndMs - line.startTime).coerceAtLeast(1L)
        return ((positionMs - line.startTime).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    }

    fun resolvePalette(
        style: LyricDisplayStyle,
        effectConfig: LyricEffectConfig,
    ): SecondaryPalette {
        val defaultBase = Color.argb(
            255,
            Color.red(style.normalColorArgb),
            Color.green(style.normalColorArgb),
            Color.blue(style.normalColorArgb),
        )
        return when (effectConfig.styleId) {
            LyricEffectStyleId.DEFAULT, LyricEffectStyleId.ACCOMPANIST ->
                SecondaryPalette(defaultBase, intArrayOf(style.currentColorArgb))
            LyricEffectStyleId.TYPEWRITER -> SecondaryPalette(
                colorWithAlpha(effectConfig.typewriter.textColorArgb, 0.45f),
                intArrayOf(effectConfig.typewriter.textColorArgb),
            )
            LyricEffectStyleId.INK -> SecondaryPalette(
                effectConfig.ink.unlitColorArgb,
                intArrayOf(effectConfig.ink.highlightStartColorArgb, effectConfig.ink.highlightTipColorArgb),
            )
            LyricEffectStyleId.BOUNCE -> SecondaryPalette(
                effectConfig.bounce.unlitColorArgb,
                intArrayOf(effectConfig.bounce.sungColorArgb),
            )
            LyricEffectStyleId.SPOTLIGHT -> SecondaryPalette(
                effectConfig.spotlight.unlitColorArgb,
                intArrayOf(effectConfig.spotlight.sungColorArgb),
            )
            LyricEffectStyleId.NEON -> SecondaryPalette(
                effectConfig.neon.unlitColorArgb,
                intArrayOf(
                    effectConfig.neon.colorStartArgb,
                    effectConfig.neon.colorMidArgb,
                    effectConfig.neon.colorEndArgb,
                ),
            )
            LyricEffectStyleId.OCEAN -> SecondaryPalette(
                effectConfig.ocean.unlitColorArgb,
                intArrayOf(effectConfig.ocean.sungColorArgb),
            )
        }
    }

    fun resolveNormalUnlitColor(
        style: LyricDisplayStyle,
        effectConfig: LyricEffectConfig,
    ): Int = when (effectConfig.styleId) {
        LyricEffectStyleId.DEFAULT, LyricEffectStyleId.ACCOMPANIST -> style.resolvedNormalColor()
        LyricEffectStyleId.TYPEWRITER -> applyInactiveAlpha(effectConfig.typewriter.textColorArgb, style.inactiveOpacityPercent)
        LyricEffectStyleId.INK -> applyInactiveAlpha(effectConfig.ink.unlitColorArgb, style.inactiveOpacityPercent)
        LyricEffectStyleId.BOUNCE -> applyInactiveAlpha(effectConfig.bounce.unlitColorArgb, style.inactiveOpacityPercent)
        LyricEffectStyleId.SPOTLIGHT -> applyInactiveAlpha(effectConfig.spotlight.unlitColorArgb, style.inactiveOpacityPercent)
        LyricEffectStyleId.NEON -> applyInactiveAlpha(effectConfig.neon.unlitColorArgb, style.inactiveOpacityPercent)
        LyricEffectStyleId.OCEAN -> applyInactiveAlpha(effectConfig.ocean.unlitColorArgb, style.inactiveOpacityPercent)
    }

    private fun applyInactiveAlpha(color: Int, inactivePercent: Int): Int {
        val baseA = Color.alpha(color)
        val targetA = (baseA * (inactivePercent / 100f)).roundToInt().coerceIn(0, 255)
        return Color.argb(targetA, Color.red(color), Color.green(color), Color.blue(color))
    }

    fun drawSecondarySegments(
        canvas: Canvas,
        paint: TextPaint,
        layoutEngine: KaraokeLyricLayoutEngine,
        segments: List<WrappedSegment>,
        topBaseline: Float,
        lineHeight: Float,
        maxTextWidth: Int,
        viewWidth: Int,
        viewHeight: Int,
        paddingLeft: Int,
        paddingRight: Int,
        alignment: LyricAlignment,
        palette: SecondaryPalette,
        progress: Float,
        showProgress: Boolean,
    ) {
        if (segments.isEmpty()) return
        val widths = FloatArray(segments.size) { idx -> paint.measureText(segments[idx].text) }
        val totalWidth = widths.sum()
        val targetSungWidth = if (showProgress) totalWidth * progress.coerceIn(0f, 1f) else 0f
        var consumedWidth = 0f

        paint.clearShadowLayer()
        paint.shader = null

        segments.forEachIndexed { index, segment ->
            val segWidth = widths[index]
            val segBaseline = topBaseline + index * lineHeight
            val x = layoutEngine.lineX(
                paint = paint,
                text = segment.text,
                maxTextWidth = maxTextWidth,
                viewWidth = viewWidth,
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                alignment = alignment,
            )

            paint.shader = null
            paint.color = palette.baseColor
            canvas.drawText(segment.text, x, segBaseline, paint)

            val segSung = (targetSungWidth - consumedWidth).coerceIn(0f, segWidth)
            if (showProgress && segSung > 0.5f) {
                canvas.save()
                canvas.clipRect(x, 0f, x + segSung, viewHeight.toFloat())
                if (palette.highlightColors.size >= 2 && segWidth > 1f) {
                    paint.color = Color.WHITE
                    paint.shader = LinearGradient(
                        x,
                        0f,
                        x + segWidth,
                        0f,
                        palette.highlightColors,
                        null,
                        Shader.TileMode.CLAMP,
                    )
                } else {
                    paint.shader = null
                    paint.color = palette.highlightColors.firstOrNull() ?: palette.baseColor
                }
                canvas.drawText(segment.text, x, segBaseline, paint)
                paint.shader = null
                canvas.restore()
            }
            consumedWidth += segWidth
        }
    }
}
