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
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.LyricDisplayStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class SecondaryPalette(
    val baseColor: Int,
    val highlightColors: IntArray,
)

/**
 * 副歌词（翻译 / 音译）跨折行连续扫光中心计算：
 * 首尾各自延展半个软边宽度，确保首帧不提前亮起、末帧不在行尾留暗角。
 */
internal fun computeSecondarySweepCenter(
    progress: Float,
    totalWidth: Float,
    fadeWidth: Float,
): Float {
    val p = progress.coerceIn(0f, 1f)
    val safeW = totalWidth.coerceAtLeast(0f)
    val safeFade = fadeWidth.coerceAtLeast(1f)
    val halfFade = safeFade * 0.5f
    if (p <= 0f) return -halfFade
    if (p >= 1f) return safeW + halfFade
    return -halfFade + (safeW + safeFade) * p
}

/**
 * 副歌词（翻译 / 音译）Canvas 绘制辅助：
 * - 默认样式采用 Accompanist V2 同款整行软边渐变遮罩（DST_IN）+ 1dp 细腻微浮起；
 * - 6 款内置特效分别实现与各自风格一致的推进动画；
 * - 预排版单槽位缓存 + 复用 Shader/Paint，零每帧 BreakIterator / Gradient 分配。
 */
internal object SecondaryLyricCanvasDrawer {

    private data class LayoutCacheKey(
        val segments: List<WrappedSegment>,
        val textSizeBits: Int,
        val bold: Boolean,
        val maxTextWidth: Int,
        val viewWidth: Int,
        val paddingLeft: Int,
        val paddingRight: Int,
        val alignment: LyricAlignment,
        val topBaselineBits: Int,
        val lineHeightBits: Int,
    )

    private class CachedSecondaryLayout(
        val rowXs: FloatArray,
        val rowWidths: FloatArray,
        val rowBaselines: FloatArray,
        val rowStartGlyphIndices: IntArray,
        val rowEndGlyphIndices: IntArray,
        val glyphTexts: Array<String>,
        val glyphXs: FloatArray,
        val glyphWidths: FloatArray,
        val glyphBaselines: FloatArray,
        val glyphLogicalXs: FloatArray,
        val totalWidth: Float,
        val fadeWidth: Float,
    ) {
        val rowCount: Int get() = rowXs.size
        val glyphCount: Int get() = glyphTexts.size
    }

    private val layerPaint = Paint()
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val maskMatrix = Matrix()
    private val inkMatrix = Matrix()
    private val neonMatrix = Matrix()
    private val tipMatrix = Matrix()

    private var cachedLayoutKey: LayoutCacheKey? = null
    private var cachedLayout: CachedSecondaryLayout? = null

    private var cachedMaskFade = -1f
    private var cachedMaskShader: LinearGradient? = null

    private var cachedInkShader: LinearGradient? = null
    private var cachedInkC1 = 0
    private var cachedInkC2 = 0
    private var cachedInkC3 = 0

    private var cachedNeonShader: LinearGradient? = null
    private var cachedNeonC1 = 0
    private var cachedNeonC2 = 0
    private var cachedNeonC3 = 0

    private val neonTipShader: LinearGradient = LinearGradient(
        0f,
        0f,
        1f,
        0f,
        intArrayOf(0x00FFFFFF, 0xEBFFFFFF.toInt()),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP,
    )

