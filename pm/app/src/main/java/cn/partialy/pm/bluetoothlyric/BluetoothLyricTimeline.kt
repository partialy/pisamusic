package cn.partialy.pm.bluetoothlyric

import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricFormat

internal data class BluetoothLyricFrame(val line: String?, val next: String?, val translation: String?, val boundaryMs: Long?)

/** 一次预处理歌词，播放期间仅二分定位，不做逐字/逐帧渲染。 */
internal class BluetoothLyricTimeline private constructor(private val lines: List<Line>) {
    private data class Line(val start: Long, val end: Long, val text: String, val translation: String?)
    val size: Int get() = lines.size

    fun at(positionMs: Long, interlude: InterludeMode): BluetoothLyricFrame {
        if (lines.isEmpty()) return BluetoothLyricFrame(null, null, null, null)
        val pos = positionMs.coerceAtLeast(0)
        var lo = 0
        var hi = lines.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].start <= pos) lo = mid + 1 else hi = mid
        }
        val previous = lines.getOrNull(lo - 1)
        val next = lines.getOrNull(lo)
        if (previous != null && pos < previous.end) {
            val boundary = minOf(previous.end, next?.start ?: Long.MAX_VALUE)
            return BluetoothLyricFrame(previous.text, next?.text, previous.translation, boundary.takeIf { it < Long.MAX_VALUE })
        }
        val line = when (interlude) {
            InterludeMode.SONG -> null
            InterludeMode.MUSIC -> "♪"
            InterludeMode.LAST -> previous?.text
        }
        return BluetoothLyricFrame(line, next?.text, null, next?.start)
    }

    companion object {
        private const val INTERLUDE_THRESHOLD_MS = 5_000L
        private val CONTROL = Regex("[\\p{Cc}]+")
        private fun clean(text: String?): String? =
            text?.replace(CONTROL, " ")?.trim()?.takeIf { it.isNotEmpty() }

        fun from(content: LyricContent): BluetoothLyricTimeline {
            if (!content.hasLyrics) return BluetoothLyricTimeline(emptyList())
            val sorted = content.lines.mapNotNull { line ->
                val text = clean(line.lineText) ?: return@mapNotNull null
                val end = maxOf(line.endTime, line.words.maxOfOrNull { it.endTime } ?: line.startTime)
                Line(line.startTime.coerceAtLeast(0), end, text, clean(line.translatedText))
            }.sortedBy { it.start }
            var sungUntil = 0L
            val rows = sorted.mapIndexed { index, line ->
                val nextStart = sorted.getOrNull(index + 1)?.start
                sungUntil = maxOf(sungUntil, line.end, line.start + 1)
                // LRC 只有起点，不能推断真实间奏；逐字词只在有明确长间奏时切换为间奏显示。
                val end = when {
                    nextStart == null -> sungUntil
                    content.format == LyricFormat.LRC -> nextStart
                    nextStart - sungUntil <= INTERLUDE_THRESHOLD_MS -> nextStart
                    else -> sungUntil
                }
                line.copy(end = end.coerceAtLeast(line.start + 1))
            }
            return BluetoothLyricTimeline(rows)
        }
    }
}
