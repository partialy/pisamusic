package cn.partialy.pm.ui.player.lyricstyle

import android.text.TextPaint
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.LyricDisplayStyle
import java.text.BreakIterator
import kotlin.math.max

data class WrappedSegment(
    val text: String,
    val startChar: Int,
    val endChar: Int,
)

data class RowDualLayout(
    val mainSegments: List<WrappedSegment>,
    val secondarySegments: List<WrappedSegment>,
    val mainTextSizePx: Float,
    val secondaryTextSizePx: Float,
    val mainLineHeightPx: Float,
    val secondaryLineHeightPx: Float,
    val secondaryGapPx: Float,
    val mainCenterShiftY: Float,
    val secondaryTopShiftY: Float,
    val totalContentHeight: Float,
)

data class EffectGlyph(
    val text: String,
    val x: Float,
    val baselineY: Float,
    val width: Float,
    val logicalX: Float,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val rowIndex: Int,
)

data class EffectRun(
    val text: String,
    val x: Float,
    val baselineY: Float,
    val width: Float,
    val logicalX: Float,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val rowIndex: Int,
)

data class EffectVisualRow(
    val rowIndex: Int,
    val rowOffset: Int,
    val baselineY: Float,
    val left: Float,
    val right: Float,
    val glyphs: List<EffectGlyph>,
    val sweepTimeline: RowSweepTimeline = RowSweepTimeline.EMPTY,
)

data class EffectLineLayout(
    val segments: List<WrappedSegment>,
    val glyphs: List<EffectGlyph>,
    val runs: List<EffectRun>,
    val rows: List<EffectVisualRow>,
    val totalLogicalWidth: Float,
    val maxRowWidth: Float,
    val lineHeight: Float,
)

/**
 * 拆分自 KaraokeLyricsView 的排版与字素缓存引擎：
 * 负责多行折行、单字素时间插值、跨行 logicalX 连续性与行中心垂直偏移计算。
 */
internal class KaraokeLyricLayoutEngine {

    private data class WrapCacheKey(
        val text: String,
        val maxTextWidth: Int,
        val textSizeBits: Int,
        val bold: Boolean,
    )

    private data class EffectCacheKey(
        val lineIdentity: Int,
        val text: String,
        val maxTextWidth: Int,
        val viewWidth: Int,
        val paddingLeft: Int,
        val paddingRight: Int,
        val textSizeBits: Int,
        val bold: Boolean,
        val alignment: LyricAlignment,
        val wrappedLineGapBits: Int,
        val lineEndMs: Long,
    )

    private data class RowDualCacheKey(
        val lineIdentity: Int,
        val isSelected: Boolean,
        val maxTextWidth: Int,
        val currentTextSizeBits: Int,
        val normalTextSizeBits: Int,
        val wrappedLineGapBits: Int,
        val effectiveSecondaryMode: SecondaryLyricMode,
    )

    private data class SingleLineKey(
        val line: LyricLine, val identity: Int, val lineEndMs: Long, val size: Int,
        val bold: Boolean, val typeface: android.graphics.Typeface?, val textScaleX: Int,
    )
    private val singleLineCache = LinkedHashMap<SingleLineKey, EffectLineLayout>(8, 0.75f, true)

    fun buildSingleLineEffectLayout(paint: TextPaint, line: LyricLine, lineEndMs: Long): EffectLineLayout {
        val key = SingleLineKey(line, System.identityHashCode(line), lineEndMs, paint.textSize.toRawBits(),
            paint.isFakeBoldText, paint.typeface, paint.textScaleX.toRawBits())
        singleLineCache[key]?.let { return it }
        val layout = buildCurrentLineEffectLayout(paint, line, lineEndMs,
            maxTextWidth = Int.MAX_VALUE, viewWidth = 0, paddingLeft = 0, paddingRight = 0,
            wrappedLineGapPx = 0f, alignment = LyricAlignment.START, singleLine = true)
        if (singleLineCache.size >= 8) singleLineCache.remove(singleLineCache.keys.first())
        singleLineCache[key] = layout
        return layout
    }