    fun clearCache() {
        cachedLayoutKey = null
        cachedLayout = null
        cachedMaskFade = -1f
        cachedMaskShader = null
        cachedInkShader = null
        cachedNeonShader = null
        maskPaint.shader = null
    }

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
        effectConfig: LyricEffectConfig = LyricEffectConfig.DEFAULT,
        elapsedMs: Long = 0L,
        density: Float = 1f,
        wordMode: Boolean = true,
    ) {
        if (segments.isEmpty()) return
        paint.clearShadowLayer()
        paint.shader = null

        val layout = obtainLayout(
            paint = paint,
            layoutEngine = layoutEngine,
            segments = segments,
            topBaseline = topBaseline,
            lineHeight = lineHeight,
            maxTextWidth = maxTextWidth,
            viewWidth = viewWidth,
            paddingLeft = paddingLeft,
            paddingRight = paddingRight,
            alignment = alignment,
        )

        if (!showProgress) {
            drawStaticBase(canvas, paint, segments, layout, palette.baseColor)
            return
        }

        when (effectConfig.styleId) {
            // 默认样式对齐 Yixi 方案 A：纯透明度整段绘制，零 saveLayer、零逐字重绘
            LyricEffectStyleId.DEFAULT, LyricEffectStyleId.ACCOMPANIST -> {
                val highlightColor = palette.highlightColors.firstOrNull() ?: palette.baseColor
                drawStaticBase(canvas, paint, segments, layout, colorWithAlpha(highlightColor, 0.88f))
            }
            LyricEffectStyleId.TYPEWRITER ->
                drawTypewriter(canvas, paint, layout, effectConfig.typewriter, progress, elapsedMs, density, wordMode)
            LyricEffectStyleId.INK ->
                drawInkFlow(canvas, paint, segments, layout, effectConfig.ink, progress, elapsedMs, density, wordMode)
            LyricEffectStyleId.BOUNCE ->
                drawBounce(canvas, paint, layout, effectConfig.bounce, progress, elapsedMs, density, wordMode)
            LyricEffectStyleId.SPOTLIGHT ->
                drawSpotlight(canvas, paint, layout, effectConfig.spotlight, progress, elapsedMs, density)
            LyricEffectStyleId.NEON ->
                drawNeonFlow(canvas, paint, segments, layout, effectConfig.neon, progress, elapsedMs, density, wordMode)
            LyricEffectStyleId.OCEAN ->
                drawOceanWave(canvas, paint, layout, effectConfig.ocean, progress, elapsedMs, density, wordMode)
        }
        paint.shader = null
        paint.clearShadowLayer()
    }

    private fun drawStaticBase(
        canvas: Canvas,
        paint: TextPaint,
        segments: List<WrappedSegment>,
        layout: CachedSecondaryLayout,
        color: Int,
    ) {
        paint.color = color
        for (i in segments.indices) {
            canvas.drawText(segments[i].text, layout.rowXs[i], layout.rowBaselines[i], paint)
        }
    }

    private fun drawV2SoftSweep(
        canvas: Canvas,
        paint: TextPaint,
        segments: List<WrappedSegment>,
        layout: CachedSecondaryLayout,
        palette: SecondaryPalette,
        progress: Float,
        density: Float,
    ) {
        val highlightColor = palette.highlightColors.firstOrNull() ?: palette.baseColor
        val globalScanX = computeSecondarySweepCenter(progress, layout.totalWidth, layout.fadeWidth)
        val halfFade = layout.fadeWidth * 0.5f
        val maxLiftPx = 1.0f * density
        val liftSpan = max(layout.fadeWidth * 1.4f, 16f * density)

        var consumed = 0f
        for (rowIdx in segments.indices) {
            val rowW = layout.rowWidths[rowIdx]
            val rowX = layout.rowXs[rowIdx]
            val localScanX = globalScanX - consumed

            when {
                localScanX <= -halfFade -> {
                    drawV2RowGlyphs(canvas, paint, layout, rowIdx, palette.baseColor, globalScanX, liftSpan, maxLiftPx)
                }
                localScanX >= rowW + halfFade -> {
                    drawV2RowGlyphs(canvas, paint, layout, rowIdx, highlightColor, globalScanX, liftSpan, maxLiftPx)
                }
                else -> {
                    drawV2RowGlyphs(canvas, paint, layout, rowIdx, palette.baseColor, globalScanX, liftSpan, maxLiftPx)

                    val textSize = paint.textSize
                    val padX = max(halfFade, textSize * 0.5f)
                    val layerLeft = rowX - padX
                    val layerRight = rowX + rowW + padX
                    val layerTop = layout.rowBaselines[rowIdx] + paint.ascent() - textSize * 0.5f
                    val layerBottom = layout.rowBaselines[rowIdx] + paint.descent() + textSize * 0.35f

                    val saveCount = canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, layerPaint)
                    drawV2RowGlyphs(canvas, paint, layout, rowIdx, highlightColor, globalScanX, liftSpan, maxLiftPx)
                    val shader = obtainMaskShader(layout.fadeWidth)
                    maskMatrix.setTranslate(rowX + localScanX, 0f)
                    shader.setLocalMatrix(maskMatrix)
                    maskPaint.shader = shader
                    canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, maskPaint)
                    canvas.restoreToCount(saveCount)
                }
            }
            consumed += rowW
        }
    }

    private fun drawV2RowGlyphs(
        canvas: Canvas,
        paint: TextPaint,
        layout: CachedSecondaryLayout,
        rowIdx: Int,
        color: Int,
        globalScanX: Float,
        liftSpan: Float,
        maxLiftPx: Float,
    ) {
        paint.color = color
        val start = layout.rowStartGlyphIndices[rowIdx]
        val end = layout.rowEndGlyphIndices[rowIdx]
        for (g in start until end) {
            val passed = ((globalScanX - layout.glyphLogicalXs[g]) / liftSpan).coerceIn(0f, 1f)
            val rem = 1f - passed
            val liftY = -maxLiftPx * (1f - rem * rem)
            canvas.drawText(layout.glyphTexts[g], layout.glyphXs[g], layout.glyphBaselines[g] + liftY, paint)
        }
    }

    private fun drawTypewriter(
        canvas: Canvas,
        paint: TextPaint,
        layout: CachedSecondaryLayout,
        style: TypewriterEffectConfig,
        progress: Float,
        elapsedMs: Long,
        density: Float,
        wordMode: Boolean,
    ) {
        val count = layout.glyphCount
        if (count == 0) return
        val revealMs = style.lineRevealDurationMs.coerceAtLeast(100).toFloat()
        val effective = if (wordMode) progress.coerceIn(0f, 1f) else clampProgress(elapsedMs / revealMs)
        val cursorPos = effective * count
        val latestIndex = floor(cursorPos).toInt().coerceIn(-1, count - 1)
        val midHeight = paint.textSize * 0.35f
        val popOffsetPx = 3f * density

        for (i in 0..latestIndex) {
            val pop = easeOutCubic((cursorPos - i).coerceIn(0f, 1f))
            val active = if (i == latestIndex) (1f - pop * 0.5f).coerceIn(0f, 1f) else 0f
            val scale = 0.90f + 0.10f * pop
            val offsetY = (1f - pop) * popOffsetPx
            val gx = layout.glyphXs[i]
            val gw = layout.glyphWidths[i]
            val gy = layout.glyphBaselines[i]

            canvas.save()
            canvas.translate(gx + gw * 0.5f, gy - midHeight + offsetY)
            canvas.scale(scale, scale)
            val baseWithPop = colorWithAlpha(style.textColorArgb, pop)
            val glowWithPop = colorWithAlpha(style.latestGlowColorArgb, pop)
            drawHighlightLayers(
                canvas = canvas,
                paint = paint,
                text = layout.glyphTexts[i],
                x = -gw * 0.5f,
                baselineY = midHeight,
                baseColor = baseWithPop,
                sungColor = baseWithPop,
                activeColor = glowWithPop,
                sung = 1f,
                active = active,
                glowColor = style.latestGlowColorArgb,
                glowRadiusPx = 7f * density,
            )
            canvas.restore()
        }

        val cursorFade = if (effective >= 1f) {
            1f - smoothProgress((elapsedMs - revealMs) / 160f)
        } else {
            1f
        }
        if (style.showCursor && cursorFade > 0.01f && latestIndex >= 0) {
            val anchorX = layout.glyphXs[latestIndex] + layout.glyphWidths[latestIndex] + 2.5f * density
            val anchorY = layout.glyphBaselines[latestIndex]
            val cursorH = (paint.textSize * 0.84f).coerceAtLeast(10f * density)
            val cursorW = 1.8f * density
            val blink = 0.25f + 0.75f * (0.5f + 0.5f * cos(elapsedMs / 750.0 * PI * 2.0).toFloat())
            val alpha = (cursorFade * blink).coerceIn(0f, 1f)
            val top = anchorY - cursorH * 0.84f
            cursorPaint.color = colorWithAlpha(style.latestGlowColorArgb, alpha)
            cursorPaint.setShadowLayer(6f * density, 0f, 0f, colorWithAlpha(style.latestGlowColorArgb, alpha))
            canvas.drawRoundRect(anchorX, top, anchorX + cursorW, top + cursorH, cursorW * 0.5f, cursorW * 0.5f, cursorPaint)
            cursorPaint.clearShadowLayer()
        }
    }

    private fun drawInkFlow(
        canvas: Canvas,
        paint: TextPaint,
        segments: List<WrappedSegment>,
        layout: CachedSecondaryLayout,
        style: InkEffectConfig,
        progress: Float,
        elapsedMs: Long,
        density: Float,
        wordMode: Boolean,
    ) {
        val featherPx = (style.featherWidthDp * 0.85f * density).coerceAtLeast(4f)
        val liftPx = style.liftOffsetDp * 0.65f * density
        val totalW = layout.totalWidth
        val effective = if (wordMode) {
            progress.coerceIn(0f, 1f)
        } else {
            clampProgress(elapsedMs / style.lineSweepDurationMs.coerceAtLeast(150).toFloat())
        }
        val scanX = -featherPx + (totalW + featherPx * 2f) * effective
        val shader = obtainInkShader(style.highlightStartColorArgb, style.highlightTipColorArgb, style.unlitColorArgb)
        val gradientSpan = (featherPx * 2f).coerceAtLeast(1f)

        paint.clearShadowLayer()
        paint.color = Color.WHITE
        paint.shader = shader

        var consumed = 0f
        for (rowIdx in segments.indices) {
            val rowW = layout.rowWidths[rowIdx]
            val rowX = layout.rowXs[rowIdx]
            val localScanX = scanX - consumed
            inkMatrix.reset()
            inkMatrix.setScale(gradientSpan, 1f)
            inkMatrix.postTranslate(rowX + localScanX - featherPx, 0f)
            shader.setLocalMatrix(inkMatrix)

            val rowLift = if (liftPx > 0f && localScanX > 0f && localScanX < rowW) {
                val rowP = (localScanX / max(1f, rowW)).coerceIn(0f, 1f)
                -liftPx * sin(PI * rowP).toFloat()
            } else {
                0f
            }
            canvas.drawText(segments[rowIdx].text, rowX, layout.rowBaselines[rowIdx] + rowLift, paint)
            consumed += rowW
        }
        paint.shader = null
    }

    private fun drawBounce(
        canvas: Canvas,
        paint: TextPaint,
        layout: CachedSecondaryLayout,
        style: BounceEffectConfig,
        progress: Float,
        elapsedMs: Long,
        density: Float,
        wordMode: Boolean,
    ) {
        val count = layout.glyphCount
        if (count == 0) return
        val jumpPx = style.jumpHeightDp * 0.55f * density
        val midHeight = paint.textSize * 0.35f
        val glowRadius = 8f * density
        val activePos = progress.coerceIn(0f, 1f) * count

        for (i in 0 until count) {
            var offsetY = 0f
            var scale = 1f
            var sung = 1f
            var active = 0f
            if (wordMode) {
                val p = (activePos - i).coerceIn(0f, 1f)
                sung = smoothProgress(p)
                if (p > 0f && p < 1f) {
                    val arc = sin(PI * p).toFloat()
                    offsetY = -jumpPx * arc
                    scale = 1f + (style.jumpScale - 1f) * 0.55f * arc
                    active = arc * arc
                }
            } else {
                val local = elapsedMs - i * 28L
                if (local > 0L && local < 400L) {
                    val arc = sin(PI * (local / 400.0)).toFloat()
                    offsetY = -jumpPx * 0.8f * arc
                    scale = 1f + (style.jumpScale - 1f) * 0.45f * arc
                    active = arc * arc
                }
            }

            val gx = layout.glyphXs[i]
            val gw = layout.glyphWidths[i]
            canvas.save()
            canvas.translate(gx + gw * 0.5f, layout.glyphBaselines[i] - midHeight + offsetY)
            if (scale != 1f) canvas.scale(scale, scale)
            drawHighlightLayers(
                canvas = canvas,
                paint = paint,
                text = layout.glyphTexts[i],
                x = -gw * 0.5f,
                baselineY = midHeight,
                baseColor = style.unlitColorArgb,
                sungColor = style.sungColorArgb,
                activeColor = style.activeColorArgb,
                sung = sung,
                active = active,
                glowColor = style.activeColorArgb,
                glowRadiusPx = glowRadius,
            )
            canvas.restore()
        }
    }

    private fun drawSpotlight(
        canvas: Canvas,
        paint: TextPaint,
        layout: CachedSecondaryLayout,
        style: SpotlightEffectConfig,
        progress: Float,
        elapsedMs: Long,
        density: Float,
    ) {
        val count = layout.glyphCount
        if (count == 0) return
        val focusIn = smoothProgress(elapsedMs / 340f)
        if (focusIn <= 0.02f) return
        val midHeight = paint.textSize * 0.35f
        val glowRadius = 10f * density
        val beamPos = progress.coerceIn(0f, 1f) * count

        for (i in 0 until count) {
            val local = (beamPos - i).coerceIn(0f, 1f)
            val sung = smoothProgress(local)
            val dist = abs(i + 0.5f - beamPos)
            val active = if (dist < 1.5f) 0.5f * (1f + cos(PI * dist / 1.5).toFloat()) else 0f
            val scale = 1f + (style.activeScale - 1f) * 0.55f * active
            val alphaFactor = focusIn * (1f - sung * (1f - active) * 0.08f)
            val gx = layout.glyphXs[i]
            val gw = layout.glyphWidths[i]

            canvas.save()
            canvas.translate(gx + gw * 0.5f, layout.glyphBaselines[i] - midHeight)
            if (scale != 1f) canvas.scale(scale, scale)
            drawHighlightLayers(
                canvas = canvas,
                paint = paint,
                text = layout.glyphTexts[i],
                x = -gw * 0.5f,
                baselineY = midHeight,
                baseColor = colorWithAlpha(style.unlitColorArgb, alphaFactor),
                sungColor = colorWithAlpha(style.sungColorArgb, alphaFactor),
                activeColor = colorWithAlpha(style.activeColorArgb, alphaFactor),
                sung = sung,
                active = active,
                glowColor = style.glowColorArgb,
                glowRadiusPx = glowRadius,
            )
            canvas.restore()
        }
    }

    private fun drawNeonFlow(
        canvas: Canvas,
        paint: TextPaint,
        segments: List<WrappedSegment>,
        layout: CachedSecondaryLayout,
        style: NeonEffectConfig,
        progress: Float,
        elapsedMs: Long,
        density: Float,
        wordMode: Boolean,
    ) {
        drawStaticBase(canvas, paint, segments, layout, style.unlitColorArgb)

        val revealMs = style.lineRevealDurationMs.coerceAtLeast(120).toFloat()
        val lineP = clampProgress(elapsedMs / revealMs)
        val effective = if (wordMode) progress.coerceIn(0f, 1f) else lineP
        if (effective <= 0.005f) return

        val totalW = layout.totalWidth
        val globalScanX = computeSecondarySweepCenter(effective, totalW, layout.fadeWidth)
        val halfFade = layout.fadeWidth * 0.5f
        val flowShift = if (wordMode || lineP >= 1f) {
            elapsedMs * 0.07f * style.flowSpeed * density
        } else {
            0f
        }
        val flowShader = obtainNeonShader(style.colorStartArgb, style.colorMidArgb, style.colorEndArgb)
        val cycleW = max(140f * density, totalW)
        val modShift = ((flowShift % cycleW) + cycleW) % cycleW
        val tipSpanPx = 15f * density
        val glowRadius = 7f * density

        var consumed = 0f
        for (rowIdx in segments.indices) {
            val rowW = layout.rowWidths[rowIdx]
            val rowX = layout.rowXs[rowIdx]
            val rowY = layout.rowBaselines[rowIdx]
            val localScanX = globalScanX - consumed
            if (localScanX <= -halfFade) {
                consumed += rowW
                continue
            }

            val gradStart = (rowX - consumed) - modShift
            neonMatrix.reset()
            neonMatrix.setScale(cycleW * 2f, 1f)
            neonMatrix.postTranslate(gradStart, 0f)
            flowShader.setLocalMatrix(neonMatrix)

            val needMask = localScanX < rowW + halfFade
            val textSize = paint.textSize
            val padX = max(halfFade, textSize * 0.5f)
            val layerLeft = rowX - padX
            val layerRight = rowX + rowW + padX
            val layerTop = rowY + paint.ascent() - textSize * 0.5f
            val layerBottom = rowY + paint.descent() + textSize * 0.35f
            val saveCount = if (needMask) {
                canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, layerPaint)
            } else {
                -1
            }

            paint.color = Color.WHITE
            paint.shader = flowShader
            paint.setShadowLayer(glowRadius, 0f, 0f, colorWithAlpha(style.colorMidArgb, 0.52f))
            canvas.drawText(segments[rowIdx].text, rowX, rowY, paint)
            paint.clearShadowLayer()

            if (effective < 0.995f && localScanX >= 0f && localScanX <= rowW) {
                val tipX = rowX + localScanX
                tipMatrix.reset()
                tipMatrix.setScale(tipSpanPx, 1f)
                tipMatrix.postTranslate(tipX - tipSpanPx + 2f * density, 0f)
                neonTipShader.setLocalMatrix(tipMatrix)
                paint.shader = neonTipShader
                canvas.drawText(segments[rowIdx].text, rowX, rowY, paint)
            }
            paint.shader = null

            if (needMask) {
                val maskShader = obtainMaskShader(layout.fadeWidth)
                maskMatrix.setTranslate(rowX + localScanX, 0f)
                maskShader.setLocalMatrix(maskMatrix)
                maskPaint.shader = maskShader
                canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, maskPaint)
                canvas.restoreToCount(saveCount)
            }
            consumed += rowW
        }
    }

    private fun drawOceanWave(
        canvas: Canvas,
        paint: TextPaint,
        layout: CachedSecondaryLayout,
        style: OceanEffectConfig,
        progress: Float,
        elapsedMs: Long,
        density: Float,
        wordMode: Boolean,
    ) {
        val count = layout.glyphCount
        if (count == 0) return
        val jumpPx = style.jumpHeightDp * 0.52f * density
        val midHeight = paint.textSize * 0.35f

        val waveIndex: Float
        val litLimit: Float
        if (wordMode) {
            val p = progress.coerceIn(0f, 1f)
            waveIndex = -1.5f + (count + 2.5f) * p
            litLimit = p * count
        } else {
            val sweepMs = max(950L, count * 95L)
            val cycleMs = sweepMs + 480L
            val phase = ((elapsedMs % cycleMs) + cycleMs) % cycleMs
            waveIndex = if (phase <= sweepMs) {
                -1.8f + (count + 3.2f) * (phase.toFloat() / sweepMs.toFloat())
            } else {
                count + 2f
            }
            litLimit = if (elapsedMs >= sweepMs) {
                count + 2f
            } else {
                -1.8f + (count + 3.2f) * (elapsedMs.toFloat() / sweepMs.toFloat())
            }
        }

        for (i in 0 until count) {
            val d = i - waveIndex
            val h = OceanWaveLyricRenderer.waveHeight(d)
            val offsetY = -jumpPx * h
            val scale = 1f + 0.08f * h
            val tiltDeg = if (style.swayEnabled && abs(d) < 2f) {
                sin(PI * d / 2.0).toFloat() * (OceanWaveLyricRenderer.MAX_TILT_DEG * 0.65f)
            } else {
                0f
            }
            val sung = clampProgress(litLimit - i + 0.65f)
            val active = h * 0.8f
            val glowRadius = (4f + 6f * h) * density
            val gx = layout.glyphXs[i]
            val gw = layout.glyphWidths[i]

            canvas.save()
            canvas.translate(gx + gw * 0.5f, layout.glyphBaselines[i] - midHeight + offsetY)
            if (tiltDeg != 0f) canvas.rotate(tiltDeg)
            if (scale != 1f) canvas.scale(scale, scale)
            drawHighlightLayers(
                canvas = canvas,
                paint = paint,
                text = layout.glyphTexts[i],
                x = -gw * 0.5f,
                baselineY = midHeight,
                baseColor = style.unlitColorArgb,
                sungColor = style.sungColorArgb,
                activeColor = style.crestColorArgb,
                sung = sung,
                active = active,
                glowColor = style.glowColorArgb,
                glowRadiusPx = glowRadius,
            )
            canvas.restore()
        }
    }

    private var cachedLayoutSegments: List<WrappedSegment>? = null
    private var cachedLayoutTextSizeBits = 0
    private var cachedLayoutBold = false
    private var cachedLayoutMaxTextWidth = 0
    private var cachedLayoutViewWidth = 0
    private var cachedLayoutPaddingLeft = 0
    private var cachedLayoutPaddingRight = 0
    private var cachedLayoutAlignment: LyricAlignment? = null
    private var cachedLayoutTopBaselineBits = 0
    private var cachedLayoutLineHeightBits = 0

    private fun obtainLayout(
        paint: TextPaint,
        layoutEngine: KaraokeLyricLayoutEngine,
        segments: List<WrappedSegment>,
        topBaseline: Float,
        lineHeight: Float,
        maxTextWidth: Int,
        viewWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        alignment: LyricAlignment,
    ): CachedSecondaryLayout {
        val textSizeBits = paint.textSize.toRawBits()
        val bold = paint.isFakeBoldText
        val topBaselineBits = topBaseline.toRawBits()
        val lineHeightBits = lineHeight.toRawBits()
        val existing = cachedLayout
        if (existing != null &&
            cachedLayoutSegments === segments &&
            cachedLayoutTextSizeBits == textSizeBits &&
            cachedLayoutBold == bold &&
            cachedLayoutMaxTextWidth == maxTextWidth &&
            cachedLayoutViewWidth == viewWidth &&
            cachedLayoutPaddingLeft == paddingLeft &&
            cachedLayoutPaddingRight == paddingRight &&
            cachedLayoutAlignment == alignment &&
            cachedLayoutTopBaselineBits == topBaselineBits &&
            cachedLayoutLineHeightBits == lineHeightBits
        ) {
            return existing
        }
        val key = LayoutCacheKey(
            segments = segments,
            textSizeBits = textSizeBits,
            bold = bold,
            maxTextWidth = maxTextWidth,
            viewWidth = viewWidth,
            paddingLeft = paddingLeft,
            paddingRight = paddingRight,
            alignment = alignment,
            topBaselineBits = topBaselineBits,
            lineHeightBits = lineHeightBits,
        )
        if (existing != null && cachedLayoutKey == key) return existing
        cachedLayoutSegments = segments
        cachedLayoutTextSizeBits = textSizeBits
        cachedLayoutBold = bold
        cachedLayoutMaxTextWidth = maxTextWidth
        cachedLayoutViewWidth = viewWidth
        cachedLayoutPaddingLeft = paddingLeft
        cachedLayoutPaddingRight = paddingRight
        cachedLayoutAlignment = alignment
        cachedLayoutTopBaselineBits = topBaselineBits
        cachedLayoutLineHeightBits = lineHeightBits

        val rowCount = segments.size
        val rowXs = FloatArray(rowCount)
        val rowWidths = FloatArray(rowCount)
        val rowBaselines = FloatArray(rowCount)
        val rowStarts = IntArray(rowCount)
        val rowEnds = IntArray(rowCount)

        val gTexts = ArrayList<String>(32)
        val gXs = ArrayList<Float>(32)
        val gWidths = ArrayList<Float>(32)
        val gBaselines = ArrayList<Float>(32)
        val gLogicalXs = ArrayList<Float>(32)

        var totalW = 0f
        for (i in 0 until rowCount) {
            val text = segments[i].text
            val rowW = paint.measureText(text)
            val rowX = layoutEngine.lineX(
                paint = paint,
                text = text,
                maxTextWidth = maxTextWidth,
                viewWidth = viewWidth,
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                alignment = alignment,
            )
            val rowY = topBaseline + i * lineHeight
            rowXs[i] = rowX
            rowWidths[i] = rowW
            rowBaselines[i] = rowY
            rowStarts[i] = gTexts.size

            val ranges = KaraokeLyricLayoutEngine.splitGraphemeRanges(text)
            for (range in ranges) {
                val gText = text.substring(range.first, range.last + 1)
                val relLeft = paint.measureText(text, 0, range.first)
                val relRight = paint.measureText(text, 0, range.last + 1)
                gTexts.add(gText)
                gXs.add(rowX + relLeft)
                gWidths.add((relRight - relLeft).coerceAtLeast(0f))
                gBaselines.add(rowY)
                gLogicalXs.add(totalW + relLeft)
            }
            rowEnds[i] = gTexts.size
            totalW += rowW
        }

        val built = CachedSecondaryLayout(
            rowXs = rowXs,
            rowWidths = rowWidths,
            rowBaselines = rowBaselines,
            rowStartGlyphIndices = rowStarts,
            rowEndGlyphIndices = rowEnds,
            glyphTexts = gTexts.toTypedArray(),
            glyphXs = gXs.toFloatArray(),
            glyphWidths = gWidths.toFloatArray(),
            glyphBaselines = gBaselines.toFloatArray(),
            glyphLogicalXs = gLogicalXs.toFloatArray(),
            totalWidth = totalW,
            fadeWidth = paint.measureText("M").coerceAtLeast(1f),
        )
        cachedLayoutKey = key
        cachedLayout = built
        return built
    }

    private fun obtainMaskShader(fadeWidth: Float): LinearGradient {
        val current = cachedMaskShader
        if (current != null && cachedMaskFade == fadeWidth) return current
        val half = max(fadeWidth * 0.5f, 0.5f)
        return LinearGradient(
            -half,
            0f,
            half,
            0f,
            0xFFFFFFFF.toInt(),
            0x00FFFFFF,
            Shader.TileMode.CLAMP,
        ).also {
            cachedMaskFade = fadeWidth
            cachedMaskShader = it
        }
    }

    private fun obtainInkShader(c1: Int, c2: Int, c3: Int): LinearGradient {
        val current = cachedInkShader
        if (current != null && cachedInkC1 == c1 && cachedInkC2 == c2 && cachedInkC3 == c3) return current
        cachedInkC1 = c1
        cachedInkC2 = c2
        cachedInkC3 = c3
        return LinearGradient(
            0f,
            0f,
            1f,
            0f,
            intArrayOf(c1, c2, c3),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        ).also { cachedInkShader = it }
    }

    private fun obtainNeonShader(c1: Int, c2: Int, c3: Int): LinearGradient {
        val current = cachedNeonShader
        if (current != null && cachedNeonC1 == c1 && cachedNeonC2 == c2 && cachedNeonC3 == c3) return current
        cachedNeonC1 = c1
        cachedNeonC2 = c2
        cachedNeonC3 = c3
        return LinearGradient(
            0f,
            0f,
            1f,
            0f,
            intArrayOf(c1, c2, c3, c1, c2, c3, c1),
            floatArrayOf(0f, 0.166f, 0.333f, 0.5f, 0.666f, 0.833f, 1f),
            Shader.TileMode.CLAMP,
        ).also { cachedNeonShader = it }
    }
}
