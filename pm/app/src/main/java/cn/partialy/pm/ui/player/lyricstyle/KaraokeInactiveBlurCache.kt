package cn.partialy.pm.ui.player.lyricstyle

import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.text.TextPaint
import android.util.SparseArray
import androidx.annotation.RequiresApi
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.font.ActiveLyricTypeface
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 紧致单行包围盒（相对于当前主画布坐标：x 为绝对像素坐标，relTop 为相对于 baseline 的垂直偏移）。
 */
internal data class TightBlurBounds(
    val drawLeft: Float,
    val drawRelTop: Float,
    val width: Int,
    val height: Int,
)

/**
 * API 31+ 非当前行硬件高斯模糊缓存：
 * - 将每行模糊离屏尺寸从「全视口 (width × height)」收缩至「单行紧致包围盒 + 2.5r 模糊余量」；
 * - 使用双层 RenderNode（innerBlurNode 挂 RenderEffect + bakedLayerNode 开启持久 GPU 合成层）烘焙纹理，
 *   后续帧命中时仅做 translate + drawRenderNode，零 beginRecording、零 RenderEffect 重建、零 GPU 模糊重算；
 * - 通过 SparseArray 复用 RenderEffect，并用访问序 LRU 控制最大条目与总显存上限。
 */
internal class KaraokeInactiveBlurCache {

    @RequiresApi(Build.VERSION_CODES.S)
    private class Entry(
        val innerBlurNode: RenderNode,
        val bakedLayerNode: RenderNode,
        var drawLeft: Float = 0f,
        var drawRelTop: Float = 0f,
        var width: Int = 0,
        var height: Int = 0,
        var byteSize: Long = 0L,
        var text: String = "",
        var secondaryText: String = "",
        var lineColor: Int = 0,
        var blurHalfPx: Int = 0,
        var normalTextSizeBits: Int = 0,
        var currentTextSizeBits: Int = 0,
        var maxTextWidth: Int = 0,
        var viewWidth: Int = 0,
        var paddingLeft: Int = 0,
        var paddingRight: Int = 0,
        var alignment: LyricAlignment? = null,
        var isBold: Boolean = false,
        var allLinesBold: Boolean = false,
        var fontVersion: Long = -1L,
        var secondaryMode: SecondaryLyricMode? = null,
        var wrappedGapBits: Int = 0,
    ) {
        fun matches(
            text: String,
            secondaryText: String,
            lineColor: Int,
            blurHalfPx: Int,
            normalTextSizeBits: Int,
            currentTextSizeBits: Int,
            maxTextWidth: Int,
            viewWidth: Int,
            paddingLeft: Int,
            paddingRight: Int,
            alignment: LyricAlignment,
            isBold: Boolean,
            allLinesBold: Boolean,
            fontVersion: Long,
            secondaryMode: SecondaryLyricMode,
            wrappedGapBits: Int,
        ): Boolean =
            this.blurHalfPx == blurHalfPx &&
                this.lineColor == lineColor &&
                this.normalTextSizeBits == normalTextSizeBits &&
                this.currentTextSizeBits == currentTextSizeBits &&
                this.maxTextWidth == maxTextWidth &&
                this.viewWidth == viewWidth &&
                this.paddingLeft == paddingLeft &&
                this.paddingRight == paddingRight &&
                this.alignment == alignment &&
                this.isBold == isBold &&
                this.allLinesBold == allLinesBold &&
                this.fontVersion == fontVersion &&
                this.secondaryMode == secondaryMode &&
                this.wrappedGapBits == wrappedGapBits &&
                this.text == text &&
                this.secondaryText == secondaryText

        fun discard() {
            bakedLayerNode.setUseCompositingLayer(false, null)
            bakedLayerNode.discardDisplayList()
            innerBlurNode.setRenderEffect(null)
            innerBlurNode.discardDisplayList()
        }
    }

    private var entriesMap: LinkedHashMap<Int, Any>? = null
    private var effectPool: SparseArray<Any>? = null
    private var totalBytes = 0L

