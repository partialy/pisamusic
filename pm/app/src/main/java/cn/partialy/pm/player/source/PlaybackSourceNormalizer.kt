package cn.partialy.pm.player.source

import android.icu.text.Transliterator
import java.text.Normalizer
import java.util.Locale

fun interface TraditionalToSimplifiedConverter {
    fun convert(input: String): String
}

object AndroidIcuTraditionalConverter : TraditionalToSimplifiedConverter {
    private val transliterator: Transliterator? by lazy {
        runCatching { Transliterator.getInstance("Traditional-Simplified") }.getOrNull()
    }

    override fun convert(input: String): String {
        if (input.isEmpty()) return input
        return runCatching { transliterator?.transliterate(input) ?: input }.getOrDefault(input)
    }
}

enum class VersionToken {
    LIVE,
    DJ,
    REMIX,
    INSTRUMENTAL,
    COVER,
    SPEED,
    RE_RECORDED,
}

data class NormalizedTrackTitle(
    val raw: String,
    val baseTitle: String,
    val versionTokens: Set<VersionToken>,
    val isShortTitle: Boolean,
    val featuredArtists: Set<String> = emptySet(),
    val partNumberTokens: Set<String> = emptySet(),
    val lowConfidenceCore: String? = null,
)

class PlaybackSourceNormalizer(
    private val converter: TraditionalToSimplifiedConverter = AndroidIcuTraditionalConverter,
) {
    fun normalizeText(input: String): String {
        if (input.isBlank()) return ""
        val nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC)
        val simplified = converter.convert(nfkc)
        return simplified.lowercase(Locale.ROOT).trim()
    }

    fun cleanTokensText(input: String): String {
        val normalized = normalizeText(input)
        if (normalized.isEmpty()) return ""
        return PUNCT_AND_SPACE_REGEX.replace(normalized, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    /** 仅去除空格用于同字母/韩文序列空格差异比对（如 mc 몽 ↔ mc몽），绝不移除分隔符。 */
    fun compactKey(normalizedText: String): String =
        normalizedText.replace(" ", "").trim()

    fun detectVersionTokens(text: String): Set<VersionToken> {
        val normalized = normalizeText(text)
        if (normalized.isBlank()) return emptySet()
        return detectVersionTokensNormalized(normalized)
    }

    fun extractPartTokens(text: String): Set<String> {
        val normalized = normalizeText(text)
        if (normalized.isBlank()) return emptySet()
        val tokens = LinkedHashSet<String>()
        PART_VOL_REGEX.findAll(normalized).forEach { match ->
            val kind = match.groupValues[1].lowercase(Locale.ROOT)
            val num = match.groupValues[2]
            val canonicalKind = if (kind.startsWith("v")) "vol" else "part"
            tokens.add("$canonicalKind:$num")
        }
        return tokens
    }

    fun normalizeTitle(rawTitle: String): NormalizedTrackTitle {
        val normalized = normalizeText(rawTitle)
        val foundTokens = LinkedHashSet<VersionToken>()
        val foundParts = LinkedHashSet<String>()
        val foundFeatured = LinkedHashSet<String>()
        var hasCrossScriptUnknownBracket = false

        val withoutBrackets = BRACKET_REGEX.replace(normalized) { match ->
            val inner = match.groupValues[1].trim()
            val featInBracket = extractFeatFromSegment(inner)
            if (featInBracket != null) {
                foundFeatured.addAll(normalizeArtists(featInBracket))
                " "
            } else {
                val bracketTokens = detectVersionTokensNormalized(inner)
                val bracketParts = extractPartTokensFromNormalized(inner)
                foundParts.addAll(bracketParts)
                if (bracketTokens.isNotEmpty() || bracketParts.isNotEmpty()) {
                    foundTokens.addAll(bracketTokens)
                    " "
                } else if (isNeutralBracketText(inner)) {
                    " "
                } else {
                    hasCrossScriptUnknownBracket = true
                    " $inner "
                }
            }
        }

        // 剥离非括号内的后缀 Feat（如 "Title feat. Artist"）
        var mainWithoutFeat = withoutBrackets
        val trailingFeatMatch = TRAILING_FEAT_REGEX.find(mainWithoutFeat)
        if (trailingFeatMatch != null) {
            val featSegment = trailingFeatMatch.groupValues[1].trim()
            if (featSegment.isNotEmpty()) {
                foundFeatured.addAll(normalizeArtists(featSegment))
            }
            mainWithoutFeat = mainWithoutFeat.removeRange(trailingFeatMatch.range)
        }

        val tokensFromMain = detectVersionTokensNormalized(mainWithoutFeat)
        foundTokens.addAll(tokensFromMain)
        foundParts.addAll(extractPartTokensFromNormalized(mainWithoutFeat))

        var base = mainWithoutFeat
        if (tokensFromMain.isNotEmpty()) {
            base = TRAILING_VERSION_REGEX.replace(base, " ")
        }
        base = NEUTRAL_TRAILING_REGEX.replace(base, " ")
        base = cleanCollapsed(base)

        val lowConfidenceCore = if (hasCrossScriptUnknownBracket) {
            computeLowConfidenceCore(normalized, base)
        } else {
            null
        }

        val compact = base.replace(" ", "")
        val hasCjk = compact.any { it.isCjk() }
        val isShort = if (compact.isEmpty()) {
            true
        } else if (hasCjk) {
            compact.length <= 2
        } else {
            compact.length <= 3
        }

        return NormalizedTrackTitle(
            raw = rawTitle,
            baseTitle = base,
            versionTokens = foundTokens,
            isShortTitle = isShort,
            featuredArtists = foundFeatured,
            partNumberTokens = foundParts,
            lowConfidenceCore = lowConfidenceCore,
        )
    }

    fun normalizeArtists(rawArtist: String): Set<String> {
        val normalized = normalizeText(rawArtist)
        if (normalized.isEmpty()) return emptySet()
        val protected = normalized.replace("r&b", "__rnb_token__")
        val parts = ARTIST_SPLIT_REGEX.split(protected)
        val result = LinkedHashSet<String>()
        for (part in parts) {
            val restored = part.replace("__rnb_token__", "r&b")
            val cleaned = PUNCT_AND_SPACE_REGEX.replace(restored, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
            if (cleaned.isNotEmpty()) {
                result.add(cleaned)
            }
        }
        return result
    }

    fun normalizeArtistList(rawArtists: List<String>): List<String> {
        val result = ArrayList<String>(rawArtists.size)
        val seen = LinkedHashSet<String>()
        for (raw in rawArtists) {
            for (item in normalizeArtists(raw)) {
                if (seen.add(item)) {
                    result.add(item)
                }
            }
        }
        return result
    }

    fun extractFeaturedArtistsFromSuffix(suffix: String?): Set<String> {
        val normalized = suffix?.let(::normalizeText)?.takeIf { it.isNotBlank() } ?: return emptySet()
        val collected = LinkedHashSet<String>()
        BRACKET_REGEX.findAll(normalized).forEach { match ->
            extractFeatFromSegment(match.groupValues[1].trim())?.let { seg ->
                collected.addAll(normalizeArtists(seg))
            }
        }
        val withoutBrackets = BRACKET_REGEX.replace(normalized, " ").trim()
        extractFeatFromSegment(withoutBrackets)?.let { seg ->
            collected.addAll(normalizeArtists(seg))
        }
        return collected
    }

    private fun computeLowConfidenceCore(normalized: String, fullBase: String): String? {
        val mainOnly = BRACKET_REGEX.replace(normalized, " ")
        val mainWithoutFeat = TRAILING_FEAT_REGEX.replace(mainOnly, " ")
        val stripped = cleanCollapsed(TRAILING_VERSION_REGEX.replace(NEUTRAL_TRAILING_REGEX.replace(mainWithoutFeat, " "), " "))
        if (stripped.isBlank() || stripped == fullBase) return null
        val compact = stripped.replace(" ", "")
        val hasCjk = compact.any { it.isCjk() }
        val short = if (hasCjk) compact.length <= 2 else compact.length <= 3
        if (short) return null
        // 仅当括号内容与主体存在跨文字系统差异（例如韩文主体 + 中文/英文括号译名）时生成低置信核
        val mainScripts = scriptFamiliesOf(stripped)
        var bracketScripts = emptySet<String>()
        BRACKET_REGEX.findAll(normalized).forEach { match ->
            val inner = match.groupValues[1].trim()
            if (extractFeatFromSegment(inner) == null &&
                detectVersionTokensNormalized(inner).isEmpty() &&
                extractPartTokensFromNormalized(inner).isEmpty() &&
                !isNeutralBracketText(inner)
            ) {
                bracketScripts = bracketScripts + scriptFamiliesOf(inner)
            }
        }
        val crossScript = mainScripts.isNotEmpty() && bracketScripts.isNotEmpty() && mainScripts != bracketScripts
        return if (crossScript) stripped else null
    }

    private fun scriptFamiliesOf(text: String): Set<String> {
        val set = LinkedHashSet<String>()
        for (ch in text) {
            when {
                ch.isHangul() -> set.add("hangul")
                ch.isCjk() -> set.add("cjk")
                ch in 'a'..'z' -> set.add("latin")
                ch.isKana() -> set.add("kana")
            }
        }
        return set
    }

    private fun extractFeatFromSegment(segment: String): String? {
        val match = SEGMENT_FEAT_REGEX.matchEntire(segment.trim()) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotEmpty() }
    }

    private fun cleanCollapsed(text: String): String =
        PUNCT_AND_SPACE_REGEX.replace(text, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

    private fun detectVersionTokensNormalized(text: String): Set<VersionToken> {
        if (text.isBlank()) return emptySet()
        val tokens = LinkedHashSet<VersionToken>()
        if (LIVE_REGEX.containsMatchIn(text)) tokens.add(VersionToken.LIVE)
        if (DJ_REGEX.containsMatchIn(text)) tokens.add(VersionToken.DJ)
        if (REMIX_REGEX.containsMatchIn(text)) tokens.add(VersionToken.REMIX)
        if (INSTRUMENTAL_REGEX.containsMatchIn(text)) tokens.add(VersionToken.INSTRUMENTAL)
        if (COVER_REGEX.containsMatchIn(text)) tokens.add(VersionToken.COVER)
        if (SPEED_REGEX.containsMatchIn(text)) tokens.add(VersionToken.SPEED)
        if (RE_RECORDED_REGEX.containsMatchIn(text)) tokens.add(VersionToken.RE_RECORDED)
        return tokens
    }

    private fun extractPartTokensFromNormalized(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        val tokens = LinkedHashSet<String>()
        PART_VOL_REGEX.findAll(text).forEach { match ->
            val kind = match.groupValues[1].lowercase(Locale.ROOT)
            val num = match.groupValues[2]
            val canonicalKind = if (kind.startsWith("v")) "vol" else "part"
            tokens.add("$canonicalKind:$num")
        }
        return tokens
    }

    private fun isNeutralBracketText(inner: String): Boolean {
        val compact = PUNCT_AND_SPACE_REGEX.replace(inner, " ").replace(MULTI_SPACE_REGEX, " ").trim()
        return compact in NEUTRAL_BRACKET_WORDS
    }

    private fun Char.isCjk(): Boolean =
        this in '\u4e00'..'\u9fff' || this in '\u3400'..'\u4dbf'

    private fun Char.isHangul(): Boolean =
        this in '\uac00'..'\ud7af' || this in '\u1100'..'\u11ff' || this in '\u3130'..'\u318f'

    private fun Char.isKana(): Boolean =
        this in '\u3040'..'\u309f' || this in '\u30a0'..'\u30ff'

    private companion object {
        val BRACKET_REGEX = Regex("""[（(\[【]([^)）\]】]*)[)）\]】]""")
        val PUNCT_AND_SPACE_REGEX = Regex("""[^\p{L}\p{N}]+""")
        val MULTI_SPACE_REGEX = Regex("""\s+""")

        val SEGMENT_FEAT_REGEX = Regex("""^(?:feat\.?|ft\.?|featuring)\s+(.+)$""")
        val TRAILING_FEAT_REGEX = Regex("""(?:\s+|-)(?:feat\.?|ft\.?|featuring)\s+(.+)$""")
        val PART_VOL_REGEX = Regex("""\b(part|pt|vol)\.?\s*(\d+)\b""")

        val LIVE_REGEX = Regex("""(?:^|\b)live(?:\b|$)|现场|演唱會|演唱会|concert""")
        val DJ_REGEX = Regex("""(?:^|\b)dj(?:\b|$)|电音版|慢摇|串烧""")
        val REMIX_REGEX = Regex("""(?:^|\b)remix(?:\b|$)|混音|重混""")
        val INSTRUMENTAL_REGEX = Regex("""伴奏|纯音乐|消音|(?:^|\b)(?:instrumental|inst|off\s*vocal|karaoke|ktv)(?:\b|$)""")
        val COVER_REGEX = Regex("""翻唱|(?:^|\b)cover(?:\b|$)""")
        val SPEED_REGEX = Regex("""加速版?|慢速版?|倍速|(?:^|\b)(?:speed\s*up|sped\s*up|slowed|nightcore)(?:\b|$)""")
        val RE_RECORDED_REGEX = Regex("""重录|新版|(?:^|\b)(?:re-?recorded|taylor'?s\s+version)(?:\b|$)""")

        val TRAILING_VERSION_REGEX = Regex(
            """(?:\s+|-)(?:live|dj|remix|instrumental|inst|off\s*vocal|cover|speed\s*up|sped\s*up|slowed|nightcore|re-?recorded|现场|演唱会|混音|伴奏|纯音乐|翻唱|加速版?|慢速版?|重录)\s*$""",
        )
        val NEUTRAL_TRAILING_REGEX = Regex(
            """(?:\s+|-)(?:专辑版|官方版|完整版|original(?:\s+mix)?|album\s+version)\s*$""",
        )
        val NEUTRAL_BRACKET_WORDS = setOf(
            "专辑版", "官方版", "完整版", "高清", "无损", "hq", "sq", "original", "album version", "official",
        )

        val ARTIST_SPLIT_REGEX = Regex(
            """(?:\s*[/、,;；×]\s*|\s+(?:feat\.?|ft\.?|featuring|with|and|x)\s+|\s*&\s*)""",
        )
    }
}
