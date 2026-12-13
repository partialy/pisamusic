package cn.partialy.pm.lyric

import java.util.Locale

enum class SecondaryLyricMode(val prefValue: String) {
    TRANSLATION("translation"),
    ROMANIZATION("romanization"),
    OFF("off"),
    ;

    companion object {
        fun fromPref(raw: String?): SecondaryLyricMode =
            values().firstOrNull { it.prefValue == raw } ?: TRANSLATION
    }
}

enum class LyricFormat {
    NONE,
    LRC,
    KRC,
    YRC,
}

data class LyricWord(
    val startTime: Long,
    val endTime: Long,
    val word: String,
)

data class LyricLine(
    val words: List<LyricWord>,
    val startTime: Long,
    val endTime: Long,
    val translatedText: String? = null,
    val romanText: String? = null,
) {
    val lineText: String
        get() = words.joinToString(separator = "") { it.word }

    val hasWordTiming: Boolean
        get() = words.size > 1 || words.any { it.startTime != startTime || it.endTime != endTime }

    fun secondaryText(mode: SecondaryLyricMode): String? = when (mode) {
        SecondaryLyricMode.TRANSLATION -> translatedText?.trim()?.takeIf { it.isNotEmpty() }
        SecondaryLyricMode.ROMANIZATION -> romanText?.trim()?.takeIf { it.isNotEmpty() }
        SecondaryLyricMode.OFF -> null
    }

    companion object {
        fun message(text: String): LyricLine =
            LyricLine(
                words = listOf(LyricWord(0L, DEFAULT_MESSAGE_DURATION_MS, text)),
                startTime = 0L,
                endTime = DEFAULT_MESSAGE_DURATION_MS,
            )

        private const val DEFAULT_MESSAGE_DURATION_MS = 5_000L
    }
}

data class RawLyric(
    val text: String,
    val format: LyricFormat,
    val source: String,
    val translatedText: String? = null,
    val romanText: String? = null,
)

data class LyricContent(
    val rawText: String,
    val format: LyricFormat,
    val source: String,
    val lines: List<LyricLine>,
    val placeholderText: String? = null,
    val rawLyric: RawLyric? = null,
) {
    val hasLyrics: Boolean
        get() = placeholderText == null && lines.isNotEmpty()

    val hasWordTiming: Boolean
        get() = hasLyrics && lines.any { it.hasWordTiming }

    val hasTranslation: Boolean
        get() = hasLyrics && lines.any { !it.translatedText.isNullOrBlank() }

    val hasRomanization: Boolean
        get() = hasLyrics && lines.any { !it.romanText.isNullOrBlank() }

    val hasSecondaryLyric: Boolean
        get() = hasTranslation || hasRomanization

    fun resolveEffectiveSecondaryMode(preferred: SecondaryLyricMode): SecondaryLyricMode =
        if (!hasLyrics) SecondaryLyricMode.OFF
        else LyricParser.resolveEffectiveSecondaryMode(lines, preferred)

    val displayLines: List<LyricLine>
        get() = if (lines.isNotEmpty()) lines else listOf(LyricLine.message(placeholderText ?: NO_LYRIC_TEXT))

    companion object {
        const val NO_LYRIC_TEXT = "暂无歌词"
        const val ERROR_TEXT = "error"

        fun noLyrics(): LyricContent =
            LyricContent(
                rawText = "",
                format = LyricFormat.NONE,
                source = "none",
                lines = emptyList(),
                placeholderText = NO_LYRIC_TEXT,
            )

        fun message(text: String): LyricContent =
            LyricContent(
                rawText = "",
                format = LyricFormat.NONE,
                source = "message",
                lines = emptyList(),
                placeholderText = text,
            )
    }
}

data class CurrentLyricLine(
    val index: Int,
    val line: LyricLine,
    val progress: Float,
    val elapsedMs: Long,
    val durationMs: Long,
)

object LyricParser {
    private const val LAST_LINE_FALLBACK_DURATION_MS = 5_000L
    private val timestampRegex = Regex("""^(\d+):(\d+)(?:\.(\d+))?$""")
    private val lrcLineRegex = Regex("""((?:\[\d+:\d+(?:\.\d+)?])+)(.*)$""")
    private val lrcTimeTagRegex = Regex("""\[(\d+:\d+(?:\.\d+)?)\]""")
    private val enhancedLrcTimeTagRegex = Regex("""<(\d{1,4}:[0-5]?\d(?:\.\d{1,3})?)>""")
    private val enhancedLrcEscapedParenthesisRegex = Regex("""\\([()])""")
    private val krcHeaderRegex = Regex("""^\[(\d+),(\d+)\]""")
    private val krcWordRegex = Regex("""<(\d+),(\d+),\d+>([^<]*)""")
    private val yrcHeaderRegex = Regex("""^\[(\d+),(\d+)\]""")
    private val yrcWordRegex = Regex("""\((\d+),(\d+),\d+\)(.*?)(?=\(\d+,\d+,\d+\)|$)""")

