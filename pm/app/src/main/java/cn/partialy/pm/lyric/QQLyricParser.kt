package cn.partialy.pm.lyric

import java.util.Locale

/** QQ only: preserve independent QRC tracks and normalize to existing formats. */
object QQLyricParser {
    const val SOURCE_V2 = "network_music_service_qq_v2"
    const val SOURCE_LEGACY = "network_music_service_qq_legacy"
    private const val MAX_SIZE = 2 * 1024 * 1024
    private const val MAX_TIME = 86_400_000L
    private val header = Regex("""^\[(\d+),(\d+)]""")
    private val word = Regex("""\((\d+),(\d+)\)""")
    private val stamp = Regex("""\[(\d+):(\d{1,2})(?:\.(\d{1,3}))?]""")
    private fun time(value: String): Long? = value.toLongOrNull()?.takeIf { it in 0..MAX_TIME }
    private fun timestamp(m: MatchResult): Long? {
        val min = time(m.groupValues[1]) ?: return null
        val sec = time(m.groupValues[2]) ?: return null
        if (sec >= 60 || min > 1440) return null
        return (min * 60_000 + sec * 1000 + m.groupValues[3].padEnd(3, '0').toLong()).takeIf { it <= MAX_TIME }
    }
    private fun rows(raw: String) = raw.removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
    private fun qrc(raw: String): List<LyricLine> = rows(raw).mapNotNull { line ->
        val h = header.find(line) ?: return@mapNotNull null
        val start = time(h.groupValues[1]) ?: return@mapNotNull null
        val duration = time(h.groupValues[2]) ?: return@mapNotNull null
        if (start + duration > MAX_TIME) return@mapNotNull null
        val body = line.substring(h.value.length)
        val words = mutableListOf<LyricWord>()
        var cursor = 0
        for (m in word.findAll(body)) {
            val text = body.substring(cursor, m.range.first)
            cursor = m.range.last + 1
            val ws = time(m.groupValues[1]) ?: continue
            val wd = time(m.groupValues[2]) ?: continue
            if (text.isNotEmpty() && ws + wd <= MAX_TIME) words += LyricWord(ws, ws + wd, text)
        }
        val tail = body.substring(cursor)
        if (tail.isNotBlank()) {
            val ws = words.lastOrNull()?.endTime ?: start
            words += LyricWord(ws, maxOf(ws, start + duration), tail)
        }
        if (words.isEmpty() || words.all { it.word.isBlank() }) null
        else LyricLine(words, start, maxOf(start + duration, words.maxOf { it.endTime }))
    }.sortedBy { it.startTime }.toList()
    private fun legacyLines(raw: String): List<LyricLine> {
        val result = rows(raw).mapNotNull { line ->
            val tags = stamp.findAll(line).toList()
            if (tags.isEmpty() || tags.first().range.first != 0) return@mapNotNull null
            val start = timestamp(tags.first()) ?: return@mapNotNull null
            val words = mutableListOf<LyricWord>()
            tags.forEachIndexed { i, tag ->
                val ws = timestamp(tag) ?: return@forEachIndexed
                val next = tags.getOrNull(i + 1)
                val text = word.replace(line.substring(tag.range.last + 1, next?.range?.first ?: line.length), "")
                val end = next?.let(::timestamp) ?: ws
                if (text.isNotEmpty() && end >= ws) words += LyricWord(ws, end, text)
            }
            if (words.isEmpty() || words.all { it.word.isBlank() }) null
            else LyricLine(words, start, maxOf(start, words.maxOf { it.endTime }))
        }.distinctBy { it.startTime }.sortedBy { it.startTime }.toList()
        return result.mapIndexed { i, row ->
            val end = if (row.endTime > row.startTime) row.endTime else result.getOrNull(i+1)?.startTime ?: row.startTime+5000
            row.copy(endTime = end, words = row.words.map { if (it.endTime == it.startTime) it.copy(endTime = maxOf(it.startTime,end)) else it })
        }
    }
    fun toLrc(lines: List<LyricLine>): String = lines.joinToString("\n") { line ->
        val t = line.startTime
        String.format(Locale.US, "[%02d:%02d.%03d]%s", t/60000, t/1000%60, t%1000, line.lineText)
    }
    private fun toYrc(lines: List<LyricLine>): String = lines.joinToString("\n") { line ->
        "[" + line.startTime + "," + (line.endTime-line.startTime).coerceAtLeast(1) + "]" +
            line.words.joinToString("") { "(" + it.startTime + "," + (it.endTime-it.startTime).coerceAtLeast(0) + ",0)" + it.word }
    }
    private fun track(raw: String): List<LyricLine> = qrc(raw).ifEmpty { LyricParser.parseLrc(raw) }
    fun structured(format: String?, original: String?, romanization: String?, translation: String?): RawLyric? {
        if (format !in setOf("qrc", "lrc")) return null
        val raw = original.orEmpty()
        if (raw.length.toLong()+romanization.orEmpty().length+translation.orEmpty().length > MAX_SIZE) return null
        val lines = if (format == "qrc") track(raw) else LyricParser.parseLrc(raw)
        if (lines.isEmpty()) return null
        val timed = format == "qrc" && lines.any { it.hasWordTiming }
        return RawLyric(if (timed) toYrc(lines) else toLrc(lines), if (timed) LyricFormat.YRC else LyricFormat.LRC, SOURCE_V2,
            translatedText = toLrc(track(translation.orEmpty())), romanText = toLrc(track(romanization.orEmpty())))
    }
    /** Legacy flattened tracks are untyped; keep first primary row per start. */
    fun legacy(raw: String): RawLyric? {
        if (raw.length > MAX_SIZE) return null
        val lines = legacyLines(raw)
        if (lines.isEmpty()) return null
        val timed = lines.any { it.words.size > 1 }
        return RawLyric(if (timed) toYrc(lines) else toLrc(lines), if (timed) LyricFormat.YRC else LyricFormat.LRC, SOURCE_LEGACY)
    }
}
