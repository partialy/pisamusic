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
}

data class NormalizedTrackTitle(
    val raw: String,
    val baseTitle: String,
    val versionTokens: Set<VersionToken>,
    val isShortTitle: Boolean,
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

    fun normalizeTitle(rawTitle: String): NormalizedTrackTitle {
        val normalized = normalizeText(rawTitle)
        val foundTokens = LinkedHashSet<VersionToken>()

        val withoutBrackets = BRACKET_REGEX.replace(normalized) { match ->
            val inner = match.groupValues[1].trim()
            val bracketTokens = detectVersionTokens(inner)
            if (bracketTokens.isNotEmpty()) {
                foundTokens.addAll(bracketTokens)
                " "
            } else if (isNeutralBracketText(inner)) {
                " "
            } else {
                " $inner "
            }
        }

        val tokensFromMain = detectVersionTokens(withoutBrackets)
        foundTokens.addAll(tokensFromMain)

        var base = withoutBrackets
        if (tokensFromMain.isNotEmpty()) {
            base = TRAILING_VERSION_REGEX.replace(base, " ")
        }
        base = NEUTRAL_TRAILING_REGEX.replace(base, " ")
        base = PUNCT_AND_SPACE_REGEX.replace(base, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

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

    private fun detectVersionTokens(text: String): Set<VersionToken> {
        if (text.isBlank()) return emptySet()
        val tokens = LinkedHashSet<VersionToken>()
        if (LIVE_REGEX.containsMatchIn(text)) tokens.add(VersionToken.LIVE)
        if (DJ_REGEX.containsMatchIn(text)) tokens.add(VersionToken.DJ)
        if (REMIX_REGEX.containsMatchIn(text)) tokens.add(VersionToken.REMIX)
        if (INSTRUMENTAL_REGEX.containsMatchIn(text)) tokens.add(VersionToken.INSTRUMENTAL)
        if (COVER_REGEX.containsMatchIn(text)) tokens.add(VersionToken.COVER)
        return tokens
    }

    private fun isNeutralBracketText(inner: String): Boolean {
        val compact = PUNCT_AND_SPACE_REGEX.replace(inner, " ").replace(MULTI_SPACE_REGEX, " ").trim()
        return compact in NEUTRAL_BRACKET_WORDS
    }

    private fun Char.isCjk(): Boolean =
        this in '\u4e00'..'\u9fff' || this in '\u3400'..'\u4dbf'

    private companion object {
        val BRACKET_REGEX = Regex("""[（(\[【]([^)）\]】]*)[)）\]】]""")
        val PUNCT_AND_SPACE_REGEX = Regex("""[^\p{L}\p{N}]+""")
        val MULTI_SPACE_REGEX = Regex("""\s+""")

        val LIVE_REGEX = Regex("""(?:^|\b)live(?:\b|$)|现场|演唱會|演唱会|concert""")
        val DJ_REGEX = Regex("""(?:^|\b)dj(?:\b|$)|电音版|慢摇|串烧""")
        val REMIX_REGEX = Regex("""(?:^|\b)remix(?:\b|$)|混音|重混""")
        val INSTRUMENTAL_REGEX = Regex("""伴奏|纯音乐|消音|(?:^|\b)(?:instrumental|inst|off\s*vocal|karaoke|ktv)(?:\b|$)""")
        val COVER_REGEX = Regex("""翻唱|(?:^|\b)cover(?:\b|$)""")

        val TRAILING_VERSION_REGEX = Regex(
            """(?:\s+|-)(?:live|dj|remix|instrumental|inst|off\s*vocal|cover|现场|演唱会|混音|伴奏|纯音乐|翻唱)\s*$""",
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