    private val wrapCache = LinkedHashMap<WrapCacheKey, List<WrappedSegment>>(64, 0.75f, true)
    private val rowDualSelectedCache = HashMap<Int, RowDualLayout>(16)
    private val rowDualNormalCache = HashMap<Int, RowDualLayout>(256)
    private var lastDualMaxTextWidth = 0
    private var lastDualCurrentSizeBits = 0
    private var lastDualNormalSizeBits = 0
    private var lastDualWrappedGapBits = 0
    private var lastDualSecondaryMode: SecondaryLyricMode? = null
    private var lastEffectKey: EffectCacheKey? = null
    private var lastEffectLayout: EffectLineLayout? = null

    private var lastEffectLineIdentity = 0
    private var lastEffectText = ""
    private var lastEffectMaxTextWidth = 0
    private var lastEffectViewWidth = 0
    private var lastEffectPaddingLeft = 0
    private var lastEffectPaddingRight = 0
    private var lastEffectTextSizeBits = 0
    private var lastEffectBold = false
    private var lastEffectAlignment: LyricAlignment? = null
    private var lastEffectWrappedLineGapBits = 0
    private var lastEffectLineEndMs = 0L

    fun clearCache() {
        wrapCache.clear()
        singleLineCache.clear()
        rowDualSelectedCache.clear()
        rowDualNormalCache.clear()
        lastDualSecondaryMode = null
        lastEffectKey = null
        lastEffectLayout = null
        lastEffectLineIdentity = 0
        lastEffectText = ""
        lastEffectAlignment = null
    }

    fun wrapText(paint: TextPaint, text: String, maxTextWidth: Int): List<WrappedSegment> {
        if (text.isBlank() || maxTextWidth <= 0) return emptyList()
        val key = WrapCacheKey(
            text = text,
            maxTextWidth = maxTextWidth,
            textSizeBits = paint.textSize.toRawBits(),
            bold = paint.isFakeBoldText,
        )
        wrapCache[key]?.let { return it }

        val segments = mutableListOf<WrappedSegment>()
        var start = 0
        while (start < text.length) {
            val rawCount = paint.breakText(text, start, text.length, true, maxTextWidth.toFloat(), null)
                .coerceAtLeast(1)
            val rawEnd = (start + rawCount).coerceAtMost(text.length)
            val end = chooseWrapEnd(text, start, rawEnd).takeIf { it > start } ?: rawEnd
            segments += WrappedSegment(text.substring(start, end), start, end)
            start = skipLeadingWrapSeparators(text, end)
        }
        if (wrapCache.size >= MAX_WRAP_CACHE_SIZE) {
            val oldest = wrapCache.keys.firstOrNull()
            if (oldest != null) wrapCache.remove(oldest)
        }
        wrapCache[key] = segments
        return segments
    }

