package cn.partialy.pm.lyric

import android.util.Xml
import java.io.StringReader
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/** QQ only: safely extract XML LyricContent tracks and normalize to existing formats. */
object QQLyricParser {
    const val SOURCE_V2 = "network_music_service_qq_v2"
    const val SOURCE_LEGACY = "network_music_service_qq_legacy"
    private const val MAX_SIZE = 2 * 1024 * 1024
    private const val MAX_TIME = 86_400_000L
    private val header = Regex("""^\[(\d+),(\d+)]""")
    private val word = Regex("""\((\d+),(\d+)\)""")
    private val stamp = Regex("""\[(\d+):(\d{1,2})(?:\.(\d{1,3}))?]""")
    private val xmlLineBreak = Regex("\r\n?|\n")
    private const val LYRIC_CONTENT_ATTRIBUTE = "LyricContent"
    private fun time(value: String): Long? = value.toLongOrNull()?.takeIf { it in 0..MAX_TIME }
    private fun timestamp(m: MatchResult): Long? {
        val min = time(m.groupValues[1]) ?: return null
        val sec = time(m.groupValues[2]) ?: return null
        if (sec >= 60 || min > 1440) return null
        return (min * 60_000 + sec * 1000 + m.groupValues[3].padEnd(3, '0').toLong()).takeIf { it <= MAX_TIME }
    }
    private fun rows(raw: String) = raw.removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * 安全提取 QQ 歌词 XML 中各轨道的 LyricContent 属性：
     * - 仅允许在已知歌词标签内读取 LyricContent，拒绝 DOCTYPE/ENTITY 声明与超长输入；
     * - 不做正则属性截取，保留换行与 XML 实体解码结果。
     */
    internal fun extractXmlContents(raw: String?): List<String> {
        val text = raw?.removePrefix("\uFEFF")?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_SIZE) return emptyList()
        val upper = text.uppercase(Locale.ROOT)
        if ("<!DOCTYPE" in upper || "<!ENTITY" in upper) return emptyList()
        if (!text.startsWith("<") || !upper.contains("LYRICCONTENT")) return listOf(text)

