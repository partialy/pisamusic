package cn.partialy.pm.ui.player.lyricstyle

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.text.TextPaint
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricWord
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.LyricDisplayStyle
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

data class KaraokeOutroSpec(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
)

internal object KaraokeOutroRules {
    private const val MIN_REMAINING_MS = 5_000L
    private const val LRC_ESTIMATED_LINE_DURATION_MS = 4_000L
    private const val MAX_HOLD_MS = 1_200L

    fun build(
        lines: List<LyricLine>,
        format: LyricFormat,
        songDurationMs: Long,
        songName: String?,
        songArtist: String?,
        enabled: Boolean,
    ): KaraokeOutroSpec? {
        if (!enabled || format == LyricFormat.NONE || songDurationMs <= 0L) return null
        val rawName = songName?.trim().orEmpty()
        val artist = songArtist?.trim().orEmpty()
        val name = if (artist.isNotEmpty() && rawName.startsWith("$artist - ")) {
            rawName.removePrefix("$artist - ").trim()
        } else {
            rawName
        }
        val text = when {
            name.isNotEmpty() && artist.isNotEmpty() -> "$name - $artist"
            name.isNotEmpty() -> name
            artist.isNotEmpty() -> artist
            else -> return null
        }

        val lastNonEmptyIndex = lines.indexOfLast { it.lineText.isNotBlank() }
        if (lastNonEmptyIndex < 0) return null
        val lastLine = lines[lastNonEmptyIndex]

        val lastEndMs = if (format == LyricFormat.KRC || format == LyricFormat.YRC) {
            var maxEnd = 0L
            for (line in lines) {
                if (line.lineText.isBlank()) continue
                var wordMaxEnd = 0L
                for (word in line.words) {
                    if (word.word.isNotBlank()) {
                        wordMaxEnd = max(wordMaxEnd, word.endTime)
                    }
                }
                val lineEnd = if (wordMaxEnd > line.startTime) wordMaxEnd else line.endTime
                maxEnd = max(maxEnd, lineEnd)
            }
            if (maxEnd > lastLine.startTime) maxEnd else lastLine.startTime + LRC_ESTIMATED_LINE_DURATION_MS
        } else {
            lastLine.startTime + LRC_ESTIMATED_LINE_DURATION_MS
        }

        if (songDurationMs - lastEndMs <= MIN_REMAINING_MS) return null
        return KaraokeOutroSpec(text = text, startTimeMs = lastEndMs, endTimeMs = songDurationMs)
    }

    fun toLyricLine(spec: KaraokeOutroSpec): LyricLine = LyricLine(
        words = listOf(LyricWord(spec.startTimeMs, spec.endTimeMs, spec.text)),
        startTime = spec.startTimeMs,
        endTime = spec.endTimeMs,
    )

    fun erosionProgress(positionMs: Long, spec: KaraokeOutroSpec): Float {
        val durationMs = (spec.endTimeMs - spec.startTimeMs).coerceAtLeast(1L)
        val elapsedMs = (positionMs - spec.startTimeMs).coerceAtLeast(0L)
        val holdMs = min(MAX_HOLD_MS, (durationMs * 0.22f).roundToInt().toLong())
        if (elapsedMs <= holdMs) return 0f
        return ((elapsedMs - holdMs).toFloat() / (durationMs - holdMs).coerceAtLeast(1L).toFloat())
            .coerceIn(0f, 1f)
    }

    fun resolveHighlightColor(style: LyricDisplayStyle, effectConfig: LyricEffectConfig): Int =
        when (effectConfig.styleId) {
            LyricEffectStyleId.TYPEWRITER -> effectConfig.typewriter.textColorArgb
            LyricEffectStyleId.INK -> effectConfig.ink.highlightStartColorArgb
            LyricEffectStyleId.BOUNCE -> effectConfig.bounce.sungColorArgb
            LyricEffectStyleId.SPOTLIGHT -> effectConfig.spotlight.sungColorArgb
            LyricEffectStyleId.NEON -> effectConfig.neon.colorMidArgb
            LyricEffectStyleId.OCEAN -> effectConfig.ocean.sungColorArgb
            else -> style.currentColorArgb
        }
}