    fun parseContent(raw: RawLyric): LyricContent {
        val text = raw.text.trim()
        if (text.isBlank() || text == LyricContent.ERROR_TEXT || text == LyricContent.NO_LYRIC_TEXT) {
            return LyricContent.noLyrics()
        }
        var lines = parseByFormat(text, raw.format)
        if (lines.isNotEmpty() && (!raw.translatedText.isNullOrBlank() || !raw.romanText.isNullOrBlank())) {
            lines = SecondaryLyricAligner.attachSecondaryLrc(lines, raw.translatedText, raw.romanText)
        }
        return if (lines.isEmpty()) {
            LyricContent.noLyrics().copy(rawLyric = raw)
        } else {
            LyricContent(
                rawText = text,
                format = raw.format,
                source = raw.source,
                lines = lines,
                rawLyric = raw,
            )
        }
    }

    fun hasSecondaryTracks(lines: List<LyricLine>): Pair<Boolean, Boolean> {
        var hasTrans = false
        var hasRoma = false
        for (line in lines) {
            if (!hasTrans && !line.translatedText.isNullOrBlank()) hasTrans = true
            if (!hasRoma && !line.romanText.isNullOrBlank()) hasRoma = true
            if (hasTrans && hasRoma) break
        }
        return hasTrans to hasRoma
    }

    fun resolveEffectiveSecondaryMode(
        lines: List<LyricLine>,
        preferred: SecondaryLyricMode,
    ): SecondaryLyricMode {
        if (preferred == SecondaryLyricMode.OFF || lines.isEmpty()) return SecondaryLyricMode.OFF
        val (hasTrans, hasRoma) = hasSecondaryTracks(lines)
        return when (preferred) {
            SecondaryLyricMode.TRANSLATION -> when {
                hasTrans -> SecondaryLyricMode.TRANSLATION
                hasRoma -> SecondaryLyricMode.ROMANIZATION
                else -> SecondaryLyricMode.OFF
            }
            SecondaryLyricMode.ROMANIZATION -> when {
                hasRoma -> SecondaryLyricMode.ROMANIZATION
                hasTrans -> SecondaryLyricMode.TRANSLATION
                else -> SecondaryLyricMode.OFF
            }
            SecondaryLyricMode.OFF -> SecondaryLyricMode.OFF
        }
    }

