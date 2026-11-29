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

    fun visibility(positionMs: Long, animate: Boolean): Float = if (animate) {
        minOf((positionMs - startMs) / 450f, (endMs - positionMs) / 375f).coerceIn(0f, 1f)
    } else {
        1f
    }

    companion object {
        private const val MIN_DURATION_MS = 5_000L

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
    ) {
        val elapsedMs = positionMs - interlude.startMs
        val durationMs = interlude.endMs - interlude.startMs
        val progress = (elapsedMs.toFloat() / (durationMs - 750L)).coerceIn(0f, 1f)
        val radius = 5f * density
        val stride = 17f * density
        val halfWidth = radius + stride
        val centerX = when (alignment) {
            LyricAlignment.START -> anchorX + halfWidth
            LyricAlignment.CENTER -> anchorX
            LyricAlignment.END -> anchorX - halfWidth
        }
        if (animate) {
            val scale = 1f - 0.05f * cos(elapsedMs / 1500.0 * 2 * PI).toFloat()
            canvas.save()
            canvas.scale(scale, scale, centerX, centerY)
        }
        for (index in 0..2) {
            val light = (progress * 3f - index).coerceIn(0f, 1f)
            val brightness = light * light * (3f - 2f * light)
            paint.alpha = (255f * visibility * (0.25f + 0.75f * brightness)).roundToInt()
            canvas.drawCircle(centerX + (index - 1) * stride, centerY, radius, paint)
        }
        if (animate) canvas.restore()
    }
}