    fun buildCurrentLineEffectLayout(
        paint: TextPaint,
        line: LyricLine,
        lineEndMs: Long,
        maxTextWidth: Int,
        viewWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        wrappedLineGapPx: Float,
        alignment: LyricAlignment,
        singleLine: Boolean = false,
    ): EffectLineLayout {
        val fullText = line.lineText
        val lineIdentity = System.identityHashCode(line)
        val textSizeBits = paint.textSize.toRawBits()
        val bold = paint.isFakeBoldText
        val wrappedGapBits = wrappedLineGapPx.toRawBits()
        if (!singleLine &&
            lastEffectLayout != null &&
            lastEffectLineIdentity == lineIdentity &&
            lastEffectText == fullText &&
            lastEffectMaxTextWidth == maxTextWidth &&
            lastEffectViewWidth == viewWidth &&
            lastEffectPaddingLeft == paddingLeft &&
            lastEffectPaddingRight == paddingRight &&
            lastEffectTextSizeBits == textSizeBits &&
            lastEffectBold == bold &&
            lastEffectAlignment == alignment &&
            lastEffectWrappedLineGapBits == wrappedGapBits &&
            lastEffectLineEndMs == lineEndMs
        ) {
            return lastEffectLayout!!
        }
        val key = EffectCacheKey(
            lineIdentity = lineIdentity,
            text = fullText,
            maxTextWidth = maxTextWidth,
            viewWidth = viewWidth,
            paddingLeft = paddingLeft,
            paddingRight = paddingRight,
            textSizeBits = textSizeBits,
            bold = bold,
            alignment = alignment,
            wrappedLineGapBits = wrappedGapBits,
            lineEndMs = lineEndMs,
        )
        if (!singleLine && key == lastEffectKey && lastEffectLayout != null) {
            return lastEffectLayout!!
        }

        val segments = if (singleLine) listOf(WrappedSegment(fullText, 0, fullText.length)) else wrapText(paint, fullText, maxTextWidth)
        val lineHeight = textHeight(paint, paint.textSize) + wrappedLineGapPx
        if (segments.isEmpty()) {
            val empty = EffectLineLayout(emptyList(), emptyList(), emptyList(), emptyList(), 0f, 0f, lineHeight)
            if (!singleLine) {
                lastEffectKey = key
                lastEffectLayout = empty
            }
            return empty
        }

        val charTimings = buildCharTimings(line, fullText.length, lineEndMs)
        val startBaseline = -(segments.size - 1) * lineHeight / 2f
        val sweepFadeWidth = paint.measureText("M").coerceAtLeast(1f)

        val glyphs = mutableListOf<EffectGlyph>()
        val runs = mutableListOf<EffectRun>()
        val rows = mutableListOf<EffectVisualRow>()
        var logicalX = 0f
        var maxRowWidth = 0f

        segments.forEachIndexed { rowIndex, segment ->
            val segmentBaseline = startBaseline + rowIndex * lineHeight
            val segWidth = paint.measureText(segment.text)
            maxRowWidth = max(maxRowWidth, segWidth)
            val originX = lineX(paint, segment.text, maxTextWidth, viewWidth, paddingLeft, paddingRight, alignment)
            val rowOffset = glyphs.size
            val rowGlyphs = mutableListOf<EffectGlyph>()

            val widths = FloatArray(segment.text.length)
            paint.getTextWidths(segment.text, widths)
            val prefixWidths = FloatArray(widths.size + 1).also { prefix ->
                for (i in widths.indices) prefix[i + 1] = prefix[i] + widths[i]
            }
            val graphemeRanges = splitGraphemeRanges(segment.text)
            for (range in graphemeRanges) {
                val gText = segment.text.substring(range.first, range.last + 1)
                val relLeft = prefixWidths[range.first]
                val relRight = prefixWidths[range.last + 1]
                val gWidth = (relRight - relLeft).coerceAtLeast(0f)
                val globalStart = (segment.startChar + range.first).coerceIn(0, (charTimings.size - 1).coerceAtLeast(0))
                val globalEnd = (segment.startChar + range.last).coerceIn(globalStart, (charTimings.size - 1).coerceAtLeast(0))
                val tStart = charTimings.getOrNull(globalStart)?.startMs ?: line.startTime
                val tEnd = charTimings.getOrNull(globalEnd)?.endMs ?: lineEndMs

                val glyph = EffectGlyph(
                    text = gText,
                    x = originX + relLeft,
                    baselineY = segmentBaseline,
                    width = gWidth,
                    logicalX = logicalX + relLeft,
                    startTimeMs = tStart,
                    endTimeMs = max(tStart + 1L, tEnd),
                    rowIndex = rowIndex,
                )
                glyphs += glyph
                rowGlyphs += glyph
            }
            logicalX += segWidth

            // 按原始 word 切分视觉行内的连续 run（供水墨、霓虹、聚光灯模糊底图高效绘制）
            if (line.hasWordTiming && line.words.isNotEmpty()) {
                var wordStart = 0
                var runLogicalX = if (rowGlyphs.isNotEmpty()) rowGlyphs.first().logicalX else logicalX
                var runX = originX
                for (word in line.words) {
                    val wordEnd = wordStart + word.word.length
                    val overlapStart = max(segment.startChar, wordStart)
                    val overlapEnd = minOf(segment.endChar, wordEnd)
                    if (overlapStart < overlapEnd) {
                        val subText = word.word.substring(overlapStart - wordStart, overlapEnd - wordStart)
                        val subWidth = (prefixWidths[overlapEnd - segment.startChar] - prefixWidths[overlapStart - segment.startChar]).coerceAtLeast(0f)
                        val dur = (word.endTime - word.startTime).coerceAtLeast(1L)
                        val wordLen = word.word.length.coerceAtLeast(1)
                        val subStart = word.startTime + dur * (overlapStart - wordStart) / wordLen
                        val subEnd = word.startTime + dur * (overlapEnd - wordStart) / wordLen
                        runs += EffectRun(
                            text = subText,
                            x = runX,
                            baselineY = segmentBaseline,
                            width = subWidth,
                            logicalX = runLogicalX,
                            startTimeMs = subStart,
                            endTimeMs = max(subStart + 1L, subEnd),
                            rowIndex = rowIndex,
                        )
                        runX += subWidth
                        runLogicalX += subWidth
                    }
                    wordStart = wordEnd
                }
            } else {
                val segLogicalStart = if (rowGlyphs.isNotEmpty()) rowGlyphs.first().logicalX else 0f
                runs += EffectRun(
                    text = segment.text,
                    x = originX,
                    baselineY = segmentBaseline,
                    width = segWidth,
                    logicalX = segLogicalStart,
                    startTimeMs = line.startTime,
                    endTimeMs = max(line.startTime + 1L, lineEndMs),
                    rowIndex = rowIndex,
                )
            }

            val sweepTimeline = if (line.hasWordTiming && rowGlyphs.isNotEmpty()) {
                RowSweepTimeline.build(
                    glyphs = rowGlyphs,
                    fadeWidth = sweepFadeWidth,
                    rowLeft = originX,
                    rowRight = originX + segWidth,
                )
            } else {
                RowSweepTimeline.EMPTY
            }

            rows += EffectVisualRow(
                rowIndex = rowIndex,
                rowOffset = rowOffset,
                baselineY = segmentBaseline,
                left = originX,
                right = originX + segWidth,
                glyphs = rowGlyphs,
                sweepTimeline = sweepTimeline,
            )
        }

        val layout = EffectLineLayout(
            segments = segments,
            glyphs = glyphs,
            runs = runs,
            rows = rows,
            totalLogicalWidth = logicalX,
            maxRowWidth = maxRowWidth,
            lineHeight = lineHeight,
        )
        if (!singleLine) {
            lastEffectKey = key
            lastEffectLayout = layout
            lastEffectLineIdentity = lineIdentity
            lastEffectText = fullText
            lastEffectMaxTextWidth = maxTextWidth
            lastEffectViewWidth = viewWidth
            lastEffectPaddingLeft = paddingLeft
            lastEffectPaddingRight = paddingRight
            lastEffectTextSizeBits = textSizeBits
            lastEffectBold = bold
            lastEffectAlignment = alignment
            lastEffectWrappedLineGapBits = wrappedGapBits
            lastEffectLineEndMs = lineEndMs
        }
        return layout
    }