/**
 * 完整歌词页结尾「歌名 - 歌手」像素瓦解粒子引擎：
 * SOA 原始数组池 + 复用离屏采样 Bitmap + DST_IN 渐进剥离遮罩，零每帧装箱分配。
 */
internal class KaraokeOutroDisintegrationEngine(
    private val layoutEngine: KaraokeLyricLayoutEngine,
) {
    private val tx = FloatArray(MAX_PARTICLES)
    private val ty = FloatArray(MAX_PARTICLES)
    private val detachAt = FloatArray(MAX_PARTICLES)
    private val flightSpan = FloatArray(MAX_PARTICLES)
    private val dx = FloatArray(MAX_PARTICLES)
    private val dy = FloatArray(MAX_PARTICLES)
    private val sway = FloatArray(MAX_PARTICLES)
    private val size = FloatArray(MAX_PARTICLES)
    private val tone = FloatArray(MAX_PARTICLES)
    private val phase = FloatArray(MAX_PARTICLES)

    private var count = 0
    private var poolKey = ""
    private var minX = 0f
    private var maxX = 0f
    private var minY = 0f
    private var maxY = 0f

    private var sampleBitmap: Bitmap? = null
    private var sampleCanvas: Canvas? = null
    private var pixelBuf = IntArray(0)
    private val samplePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val layerPaint = Paint()
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun clear() {
        count = 0
        poolKey = ""
    }

    fun release() {
        clear()
        sampleBitmap?.recycle()
        sampleBitmap = null
        sampleCanvas = null
        pixelBuf = IntArray(0)
        maskPaint.shader = null
    }

    fun draw(
        canvas: Canvas,
        basePaint: TextPaint,
        line: LyricLine,
        spec: KaraokeOutroSpec,
        positionMs: Long,
        centerBaseline: Float,
        wrappedGapPx: Float,
        maxTextWidth: Int,
        viewWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        alignment: LyricAlignment,
        colorArgb: Int,
        density: Float,
        animate: Boolean,
    ) {
        val segments = layoutEngine.wrapText(basePaint, line.lineText, maxTextWidth)
        if (segments.isEmpty()) return

        textPaint.set(basePaint)
        textPaint.shader = null
        textPaint.clearShadowLayer()
        textPaint.color = colorArgb

        val erosion = KaraokeOutroRules.erosionProgress(positionMs, spec)
        if (!animate) {
            val fade = if (erosion <= 0f) 1f else (1f - (1f - (1f - erosion).let { it * it * it })).coerceIn(0f, 1f)
            if (fade <= 0.01f) return
            textPaint.alpha = (Color.alpha(colorArgb) * fade).roundToInt().coerceIn(0, 255)
            drawSegments(canvas, segments, centerBaseline, wrappedGapPx, maxTextWidth, viewWidth, paddingLeft, paddingRight, alignment)
            return
        }

        if (erosion <= 0.001f) {
            drawSegments(canvas, segments, centerBaseline, wrappedGapPx, maxTextWidth, viewWidth, paddingLeft, paddingRight, alignment)
            return
        }

        ensurePool(
            spec = spec,
            segments = segments,
            centerBaseline = centerBaseline,
            wrappedGapPx = wrappedGapPx,
            maxTextWidth = maxTextWidth,
            viewWidth = viewWidth,
            paddingLeft = paddingLeft,
            paddingRight = paddingRight,
            alignment = alignment,
            density = density,
        )

        val spanX = max(1f, maxX - minX)
        val fadeBand = max(18f * density, textPaint.textSize * 0.65f)
        val frontX = minX + spanX * (erosion / 0.62f).coerceIn(0f, 1.15f)
        if (frontX < maxX + fadeBand) {
            val saveCount = canvas.saveLayer(
                minX - fadeBand - 16f,
                minY - 16f,
                maxX + fadeBand + 16f,
                maxY + 16f,
                layerPaint,
            )
            drawSegments(canvas, segments, centerBaseline, wrappedGapPx, maxTextWidth, viewWidth, paddingLeft, paddingRight, alignment)
            maskPaint.shader = LinearGradient(
                frontX - fadeBand * 0.5f,
                0f,
                frontX + fadeBand * 0.5f,
                0f,
                0x00FFFFFF,
                0xFFFFFFFF.toInt(),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(
                minX - fadeBand - 16f,
                minY - 16f,
                maxX + fadeBand + 16f,
                maxY + 16f,
                maskPaint,
            )
            maskPaint.shader = null
            canvas.restoreToCount(saveCount)
        }

        val r = Color.red(colorArgb)
        val g = Color.green(colorArgb)
        val b = Color.blue(colorArgb)
        val baseRgb = Color.rgb(r, g, b)

        for (i in 0 until count) {
            if (erosion < detachAt[i]) continue
            val localT = (erosion - detachAt[i]) / flightSpan[i]
            if (localT >= 1f) continue

            val fadeIn = (localT / 0.08f).coerceIn(0f, 1f)
            val tail = ((localT - 0.25f) / 0.75f).coerceIn(0f, 1f)
            val alpha = fadeIn * (1f - tail * tail) * 0.95f
            if (alpha <= 0.02f) continue

            val ease = localT * localT * (0.45f + 0.55f * localT)
            val px = tx[i] + dx[i] * ease + sin(localT * PI * 2.0 + phase[i]).toFloat() * sway[i] * localT
            val py = ty[i] + dy[i] * ease
            val radius = max(1f, size[i] * (1f - localT * 0.42f)) * 0.5f

            particlePaint.color = if (tone[i] > 0.75f) Color.WHITE else baseRgb
            particlePaint.alpha = (255f * alpha).roundToInt().coerceIn(0, 255)
            canvas.drawRect(px - radius, py - radius, px + radius, py + radius, particlePaint)
        }
    }

    private fun drawSegments(
        canvas: Canvas,
        segments: List<WrappedSegment>,
        centerBaseline: Float,
        wrappedGapPx: Float,
        maxTextWidth: Int,
        viewWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        alignment: LyricAlignment,
    ) {
        layoutEngine.drawWrappedSegmentsCentered(
            paint = textPaint,
            segments = segments,
            centerBaseline = centerBaseline,
            wrappedLineGapPx = wrappedGapPx,
        ) { segment, segmentBaseline ->
            val x = layoutEngine.lineX(
                paint = textPaint,
                text = segment.text,
                maxTextWidth = maxTextWidth,
                viewWidth = viewWidth,
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                alignment = alignment,
            )
            canvas.drawText(segment.text, x, segmentBaseline, textPaint)
        }
    }

    private fun ensurePool(
        spec: KaraokeOutroSpec,
        segments: List<WrappedSegment>,
        centerBaseline: Float,
        wrappedGapPx: Float,
        maxTextWidth: Int,
        viewWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        alignment: LyricAlignment,
        density: Float,
    ) {
        val key = "${spec.text}|${textPaint.textSize}|$maxTextWidth|${alignment.name}|$centerBaseline"
        if (poolKey == key && count > 0) return

        poolKey = key
        count = 0

        val rowXs = FloatArray(segments.size)
        val rowBaselines = FloatArray(segments.size)
        var rowIdx = 0
        var localMinX = Float.POSITIVE_INFINITY
        var localMaxX = Float.NEGATIVE_INFINITY
        var localMinY = Float.POSITIVE_INFINITY
        var localMaxY = Float.NEGATIVE_INFINITY
        val fm = textPaint.fontMetrics

        layoutEngine.drawWrappedSegmentsCentered(
            paint = textPaint,
            segments = segments,
            centerBaseline = centerBaseline,
            wrappedLineGapPx = wrappedGapPx,
        ) { segment, segmentBaseline ->
            val x = layoutEngine.lineX(
                paint = textPaint,
                text = segment.text,
                maxTextWidth = maxTextWidth,
                viewWidth = viewWidth,
                paddingLeft = paddingLeft,
                paddingRight = paddingRight,
                alignment = alignment,
            )
            val w = textPaint.measureText(segment.text)
            rowXs[rowIdx] = x
            rowBaselines[rowIdx] = segmentBaseline
            localMinX = min(localMinX, x)
            localMaxX = max(localMaxX, x + w)
            localMinY = min(localMinY, segmentBaseline + fm.ascent)
            localMaxY = max(localMaxY, segmentBaseline + fm.descent)
            rowIdx++
        }

        if (!localMinX.isFinite() || localMaxX <= localMinX) return
        minX = localMinX
        maxX = localMaxX
        minY = localMinY
        maxY = localMaxY

        val padX = (8f * density).roundToInt()
        val padY = (6f * density).roundToInt()
        val sampleW = (maxX - minX + padX * 2).roundToInt().coerceIn(24, MAX_SAMPLE_WIDTH)
        val sampleH = (maxY - minY + padY * 2).roundToInt().coerceIn(20, MAX_SAMPLE_HEIGHT)
        val bmp = ensureSampleBitmap(sampleW, sampleH) ?: return
        val sCanvas = sampleCanvas ?: return
        bmp.eraseColor(Color.TRANSPARENT)

        samplePaint.set(textPaint)
        samplePaint.color = Color.WHITE
        samplePaint.clearShadowLayer()
        samplePaint.shader = null
        for (i in segments.indices) {
            sCanvas.drawText(
                segments[i].text,
                rowXs[i] - minX + padX,
                rowBaselines[i] - minY + padY,
                samplePaint,
            )
        }

        val needed = sampleW * sampleH
        if (pixelBuf.size < needed) pixelBuf = IntArray(needed)
        bmp.getPixels(pixelBuf, 0, sampleW, 0, 0, sampleW, sampleH)

        var step = max(2, (2.2f * density).roundToInt())
        var hits = countHits(sampleW, sampleH, step)
        while (hits > MAX_PARTICLES && step < 12) {
            step++
            hits = countHits(sampleW, sampleH, step)
        }

        val spanX = max(1f, maxX - minX)
        val rng = Random(spec.text.hashCode())
        var y = 0
        while (y < sampleH && count < MAX_PARTICLES) {
            var x = 0
            while (x < sampleW && count < MAX_PARTICLES) {
                val a = (pixelBuf[y * sampleW + x] ushr 24) and 0xFF
                if (a >= ALPHA_THRESHOLD) {
                    val px = minX - padX + x
                    val py = minY - padY + y
                    val nx = ((px - minX) / spanX).coerceIn(0f, 1f)
                    val idx = count++
                    tx[idx] = px
                    ty[idx] = py
                    detachAt[idx] = nx * 0.56f + rng.nextFloat() * 0.12f
                    flightSpan[idx] = 0.24f + rng.nextFloat() * 0.08f
                    dx[idx] = (40f + rng.nextFloat() * 82f) * density
                    dy[idx] = -(16f + rng.nextFloat() * 54f) * density
                    sway[idx] = (rng.nextFloat() - 0.5f) * 12f * density
                    size[idx] = (1.6f + rng.nextFloat() * 1.2f) * density
                    tone[idx] = rng.nextFloat()
                    phase[idx] = rng.nextFloat() * (PI * 2.0).toFloat()
                }
                x += step
            }
            y += step
        }
    }

    private fun countHits(sampleW: Int, sampleH: Int, step: Int): Int {
        var hits = 0
        var y = 0
        while (y < sampleH) {
            var x = 0
            while (x < sampleW) {
                if (((pixelBuf[y * sampleW + x] ushr 24) and 0xFF) >= ALPHA_THRESHOLD) hits++
                x += step
            }
            y += step
        }
        return hits
    }

    private fun ensureSampleBitmap(width: Int, height: Int): Bitmap? {
        val current = sampleBitmap
        if (current != null && !current.isRecycled && current.width >= width && current.height >= height) {
            return current
        }
        current?.recycle()
        val created = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        sampleBitmap = created
        sampleCanvas = Canvas(created)
        return created
    }

    private companion object {
        private const val MAX_PARTICLES = 2400
        private const val MAX_SAMPLE_WIDTH = 1600
        private const val MAX_SAMPLE_HEIGHT = 480
        private const val ALPHA_THRESHOLD = 75
    }
}