        val parser = runCatching {
            Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                setInput(StringReader(preserveXmlLyricLineBreaks(text)))
            }
        }.getOrNull() ?: return emptyList()

        val extracted = mutableListOf<String>()
        var totalExtractedChars = 0L
        var event = runCatching { parser.eventType }.getOrDefault(XmlPullParser.END_DOCUMENT)
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val tagName = parser.name?.trim().orEmpty()
                if (tagName.startsWith("Lyric_", ignoreCase = true) || tagName.equals("LyricContent", ignoreCase = true)) {
                    val content = (0 until parser.attributeCount).firstNotNullOfOrNull { idx ->
                        if (parser.getAttributeName(idx).equals(LYRIC_CONTENT_ATTRIBUTE, ignoreCase = true)) {
                            parser.getAttributeValue(idx)
                        } else {
                            null
                        }
                    }
                    if (!content.isNullOrEmpty()) {
                        totalExtractedChars += content.length
                        if (totalExtractedChars > MAX_SIZE) return emptyList()
                        extracted += content
                    }
                }
            }
            event = runCatching { parser.next() }.getOrElse { XmlPullParser.END_DOCUMENT }
        }
        return extracted.filter { it.isNotBlank() }
    }

    // XML 会将属性中的字面换行折叠为空格。用字符引用保留断行，属性值仍由 XML 解析器读取。
    private fun preserveXmlLyricLineBreaks(xml: String): String {
        if ('\r' !in xml && '\n' !in xml) return xml

        val result = StringBuilder(xml.length)
        var copiedUntil = 0
        var cursor = 0
        while (cursor < xml.length) {
            val tagStart = xml.indexOf('<', cursor)
            if (tagStart < 0) break
            val section = when {
                xml.startsWith("<!--", tagStart) -> "<!--" to "-->"
                xml.startsWith("<![CDATA[", tagStart) -> "<![CDATA[" to "]]>"
                xml.startsWith("<?", tagStart) -> "<?" to "?>"
                else -> null
            }
            if (section != null) {
                val (opening, closing) = section
                val end = xml.indexOf(closing, tagStart + opening.length)
                if (end < 0) return xml
                cursor = end + closing.length
                continue
            }

            cursor = tagStart + 1
            while (cursor < xml.length && xml[cursor] != '>') {
                val quote = xml[cursor++]
                if (quote != '"' && quote != '\'') continue
                val valueEnd = xml.indexOf(quote, cursor)
                if (valueEnd < 0) return xml
                if (isLyricContentAttribute(xml, tagStart, cursor - 1)) {
                    result.append(xml, copiedUntil, cursor)
                    result.append(xmlLineBreak.replace(xml.substring(cursor, valueEnd), "&#10;"))
                    copiedUntil = valueEnd
                }
                cursor = valueEnd + 1
            }
        }
        if (copiedUntil == 0) return xml
        return result.append(xml, copiedUntil, xml.length).toString()
    }

    private fun isLyricContentAttribute(xml: String, tagStart: Int, quoteAt: Int): Boolean {
        var equalsAt = quoteAt - 1
        while (equalsAt > tagStart && xml[equalsAt].isWhitespace()) equalsAt--
        if (xml[equalsAt] != '=') return false
        var nameEnd = equalsAt
        while (nameEnd > tagStart + 1 && xml[nameEnd - 1].isWhitespace()) nameEnd--
        val nameStart = nameEnd - LYRIC_CONTENT_ATTRIBUTE.length
        return nameStart > tagStart + 1 && xml[nameStart - 1].isWhitespace() &&
            xml.regionMatches(nameStart, LYRIC_CONTENT_ATTRIBUTE, 0, LYRIC_CONTENT_ATTRIBUTE.length, ignoreCase = true)
    }

    private fun decodeTrackLines(raw: String?, preferQrc: Boolean): List<LyricLine> {
        val candidates = extractXmlContents(raw)
        if (candidates.isEmpty()) return emptyList()
        for (candidate in candidates) {
            val lines = if (preferQrc) qrc(candidate).ifEmpty { LyricParser.parseLrc(candidate) }
            else LyricParser.parseLrc(candidate).ifEmpty { qrc(candidate) }
            if (lines.isNotEmpty()) return lines
        }
        return emptyList()
    }

    private fun qrc(raw: String, requireTimedWord: Boolean = false): List<LyricLine> = rows(raw).mapNotNull { line ->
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
        if (requireTimedWord && words.none { it.word.isNotBlank() }) return@mapNotNull null
        val tail = body.substring(cursor)
        if (tail.isNotBlank()) {
            val ws = words.lastOrNull()?.endTime ?: start
            words += LyricWord(ws, maxOf(ws, start + duration), tail)
        }
        if (words.isEmpty() || words.all { it.word.isBlank() }) null
        else LyricLine(words, start, maxOf(start + duration, words.maxOf { it.endTime }))
    }.sortedBy { it.startTime }.toList()

    internal fun parseWordLyrics(raw: String): List<LyricLine> = extractXmlContents(raw).firstNotNullOfOrNull { text ->
        qrc(text, requireTimedWord = true).ifEmpty {
            legacyLines(text).takeIf { lines -> lines.any { it.words.size > 1 } }.orEmpty()
        }.takeIf { it.isNotEmpty() }
    }.orEmpty()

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

    fun toLrc(lines: List<LyricLine>): String = LyricParser.toLrc(lines)

    private fun track(raw: String?): List<LyricLine> = decodeTrackLines(raw, preferQrc = true)

    fun structured(format: String?, original: String?, romanization: String?, translation: String?): RawLyric? {
        if (format !in setOf("qrc", "lrc")) return null
        val raw = original.orEmpty()
        if (raw.length.toLong() + romanization.orEmpty().length + translation.orEmpty().length > MAX_SIZE) return null
        val lines = if (format == "qrc") decodeTrackLines(raw, preferQrc = true) else decodeTrackLines(raw, preferQrc = false)
        if (lines.isEmpty()) return null
        val timed = format == "qrc" && lines.any { it.hasWordTiming }
        val transLines = decodeTrackLines(translation, preferQrc = false)
        val romaLines = decodeTrackLines(romanization, preferQrc = true)
        return RawLyric(
            text = if (timed) LyricParser.toYrc(lines) else toLrc(lines),
            format = if (timed) LyricFormat.YRC else LyricFormat.LRC,
            source = SOURCE_V2,
            translatedText = transLines.takeIf { it.isNotEmpty() }?.let(::toLrc),
            romanText = romaLines.takeIf { it.isNotEmpty() }?.let(::toLrc),
        )
    }

    /** Legacy flattened tracks are untyped; keep first primary row per start. */
    fun legacy(raw: String): RawLyric? {
        val extracted = extractXmlContents(raw).firstOrNull().orEmpty()
        if (extracted.isEmpty() || extracted.length > MAX_SIZE) return null
        val lines = legacyLines(extracted)
        if (lines.isEmpty()) return null
        val timed = lines.any { it.words.size > 1 }
        return RawLyric(if (timed) LyricParser.toYrc(lines) else toLrc(lines), if (timed) LyricFormat.YRC else LyricFormat.LRC, SOURCE_LEGACY)
    }
}