    fun measureRowDualLayout(
        paint: TextPaint,
        line: LyricLine,
        isSelected: Boolean,
        currentTextSize: Float,
        normalTextSize: Float,
        maxTextWidth: Int,
        wrappedLineGapPx: Float,
        effectiveSecondaryMode: SecondaryLyricMode,
        density: Float,
        scaledDensity: Float,
    ): RowDualLayout {
        val currentSizeBits = currentTextSize.toRawBits()
        val normalSizeBits = normalTextSize.toRawBits()
        val wrappedGapBits = wrappedLineGapPx.toRawBits()
        if (lastDualMaxTextWidth != maxTextWidth ||
            lastDualCurrentSizeBits != currentSizeBits ||
            lastDualNormalSizeBits != normalSizeBits ||
            lastDualWrappedGapBits != wrappedGapBits ||
            lastDualSecondaryMode != effectiveSecondaryMode
        ) {
            rowDualSelectedCache.clear()
            rowDualNormalCache.clear()
            lastDualMaxTextWidth = maxTextWidth
            lastDualCurrentSizeBits = currentSizeBits
            lastDualNormalSizeBits = normalSizeBits
            lastDualWrappedGapBits = wrappedGapBits
            lastDualSecondaryMode = effectiveSecondaryMode
        }
        val cacheKey = System.identityHashCode(line)
        val dualCache = if (isSelected) rowDualSelectedCache else rowDualNormalCache
        dualCache[cacheKey]?.let { return it }

        // 统一按激活态字号计算折行段数，确保切行缩放过程中折行断点恒定、不发生重排跳变
        paint.textSize = currentTextSize
        val mainSegments = wrapText(paint, line.lineText, maxTextWidth)
        val mainSegmentCount = mainSegments.size.coerceAtLeast(1)

        val targetMainSize = if (isSelected) currentTextSize else normalTextSize
        val scaleRatio = if (currentTextSize > 0f) targetMainSize / currentTextSize else 1f
        val mainGap = wrappedLineGapPx * scaleRatio
        val mainTextH = textHeight(paint, targetMainSize)
        val mainLineHeight = mainTextH + mainGap
        val mainBlockH = mainLineHeight * mainSegmentCount - mainGap

        val subText = line.secondaryText(effectiveSecondaryMode)
        if (subText.isNullOrBlank()) {
            val result = RowDualLayout(
                mainSegments = mainSegments,
                secondarySegments = emptyList(),
                mainTextSizePx = targetMainSize,
                secondaryTextSizePx = 0f,
                mainLineHeightPx = mainLineHeight,
                secondaryLineHeightPx = 0f,
                secondaryGapPx = 0f,
                mainCenterShiftY = 0f,
                secondaryTopShiftY = 0f,
                totalContentHeight = mainBlockH,
            )
            dualCache[cacheKey] = result
            return result
        }

        val activeSubSize = SecondaryLyricCanvasDrawer.secondaryTextSizePx(currentTextSize, scaledDensity)
        paint.textSize = activeSubSize
        val secondarySegments = wrapText(paint, subText, maxTextWidth)
        val subSegmentCount = secondarySegments.size.coerceAtLeast(1)

        val targetSubSize = SecondaryLyricCanvasDrawer.secondaryTextSizePx(targetMainSize, scaledDensity)
        val subWrapGap = wrappedLineGapPx * 0.65f * scaleRatio
        val subTextH = textHeight(paint, targetSubSize)
        val subLineHeight = subTextH + subWrapGap
        val subGap = SecondaryLyricCanvasDrawer.secondaryGapPx(targetMainSize, density)
        val subBlockH = subLineHeight * subSegmentCount - subWrapGap

        val totalContentHeight = mainBlockH + subGap + subBlockH
        val mainCenterShiftY = -(subGap + subBlockH) / 2f
        val subCenterShiftY = (mainBlockH + subGap) / 2f
        val secondaryTopShiftY = subCenterShiftY - (subSegmentCount - 1) * subLineHeight / 2f

        val result = RowDualLayout(
            mainSegments = mainSegments,
            secondarySegments = secondarySegments,
            mainTextSizePx = targetMainSize,
            secondaryTextSizePx = targetSubSize,
            mainLineHeightPx = mainLineHeight,
            secondaryLineHeightPx = subLineHeight,
            secondaryGapPx = subGap,
            mainCenterShiftY = mainCenterShiftY,
            secondaryTopShiftY = secondaryTopShiftY,
            totalContentHeight = totalContentHeight,
        )
        dualCache[cacheKey] = result
        return result
    }

