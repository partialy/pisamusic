package cn.partialy.pm.lyric

import com.google.gson.Gson
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.math.abs

private data class KrcLanguageTrackDto(
    val type: Int? = null,
    val lyricContent: List<List<String?>?>? = null,
)

private data class KrcLanguagePayloadDto(
    val content: List<KrcLanguageTrackDto>? = null,
)

internal data class TimedSecondaryEntry(
    val timeMs: Long,
    val text: String,
)

internal data class KrcLanguageTracks(
    val transRows: List<List<String>>,
    val romaRows: List<List<String>>,
) {
    fun translatedLine(rawIndex: Int): String? =
        transRows.getOrNull(rawIndex)
            ?.joinToString(separator = "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun romanLine(rawIndex: Int): String? =
        romaRows.getOrNull(rawIndex)
            ?.joinToString(separator = "")
            ?.replace(MULTI_SPACE_REGEX, " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    companion object {
        val EMPTY = KrcLanguageTracks(emptyList(), emptyList())
        private val MULTI_SPACE_REGEX = Regex("""\s+""")
    }
}

internal object SecondaryLyricAligner {
    private const val EXACT_MATCH_TOLERANCE_MS = 50L
    private const val FALLBACK_MATCH_TOLERANCE_MS = 800L
    private val gson = Gson()
    private val krcLanguageRegex = Regex("""\[language:([^\]]+)\]""", RegexOption.IGNORE_CASE)

    fun extractKrcLanguageTracks(krc: String): KrcLanguageTracks {
        val match = krcLanguageRegex.find(krc) ?: return KrcLanguageTracks.EMPTY
        val base64Raw = match.groupValues[1].replace(Regex("""\s+"""), "")
        if (base64Raw.isEmpty()) return KrcLanguageTracks.EMPTY
        return runCatching {
            val bytes = decodeBase64(base64Raw)
            val json = String(bytes, StandardCharsets.UTF_8)
            val payload = gson.fromJson(json, KrcLanguagePayloadDto::class.java) ?: return KrcLanguageTracks.EMPTY
            val contentList = payload.content ?: return KrcLanguageTracks.EMPTY

            var transRows: List<List<String>> = emptyList()
            var romaRows: List<List<String>> = emptyList()

            for (track in contentList) {
                val type = track.type ?: continue
                val rows = track.lyricContent.orEmpty().map { row ->
                    row.orEmpty().filterNotNull()
                }
                when (type) {
                    1 -> if (transRows.isEmpty()) transRows = rows
                    0 -> if (romaRows.isEmpty()) romaRows = rows
                }
            }
            KrcLanguageTracks(transRows = transRows, romaRows = romaRows)
        }.getOrDefault(KrcLanguageTracks.EMPTY)
    }

    fun attachSecondaryLrc(
        lines: List<LyricLine>,
        translatedLrc: String?,
        romanLrc: String?,
    ): List<LyricLine> {
        if (lines.isEmpty()) return lines
        var updated = lines
        val transEntries = translatedLrc
            ?.takeIf { it.isNotBlank() }
            ?.let(LyricParser::parseLrcEntries)
            .orEmpty()
        if (transEntries.isNotEmpty()) {
            updated = matchEntries(updated, transEntries, isTranslation = true)
        }
        val romaEntries = romanLrc
            ?.takeIf { it.isNotBlank() }
            ?.let(LyricParser::parseLrcEntries)
            .orEmpty()
        if (romaEntries.isNotEmpty()) {
            updated = matchEntries(updated, romaEntries, isTranslation = false)
        }
        return updated
    }

    fun mergeFromTimedLines(
        target: List<LyricLine>,
        source: List<LyricLine>,
    ): List<LyricLine> {
        if (target.isEmpty() || source.isEmpty()) return target
        if (target.size == source.size) {
            var sumDiff = 0L
            var maxDiff = 0L
            for (i in target.indices) {
                val diff = abs(target[i].startTime - source[i].startTime)
                sumDiff += diff
                if (diff > maxDiff) maxDiff = diff
            }
            if (sumDiff / target.size <= 500L && maxDiff <= 1500L) {
                return target.mapIndexed { index, line ->
                    val src = source[index]
                    val translated = src.translatedText?.trim()?.takeIf { it.isNotEmpty() } ?: line.translatedText
                    val roman = src.romanText?.trim()?.takeIf { it.isNotEmpty() } ?: line.romanText
                    line.copy(translatedText = translated, romanText = roman)
                }
            }
        }
        val transEntries = source.mapNotNull { src ->
            src.translatedText?.trim()?.takeIf { it.isNotEmpty() }?.let { TimedSecondaryEntry(src.startTime, it) }
        }
        val romaEntries = source.mapNotNull { src ->
            src.romanText?.trim()?.takeIf { it.isNotEmpty() }?.let { TimedSecondaryEntry(src.startTime, it) }
        }
        var merged = target
        if (transEntries.isNotEmpty()) merged = matchEntries(merged, transEntries, isTranslation = true)
        if (romaEntries.isNotEmpty()) merged = matchEntries(merged, romaEntries, isTranslation = false)
        return merged
    }

    private fun matchEntries(
        lines: List<LyricLine>,
        entries: List<TimedSecondaryEntry>,
        isTranslation: Boolean,
    ): List<LyricLine> {
        if (lines.isEmpty() || entries.isEmpty()) return lines
        val matched = arrayOfNulls<String>(lines.size)
        val used = BooleanArray(entries.size)

        // 第一轮：50ms 内精确/微差匹配，同时间戳按出现顺序依次消费
        for (i in lines.indices) {
            val targetTime = lines[i].startTime
            var bestIdx = -1
            var bestDiff = Long.MAX_VALUE
            for (j in entries.indices) {
                if (used[j]) continue
                val diff = abs(entries[j].timeMs - targetTime)
                if (diff <= EXACT_MATCH_TOLERANCE_MS && diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = j
                }
            }
            if (bestIdx != -1) {
                used[bestIdx] = true
                matched[i] = entries[bestIdx].text
            }
        }

        // 第二轮：800ms 容差内就近回退，且不能更接近相邻主歌词行
        for (i in lines.indices) {
            if (matched[i] != null) continue
            val targetTime = lines[i].startTime
            val prevTime = lines.getOrNull(i - 1)?.startTime
            val nextTime = lines.getOrNull(i + 1)?.startTime

            var bestIdx = -1
            var bestDiff = Long.MAX_VALUE
            for (j in entries.indices) {
                if (used[j]) continue
                val entryTime = entries[j].timeMs
                val diff = abs(entryTime - targetTime)
                val closerThanPrev = prevTime == null || diff <= abs(entryTime - prevTime)
                val closerThanNext = nextTime == null || diff <= abs(entryTime - nextTime)
                if (diff <= FALLBACK_MATCH_TOLERANCE_MS && closerThanPrev && closerThanNext && diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = j
                }
            }
            if (bestIdx != -1) {
                used[bestIdx] = true
                matched[i] = entries[bestIdx].text
            }
        }

        return lines.mapIndexed { index, line ->
            val text = matched[index] ?: return@mapIndexed line
            if (isTranslation) line.copy(translatedText = text) else line.copy(romanText = text)
        }
    }

    private fun decodeBase64(cleaned: String): ByteArray =
        runCatching { Base64.getMimeDecoder().decode(cleaned) }
            .getOrElse {
                android.util.Base64.decode(cleaned, android.util.Base64.DEFAULT)
            }
}
