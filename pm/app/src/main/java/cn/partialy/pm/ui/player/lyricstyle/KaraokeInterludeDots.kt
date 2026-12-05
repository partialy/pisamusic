package cn.partialy.pm.ui.player.lyricstyle

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.ui.player.LyricAlignment
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

internal data class KaraokeInterlude(val startMs: Long, val endMs: Long, val nextLineIndex: Int) {
    fun contains(positionMs: Long) = positionMs >= startMs && positionMs < endMs

    fun visibility(positionMs: Long, animate: Boolean): Float {
        if (!contains(positionMs)) return 0f
        if (!animate) return 1f
        val fadeIn = ((positionMs - startMs) / ENTER_DURATION_MS).coerceIn(0f, 1f)
        val fadeOut = ((endMs - positionMs) / EXIT_DURATION_MS).coerceIn(0f, 1f)
        val t = minOf(fadeIn, fadeOut)
        return t * t * (3f - 2f * t)
    }

    companion object {
        private const val MIN_DURATION_MS = 5_000L
        private const val ENTER_DURATION_MS = 480f
        private const val EXIT_DURATION_MS = 420f

        fun build(lines: List<LyricLine>, format: LyricFormat): List<KaraokeInterlude> = buildList {
            if (format == LyricFormat.NONE) return@buildList

            var sungUntilMs = 0L
            var hasConfirmedEnd = true
            for ((index, line) in lines.withIndex()) {
                val sungWords = line.words.filter { it.word.isNotBlank() }
                if (sungWords.isEmpty()) continue

                if (hasConfirmedEnd && line.startTime - sungUntilMs > MIN_DURATION_MS) {
                    add(KaraokeInterlude(sungUntilMs, line.startTime, index))
                }
                if (format == LyricFormat.LRC) break

                // 多句重叠时等待最后一段人声唱完。
                val endMs = maxOf(line.endTime, sungWords.maxOf { it.endTime })
                hasConfirmedEnd = endMs > line.startTime
                sungUntilMs = maxOf(sungUntilMs, endMs)
            }
        }
    }
}

internal sealed interface KaraokeVisualRow {
    data class Lyric(val lyricIndex: Int, val line: LyricLine) : KaraokeVisualRow
    data class Interlude(val interlude: KaraokeInterlude) : KaraokeVisualRow
}

internal data class KaraokeVisualTimeline(
    val rows: List<KaraokeVisualRow>,
    val lyricToVisualIndex: IntArray,
    val interludeVisualIndexByInterlude: Map<KaraokeInterlude, Int>,
) {
    companion object {
        val EMPTY = KaraokeVisualTimeline(emptyList(), IntArray(0), emptyMap())

        fun build(lines: List<LyricLine>, interludes: List<KaraokeInterlude>): KaraokeVisualTimeline {
            if (lines.isEmpty()) return EMPTY
            val interludeByNext = interludes.groupBy { it.nextLineIndex }
            val rows = ArrayList<KaraokeVisualRow>(lines.size + interludes.size)
            val lyricToVisual = IntArray(lines.size)
            val interludeMap = HashMap<KaraokeInterlude, Int>(interludes.size)
            for (index in lines.indices) {
                interludeByNext[index]?.forEach { interlude ->
                    interludeMap[interlude] = rows.size
                    rows.add(KaraokeVisualRow.Interlude(interlude))
                }
                lyricToVisual[index] = rows.size
                rows.add(KaraokeVisualRow.Lyric(index, lines[index]))
            }
            return KaraokeVisualTimeline(rows, lyricToVisual, interludeMap)
        }
    }
}

internal class KaraokeInterludeDots {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun draw(
        canvas: Canvas,
        interlude: KaraokeInterlude,
        positionMs: Long,
        visibility: Float,
        animate: Boolean,
        alignment: LyricAlignment,
        anchorX: Float,
        centerY: Float,
        density: Float,
        radiusPx: Float = 5.5f * density,
        stridePx: Float = 20f * density,
        colorArgb: Int = Color.WHITE,
    ) {
        val elapsedMs = positionMs - interlude.startMs
        val durationMs = (interlude.endMs - interlude.startMs).coerceAtLeast(1L)
        val progress = (elapsedMs.toFloat() / (durationMs - 650L).coerceAtLeast(1L)).coerceIn(0f, 1f)
        val radius = radiusPx
        val stride = stridePx
        val halfWidth = radius + stride
        val centerX = when (alignment) {
            LyricAlignment.START -> anchorX + halfWidth
            LyricAlignment.CENTER -> anchorX
            LyricAlignment.END -> anchorX - halfWidth
        }
        val scale = breathScale(elapsedMs, visibility, animate)
        if (scale != 1f) {
            canvas.save()
            canvas.scale(scale, scale, centerX, centerY)
        }
        paint.color = Color.rgb(Color.red(colorArgb), Color.green(colorArgb), Color.blue(colorArgb))
        for (index in 0..2) {
            val light = (progress * 3f - index).coerceIn(0f, 1f)
            val brightness = light * light * (3f - 2f * light)
            paint.alpha = (255f * visibility * (0.25f + 0.75f * brightness)).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(centerX + (index - 1) * stride, centerY, radius, paint)
        }
        if (scale != 1f) canvas.restore()
    }

    companion object {
        private const val BREATH_PERIOD_MS = 3000.0

        internal fun breathScale(elapsedMs: Long, visibility: Float, animate: Boolean): Float {
            if (!animate) return 1f
            val wave = 0.5f - 0.5f * cos(elapsedMs / BREATH_PERIOD_MS * 2.0 * PI).toFloat()
            val breath = 0.88f + 0.34f * wave
            return breath * (0.72f + 0.28f * visibility.coerceIn(0f, 1f))
        }
    }
}