    fun rowStride(
        paint: TextPaint,
        currentTextSize: Float,
        normalTextSize: Float,
        lyricRowGapPx: Float,
    ): Float = max(textHeight(paint, currentTextSize), textHeight(paint, normalTextSize)) + lyricRowGapPx

    fun rowVisualHeight(
        paint: TextPaint,
        line: LyricLine,
        isSelected: Boolean,
        currentTextSize: Float,
        normalTextSize: Float,
        maxTextWidth: Int,
        wrappedLineGapPx: Float,
        selectedExtraVerticalPaddingPx: Float,
        effectiveSecondaryMode: SecondaryLyricMode,
        density: Float,
        scaledDensity: Float,
    ): Float {
        val block = measureRowDualLayout(
            paint = paint,
            line = line,
            isSelected = isSelected,
            currentTextSize = currentTextSize,
            normalTextSize = normalTextSize,
            maxTextWidth = maxTextWidth,
            wrappedLineGapPx = wrappedLineGapPx,
            effectiveSecondaryMode = effectiveSecondaryMode,
            density = density,
            scaledDensity = scaledDensity,
        )
        val extra = if (isSelected) selectedExtraVerticalPaddingPx else 0f
        return block.totalContentHeight + extra
    }

    fun drawWrappedSegmentsCentered(
        paint: TextPaint,
        segments: List<WrappedSegment>,
        centerBaseline: Float,
        wrappedLineGapPx: Float,
        drawSegment: (WrappedSegment, Float) -> Unit,
    ) {
        if (segments.isEmpty()) return
        val lineHeight = textHeight(paint, paint.textSize) + wrappedLineGapPx
        val startBaseline = centerBaseline - (segments.size - 1) * lineHeight / 2f
        segments.forEachIndexed { index, segment ->
            drawSegment(segment, startBaseline + index * lineHeight)
        }
    }