    /**
     * 在主画布绘制指定非当前行的紧致硬件模糊纹理。
     * @return true 表示已成功绘制；false 表示超出安全纹理上限，调用方应回退直接绘制。
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun drawBlurredLine(
        canvas: Canvas,
        line: LyricLine,
        block: RowDualLayout,
        paint: TextPaint,
        layoutEngine: KaraokeLyricLayoutEngine,
        activeFont: ActiveLyricTypeface,
        baseline: Float,
        normalColor: Int,
        lineColor: Int,
        blurRadiusPx: Float,
        currentTextSize: Float,
        normalTextSize: Float,
        maxTextWidth: Int,
        viewWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        wrappedLineGapPx: Float,
        alignment: LyricAlignment,
        isBold: Boolean,
        allLinesBold: Boolean,
        secondaryMode: SecondaryLyricMode,
    ): Boolean {
        val blurHalfPx = quantizeBlurHalfPx(blurRadiusPx)
        val quantizedRadius = blurHalfPx * 0.5f
        val lineId = System.identityHashCode(line)
        val normalSizeBits = normalTextSize.toRawBits()
        val currentSizeBits = currentTextSize.toRawBits()
        val wrappedGapBits = wrappedLineGapPx.toRawBits()
        val secondaryRaw = if (block.secondarySegments.isNotEmpty()) {
            line.secondaryText(secondaryMode).orEmpty()
        } else {
            ""
        }

        val map = entriesMap ?: LinkedHashMap<Int, Any>(32, 0.75f, true).also { entriesMap = it }
        val existing = map[lineId] as? Entry
        if (existing != null && existing.matches(
                text = line.lineText,
                secondaryText = secondaryRaw,
                lineColor = lineColor,
                blurHalfPx = blurHalfPx,
                normalTextSizeBits = normalSizeBits,
                currentTextSizeBits = currentSizeBits,
                maxTextWidth = maxTextWidth,
                viewWidth = viewWidth,
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                alignment = alignment,
                isBold = isBold,
                allLinesBold = allLinesBold,
                fontVersion = activeFont.version,
                secondaryMode = secondaryMode,
                wrappedGapBits = wrappedGapBits,
            )
        ) {
            drawEntry(canvas, existing, baseline)
            return true
        }

        // 计算主词与副词段相对 baseline 的精确紧致包围盒
        val scaleRatio = if (currentTextSize > 0f) normalTextSize / currentTextSize else 1f
        val mainGapScaled = wrappedLineGapPx * scaleRatio
        paint.textSize = normalTextSize
        activeFont.applyToPaint(paint, isBold)
        paint.shader = null
        paint.clearShadowLayer()
        paint.maskFilter = null

        val mainFm = paint.fontMetrics
        val mainLineHeight = (mainFm.descent - mainFm.ascent) + mainGapScaled
        val mainStartBaselineRel = block.mainCenterShiftY - (block.mainSegments.size - 1) * mainLineHeight * 0.5f
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var relTop = Float.MAX_VALUE
        var relBottom = -Float.MAX_VALUE

        val mainSegCount = block.mainSegments.size
        val mainXs = FloatArray(mainSegCount)
        val mainBaselines = FloatArray(mainSegCount)
        for (i in 0 until mainSegCount) {
            val seg = block.mainSegments[i]
            val segW = paint.measureText(seg.text)
            val x = when (alignment) {
                LyricAlignment.START -> paddingLeft.toFloat()
                LyricAlignment.CENTER -> paddingLeft + (maxTextWidth - segW) * 0.5f
                LyricAlignment.END -> viewWidth - paddingRight - segW
            }
            val segBaselineRel = mainStartBaselineRel + i * mainLineHeight
            mainXs[i] = x
            mainBaselines[i] = segBaselineRel
            minX = min(minX, x)
            maxX = max(maxX, x + segW)
            relTop = min(relTop, segBaselineRel + mainFm.top)
            relBottom = max(relBottom, segBaselineRel + mainFm.bottom)
        }

        val subSegCount = block.secondarySegments.size
        val subXs = if (subSegCount > 0) FloatArray(subSegCount) else EMPTY_FLOATS
        val subBaselines = if (subSegCount > 0) FloatArray(subSegCount) else EMPTY_FLOATS
        if (subSegCount > 0) {
            paint.textSize = block.secondaryTextSizePx
            activeFont.applyToPaint(paint, allLinesBold)
            val subFm = paint.fontMetrics
            for (i in 0 until subSegCount) {
                val seg = block.secondarySegments[i]
                val segW = paint.measureText(seg.text)
                val x = when (alignment) {
                    LyricAlignment.START -> paddingLeft.toFloat()
                    LyricAlignment.CENTER -> paddingLeft + (maxTextWidth - segW) * 0.5f
                    LyricAlignment.END -> viewWidth - paddingRight - segW
                }
                val subBaselineRel = block.secondaryTopShiftY + i * block.secondaryLineHeightPx
                subXs[i] = x
                subBaselines[i] = subBaselineRel
                minX = min(minX, x)
                maxX = max(maxX, x + segW)
                relTop = min(relTop, subBaselineRel + subFm.top)
                relBottom = max(relBottom, subBaselineRel + subFm.bottom)
            }
        }

        if (minX >= maxX || relTop >= relBottom) return false

        val bounds = computeTightBounds(
            minX = minX,
            maxX = maxX,
            relTop = relTop,
            relBottom = relBottom,
            blurRadiusPx = quantizedRadius,
        )
        val estBytes = bounds.width.toLong() * bounds.height.toLong() * 4L
        if (bounds.width > MAX_NODE_DIM || bounds.height > MAX_NODE_DIM || estBytes > MAX_ENTRY_BYTES) {
            return false
        }

        val entry = if (existing != null) {
            totalBytes -= existing.byteSize
            existing
        } else {
            Entry(
                innerBlurNode = RenderNode("lyric_blur_inner"),
                bakedLayerNode = RenderNode("lyric_blur_baked"),
            ).also { map[lineId] = it }
        }

        entry.drawLeft = bounds.drawLeft
        entry.drawRelTop = bounds.drawRelTop
        entry.width = bounds.width
        entry.height = bounds.height
        entry.byteSize = estBytes
        entry.text = line.lineText
        entry.secondaryText = secondaryRaw
        entry.lineColor = lineColor
        entry.blurHalfPx = blurHalfPx
        entry.normalTextSizeBits = normalSizeBits
        entry.currentTextSizeBits = currentSizeBits
        entry.maxTextWidth = maxTextWidth
        entry.viewWidth = viewWidth
        entry.paddingLeft = paddingLeft
        entry.paddingRight = paddingRight
        entry.alignment = alignment
        entry.isBold = isBold
        entry.allLinesBold = allLinesBold
        entry.fontVersion = activeFont.version
        entry.secondaryMode = secondaryMode
        entry.wrappedGapBits = wrappedGapBits
        totalBytes += estBytes

        // 录制紧致内层模糊节点
        val effect = obtainRenderEffect(blurHalfPx, quantizedRadius)
        val inner = entry.innerBlurNode
        inner.setPosition(0, 0, bounds.width, bounds.height)
        inner.setRenderEffect(effect)
        val recCanvas = inner.beginRecording(bounds.width, bounds.height)
        try {
            recCanvas.translate(-bounds.drawLeft, -bounds.drawRelTop)
            paint.textSize = normalTextSize
            activeFont.applyToPaint(paint, isBold)
            paint.shader = null
            paint.clearShadowLayer()
            paint.maskFilter = null
            paint.color = lineColor
            for (i in 0 until mainSegCount) {
                recCanvas.drawText(block.mainSegments[i].text, mainXs[i], mainBaselines[i], paint)
            }
            if (subSegCount > 0) {
                paint.textSize = block.secondaryTextSizePx
                activeFont.applyToPaint(paint, allLinesBold)
                paint.color = normalColor
                for (i in 0 until subSegCount) {
                    recCanvas.drawText(block.secondarySegments[i].text, subXs[i], subBaselines[i], paint)
                }
            }
        } finally {
            inner.endRecording()
        }

        // 将已模糊内容烘焙进外层持久 GPU 合成纹理，后续帧零高斯模糊开销
        val baked = entry.bakedLayerNode
        baked.setPosition(0, 0, bounds.width, bounds.height)
        baked.setUseCompositingLayer(true, null)
        val bakeCanvas = baked.beginRecording(bounds.width, bounds.height)
        try {
            bakeCanvas.drawRenderNode(inner)
        } finally {
            baked.endRecording()
        }

        evictIfNeeded(lineId)
        drawEntry(canvas, entry, baseline)
        return true
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun drawEntry(canvas: Canvas, entry: Entry, baseline: Float) {
        val save = canvas.save()
        canvas.translate(entry.drawLeft, baseline + entry.drawRelTop)
        canvas.drawRenderNode(entry.bakedLayerNode)
        canvas.restoreToCount(save)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun obtainRenderEffect(blurHalfPx: Int, radiusPx: Float): RenderEffect {
        val pool = effectPool ?: SparseArray<Any>(16).also { effectPool = it }
        (pool.get(blurHalfPx) as? RenderEffect)?.let { return it }
        if (pool.size() >= MAX_EFFECT_POOL_SIZE) {
            pool.clear()
        }
        val created = RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.DECAL)
        pool.put(blurHalfPx, created)
        return created
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun evictIfNeeded(keepLineId: Int) {
        val map = entriesMap ?: return
        val iterator = map.entries.iterator()
        while (iterator.hasNext() && (map.size > MAX_ENTRIES || totalBytes > MAX_TOTAL_BYTES)) {
            val item = iterator.next()
            if (item.key == keepLineId) continue
            val entry = item.value as Entry
            totalBytes -= entry.byteSize
            entry.discard()
            iterator.remove()
        }
        if (totalBytes < 0L) totalBytes = 0L
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            entriesMap?.values?.forEach { (it as? Entry)?.discard() }
        }
        entriesMap?.clear()
        effectPool?.clear()
        totalBytes = 0L
    }

    internal companion object {
        private const val BLUR_PAD_FACTOR = 2.5f
        private const val MAX_ENTRIES = 24
        private const val MAX_NODE_DIM = 4096
        private const val MAX_ENTRY_BYTES = 4L * 1024L * 1024L
        private const val MAX_TOTAL_BYTES = 16L * 1024L * 1024L
        private const val MAX_EFFECT_POOL_SIZE = 32
        private val EMPTY_FLOATS = FloatArray(0)

        /** 0.5px 粒度量化模糊半径，避免过渡动画期间频繁触发纹理重建。 */
        fun quantizeBlurHalfPx(blurRadiusPx: Float): Int =
            (blurRadiusPx * 2f).roundToInt().coerceAtLeast(1)

        /** 计算覆盖文字主副行与模糊扩散余量的紧致包围盒。 */
        fun computeTightBounds(
            minX: Float,
            maxX: Float,
            relTop: Float,
            relBottom: Float,
            blurRadiusPx: Float,
        ): TightBlurBounds {
            val pad = ceil(blurRadiusPx.coerceAtLeast(0.5f) * BLUR_PAD_FACTOR) + 2f
            val left = kotlin.math.floor((minX - pad).toDouble()).toFloat()
            val top = kotlin.math.floor((relTop - pad).toDouble()).toFloat()
            val right = ceil((maxX + pad).toDouble()).toFloat()
            val bottom = ceil((relBottom + pad).toDouble()).toFloat()
            val w = (right - left).toInt().coerceAtLeast(1)
            val h = (bottom - top).toInt().coerceAtLeast(1)
            return TightBlurBounds(left, top, w, h)
        }
    }
}