    internal fun parseLrcEntries(lrc: String): List<TimedSecondaryEntry> {
        val entries = mutableListOf<TimedSecondaryEntry>()
        normalizeNewlines(lrc).lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("{")) return@forEach
            val match = lrcLineRegex.matchEntire(line) ?: return@forEach
            val lyricText = match.groupValues[2].trim()
            if (lyricText.isEmpty()) return@forEach
            lrcTimeTagRegex.findAll(match.groupValues[1]).forEach { tag ->
                val time = parseTimestamp(tag.groupValues[1])
                if (time >= 0L) entries += TimedSecondaryEntry(time, lyricText)
            }
        }
        entries.sortBy { it.timeMs }
        return entries
    }

    fun parseBest(rawText: String, source: String = "unknown"): LyricContent {
        val text = rawText.trim()
        if (text.isBlank() || text == LyricContent.ERROR_TEXT || text == LyricContent.NO_LYRIC_TEXT) {
            return LyricContent.noLyrics()
        }
        val candidates = when {
            source.contains("krc", ignoreCase = true) -> listOf(LyricFormat.KRC, LyricFormat.LRC)
            source.contains("yrc", ignoreCase = true) -> listOf(LyricFormat.YRC, LyricFormat.LRC)
            looksLikeKrc(text) -> listOf(LyricFormat.KRC, LyricFormat.LRC)
            looksLikeYrc(text) -> listOf(LyricFormat.YRC, LyricFormat.LRC)
            else -> listOf(LyricFormat.LRC)
        }
        for (format in candidates) {
            val lines = parseByFormat(text, format)
            if (lines.isNotEmpty()) {
                return LyricContent(text, format, source, lines)
            }
        }
        return LyricContent.noLyrics()
    }

    fun parseLrc(lrc: String): List<LyricLine> {
        val entries = parseLrcEntries(lrc)
        return entries.mapIndexed { index, entry ->
            val endTime = entries.getOrNull(index + 1)?.timeMs ?: (entry.timeMs + LAST_LINE_FALLBACK_DURATION_MS)
            LyricLine(
                words = listOf(LyricWord(entry.timeMs, endTime, entry.text)),
                startTime = entry.timeMs,
                endTime = endTime.coerceAtLeast(entry.timeMs + 1L),
            )
        }
    }

    internal fun parseEnhancedLrc(lrc: String): List<LyricLine> {
        if (!enhancedLrcTimeTagRegex.containsMatchIn(lrc)) return emptyList()
        val groups = parseLrcEntries(lrc.removePrefix("\uFEFF")).groupBy { it.timeMs }.values.toList()
        var hasEnhancedLine = false
        val lines = groups.mapIndexedNotNull { index, group ->
            val first = group.first()
            val entry = first.copy(text = cleanEnhancedLrcText(first.text))
            val end = groups.getOrNull(index + 1)?.first()?.timeMs ?: (entry.timeMs + LAST_LINE_FALLBACK_DURATION_MS)
            val line = parseEnhancedLrcLine(entry, end)?.also { hasEnhancedLine = true } ?: run {
                val text = enhancedLrcTimeTagRegex.replace(entry.text, "").trim()
                if (text.isEmpty()) return@mapIndexedNotNull null
                LyricLine(listOf(LyricWord(entry.timeMs, end, text)), entry.timeMs, end)
            }
            val secondary = group.drop(1).mapNotNull { row ->
                val body = cleanEnhancedLrcText(row.text)
                val untagged = enhancedLrcTimeTagRegex.replace(body, "")
                untagged.trim().takeIf { it.isNotEmpty() }?.let { it to (untagged != body) }
            }
            val (text, timed) = secondary.firstOrNull() ?: return@mapIndexedNotNull line
            val translation = secondary.getOrNull(1)?.first
            // 两条副词依次为音译和翻译。只有一条时用逐字标签识别音译。
            when {
                translation != null -> line.copy(romanText = text, translatedText = translation)
                timed -> line.copy(romanText = text)
                else -> line.copy(translatedText = text)
            }
        }
        return if (hasEnhancedLine) lines else emptyList()
    }

    private fun cleanEnhancedLrcText(text: String): String =
        enhancedLrcEscapedParenthesisRegex.replace(text.removeSuffix("\\"), "$1").trimEnd()

    private fun parseEnhancedLrcLine(entry: TimedSecondaryEntry, fallbackEnd: Long): LyricLine? {
        val tags = enhancedLrcTimeTagRegex.findAll(entry.text).toList()
        if (tags.isEmpty()) return null
        val words = mutableListOf<LyricWord>()
        var start = entry.timeMs
        var cursor = 0
        for (tag in tags) {
            val end = parseTimestamp(tag.groupValues[1])
            if (end < start) return null
            val text = entry.text.substring(cursor, tag.range.first)
            if (text.isNotEmpty()) words += LyricWord(start, end, text)
            start = end
            cursor = tag.range.last + 1
        }
        val tail = entry.text.substring(cursor)
        // 只有时间标签的行尾给上一字收尾。
        if (tail.isNotBlank()) {
            words += LyricWord(start, maxOf(start + 1, fallbackEnd), tail)
        }
        if (words.none { it.word.isNotBlank() }) return null
        return LyricLine(words, entry.timeMs, maxOf(entry.timeMs + 1, start, words.last().endTime))
    }

    internal fun toLrc(lines: List<LyricLine>): String = lines.joinToString("\n") { line ->
        val time = line.startTime
        String.format(Locale.US, "[%02d:%02d.%03d]%s", time / 60_000, time / 1_000 % 60, time % 1_000, line.lineText)
    }

    internal fun toYrc(lines: List<LyricLine>): String = lines.joinToString("\n") { line ->
        val duration = (line.endTime - line.startTime).coerceAtLeast(1)
        "[${line.startTime},$duration]" + line.words.joinToString("") { word ->
            val wordDuration = (word.endTime - word.startTime).coerceAtLeast(0)
            "(${word.startTime},$wordDuration,0)${word.word}"
        }
    }

    fun parseKrc(krc: String): List<LyricLine> {
        val normalized = normalizeNewlines(krc)
        val tracks = SecondaryLyricAligner.extractKrcLanguageTracks(normalized)
        val lines = mutableListOf<LyricLine>()
        var rawTimedLineIndex = 0
        normalized.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val header = krcHeaderRegex.find(line) ?: return@forEach
            // 无论该计时行是否包含有效字块，都需要与 [language:...] lyricContent 数组下标严格对齐
            val langIndex = rawTimedLineIndex
            rawTimedLineIndex += 1
            val parsed = parseKrcLineBody(line, header) ?: return@forEach
            lines += parsed.copy(
                translatedText = tracks.translatedLine(langIndex),
                romanText = tracks.romanLine(langIndex),
            )
        }
        lines.sortBy { it.startTime }
        return lines
    }

    fun parseYrc(yrc: String): List<LyricLine> =
        normalizeNewlines(yrc)
            .lineSequence()
            .mapNotNull(::parseYrcLine)
            .sortedBy { it.startTime }
            .toList()

    fun findCurrentLine(lines: List<LyricLine>, positionMs: Long): CurrentLyricLine? {
        if (lines.isEmpty()) return null
        val safePosition = positionMs.coerceAtLeast(0L)
        var index = 0
        for (i in lines.indices) {
            if (i == lines.lastIndex || safePosition < lines[i + 1].startTime) {
                index = i
                break
            }
        }

        val current = lines[index]
        val duration = (current.endTime - current.startTime).coerceAtLeast(1L)
        val elapsed = (safePosition - current.startTime).coerceIn(0L, duration)
        return CurrentLyricLine(
            index = index,
            line = current,
            progress = (elapsed.toFloat() / duration.toFloat()).coerceIn(0f, 1f),
            elapsedMs = elapsed,
            durationMs = duration,
        )
    }

    private fun parseByFormat(text: String, format: LyricFormat): List<LyricLine> =
        when (format) {
            LyricFormat.KRC -> parseKrc(text)
            LyricFormat.YRC -> parseYrc(text)
            LyricFormat.LRC -> parseEnhancedLrc(text).ifEmpty { parseLrc(text) }
            LyricFormat.NONE -> emptyList()
        }

    private fun parseKrcLineBody(line: String, header: MatchResult): LyricLine? {
        val lineStart = header.groupValues[1].toLongOrNull() ?: return null
        val lineDuration = header.groupValues[2].toLongOrNull() ?: return null
        val wordsPart = line.substring(header.value.length)
        val words = krcWordRegex.findAll(wordsPart)
            .mapNotNull { match ->
                val offset = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val duration = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                val word = match.groupValues[3]
                if (word.isEmpty()) return@mapNotNull null
                val start = lineStart + offset
                LyricWord(start, start + duration, word)
            }
            .toList()
        if (words.isEmpty()) return null
        return LyricLine(words, lineStart, (lineStart + lineDuration).coerceAtLeast(words.maxOf { it.endTime }))
    }

    private fun parseYrcLine(raw: String): LyricLine? {
        val line = raw.trim()
        if (line.isEmpty()) return null
        val header = yrcHeaderRegex.find(line) ?: return null
        val lineStart = header.groupValues[1].toLongOrNull() ?: return null
        val lineDuration = header.groupValues[2].toLongOrNull() ?: return null
        val wordsPart = line.substring(header.value.length)
        val words = yrcWordRegex.findAll(wordsPart)
            .mapNotNull { match ->
                val start = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val duration = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                val word = match.groupValues[3]
                if (word.isEmpty()) return@mapNotNull null
                LyricWord(start, start + duration, word)
            }
            .toList()
        if (words.isEmpty()) return null
        return LyricLine(words, lineStart, (lineStart + lineDuration).coerceAtLeast(words.maxOf { it.endTime }))
    }

    private fun parseTimestamp(ts: String): Long {
        val match = timestampRegex.matchEntire(ts) ?: return -1L
        val minutes = match.groupValues[1].toLongOrNull() ?: return -1L
        val seconds = match.groupValues[2].toLongOrNull() ?: return -1L
        val millis = match.groupValues.getOrNull(3)
            ?.takeIf { it.isNotBlank() }
            ?.padEnd(3, '0')
            ?.take(3)
            ?.toLongOrNull()
            ?: 0L
        return minutes * 60_000L + seconds * 1_000L + millis
    }

    private fun normalizeNewlines(text: String): String =
        text
            .replace("""\\r\\n""", "\n")
            .replace("""\\n""", "\n")
            .replace("\r\n", "\n")

    private fun looksLikeKrc(text: String): Boolean =
        normalizeNewlines(text).lineSequence().any { line ->
            krcHeaderRegex.containsMatchIn(line.trim()) && krcWordRegex.containsMatchIn(line)
        }

    private fun looksLikeYrc(text: String): Boolean =
        normalizeNewlines(text).lineSequence().any { line ->
            yrcHeaderRegex.containsMatchIn(line.trim()) && yrcWordRegex.containsMatchIn(line)
        }
}