    fun lineX(
        paint: TextPaint,
        text: String,
        maxTextWidth: Int,
        viewWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        alignment: LyricAlignment,
    ): Float {
        if (alignment == LyricAlignment.START) return paddingLeft.toFloat()
        val textWidth = paint.measureText(text)
        return when (alignment) {
            LyricAlignment.START -> paddingLeft.toFloat()
            LyricAlignment.CENTER -> paddingLeft + (maxTextWidth - textWidth) / 2f
            LyricAlignment.END -> viewWidth - paddingRight - textWidth
        }
    }

    fun textHeight(paint: TextPaint, textSize: Float): Float {
        paint.textSize = textSize
        return paint.fontMetrics.run { descent - ascent }
    }

    fun textCenterOffset(paint: TextPaint, textSize: Float): Float {
        paint.textSize = textSize
        return (paint.ascent() + paint.descent()) / 2f
    }

    fun resolveLineEndTimeMs(lines: List<LyricLine>, index: Int): Long {
        val line = lines.getOrNull(index) ?: return 1L
        val nextStart = lines.getOrNull(index + 1)?.startTime ?: line.endTime
        return max(line.startTime + 400L, max(line.endTime, nextStart))
    }

    private fun chooseWrapEnd(text: String, start: Int, rawEnd: Int): Int {
        if (rawEnd >= text.length) return text.length
        for (i in rawEnd downTo start + 1) {
            if (isWrapBoundary(text[i - 1])) return i
        }
        return rawEnd
    }

    private fun skipLeadingWrapSeparators(text: String, start: Int): Int {
        var index = start
        while (index < text.length && text[index].isWhitespace()) {
            index++
        }
        return index
    }

    private fun isWrapBoundary(ch: Char): Boolean =
        ch.isWhitespace() || ch in WRAP_BOUNDARY_CHARS

    internal companion object {
        private const val MAX_WRAP_CACHE_SIZE = 120
        private const val WRAP_BOUNDARY_CHARS = "，。！？、；：,.!?;:)]）】》"

        data class CharTiming(val startMs: Long, val endMs: Long)

        fun splitGraphemeRanges(text: String): List<IntRange> {
            if (text.isEmpty()) return emptyList()
            val ranges = mutableListOf<IntRange>()
            val iterator = BreakIterator.getCharacterInstance()
            iterator.setText(text)
            var start = iterator.first()
            var end = iterator.next()
            while (end != BreakIterator.DONE) {
                if (end > start) {
                    ranges += start until end
                }
                start = end
                end = iterator.next()
            }
            return ranges
        }

        fun buildCharTimings(line: LyricLine, fullLength: Int, lineEndMs: Long): List<CharTiming> {
            if (fullLength <= 0) return emptyList()
            val safeLineEnd = max(line.startTime + 1L, lineEndMs)
            val result = ArrayList<CharTiming>(fullLength)
            if (line.hasWordTiming && line.words.isNotEmpty()) {
                for (word in line.words) {
                    val wordText = word.word
                    if (wordText.isEmpty()) continue
                    val ranges = splitGraphemeRanges(wordText)
                    val gCount = ranges.size.coerceAtLeast(1)
                    val dur = (word.endTime - word.startTime).coerceAtLeast(1L)
                    ranges.forEachIndexed { gIdx, range ->
                        val t0 = word.startTime + dur * gIdx / gCount
                        val t1 = max(t0 + 1L, word.startTime + dur * (gIdx + 1) / gCount)
                        repeat(range.last - range.first + 1) {
                            result += CharTiming(t0, t1)
                        }
                    }
                }
            }
            if (result.size < fullLength) {
                val dur = (safeLineEnd - line.startTime).coerceAtLeast(1L)
                for (i in result.size until fullLength) {
                    val t0 = line.startTime + dur * i / fullLength
                    val t1 = max(t0 + 1L, line.startTime + dur * (i + 1) / fullLength)
                    result += CharTiming(t0, t1)
                }
            }
            return result
        }
    }
}
