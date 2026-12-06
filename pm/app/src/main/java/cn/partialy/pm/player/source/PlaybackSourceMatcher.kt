package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongInfo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class PlaybackSourceMatcher(
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
) {
    fun scoreCandidate(
        origin: SongInfo,
        candidate: PlaybackMatchCandidate,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): ScoredMatchCandidate? {
        val originTitle = normalizer.normalizeTitle(origin.name)
        val candTitle = normalizer.normalizeTitle(candidate.title)
        if (originTitle.baseTitle.isEmpty() || candTitle.baseTitle.isEmpty()) return null

        val originTokens = originTitle.versionTokens
        val candTokens = candTitle.versionTokens

        // 强版本冲突（DJ/Remix/伴奏/翻唱仅单方存在）直接拒绝
        for (strong in STRONG_CONFLICT_TOKENS) {
            if ((strong in originTokens) != (strong in candTokens)) {
                return null
            }
        }

        val originDuration = origin.duration?.takeIf { it > 0 }
            ?: origin.durationMs?.takeIf { it > 0L }?.let { (it / 1000L).toInt().coerceAtLeast(1) }
        val candDuration = candidate.durationSec?.takeIf { it > 0 }
        val bothDurationKnown = originDuration != null && candDuration != null
        val durationDiff = if (bothDurationKnown) abs(originDuration - candDuration) else null

        val liveDiff = (VersionToken.LIVE in originTokens) != (VersionToken.LIVE in candTokens)
        if (liveDiff && !bothDurationKnown) {
            return null
        }

        if (bothDurationKnown && durationDiff!! > maxDurationDiffSec) {
            return null
        }

        if ((originTitle.isShortTitle || candTitle.isShortTitle) && originTitle.baseTitle != candTitle.baseTitle) {
            return null
        }

        val originArtists = normalizer.normalizeArtists(origin.artist)
        val candArtists = normalizer.normalizeArtists(candidate.artist)
        if (originArtists.isEmpty() || candArtists.isEmpty()) return null

        if (!bothDurationKnown) {
            if (originTitle.baseTitle != candTitle.baseTitle) return null
            if (originArtists != candArtists) return null
            if (originTokens != candTokens) return null
        }

        val titleSim = textSimilarity(originTitle.baseTitle, candTitle.baseTitle)
        if (titleSim < TITLE_HARD_MIN) return null

        val artistSim = artistSetSimilarity(originArtists, candArtists)
        if (artistSim < ARTIST_HARD_MIN) return null

        val originAlbum = origin.album?.let(normalizer::cleanTokensText)?.takeIf { it.isNotEmpty() }
        val candAlbum = candidate.album?.let(normalizer::cleanTokensText)?.takeIf { it.isNotEmpty() }
        val albumSim = if (originAlbum != null && candAlbum != null) {
            textSimilarity(originAlbum, candAlbum)
        } else {
            null
        }

        val durationSim = if (durationDiff != null) {
            if (maxDurationDiffSec == 0) {
                if (durationDiff == 0) 1.0 else 0.0
            } else {
                (1.0 - durationDiff.toDouble() / maxDurationDiffSec.toDouble()).coerceIn(0.0, 1.0)
            }
        } else {
            null
        }

        var weightedSum = titleSim * WEIGHT_TITLE + artistSim * WEIGHT_ARTIST
        var totalWeight = WEIGHT_TITLE + WEIGHT_ARTIST
        if (durationSim != null) {
            weightedSum += durationSim * WEIGHT_DURATION
            totalWeight += WEIGHT_DURATION
        }
        if (albumSim != null) {
            weightedSum += albumSim * WEIGHT_ALBUM
            totalWeight += WEIGHT_ALBUM
        }

        val finalScore = weightedSum / totalWeight
        if (finalScore < minMatchScore) return null

        return ScoredMatchCandidate(
            candidate = candidate,
            score = finalScore,
            titleSim = titleSim,
            artistSim = artistSim,
            durationDiffSec = durationDiff,
            sameVersionClass = originTokens == candTokens,
        )
    }

    fun rankCandidates(
        origin: SongInfo,
        candidates: List<PlaybackMatchCandidate>,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): List<ScoredMatchCandidate> {
        return candidates
            .mapIndexedNotNull { index, item ->
                val withIndex = if (item.searchIndex == index) item else item.copy(searchIndex = index)
                scoreCandidate(origin, withIndex, minMatchScore, maxDurationDiffSec)
            }
            .sortedWith(
                compareByDescending<ScoredMatchCandidate> { it.sameVersionClass }
                    .thenByDescending { it.score }
                    .thenBy { it.durationDiffSec ?: Int.MAX_VALUE }
                    .thenBy { it.candidate.searchIndex }
                    .thenBy { it.candidate.stableId },
            )
    }

    internal fun artistSetSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val forward = a.sumOf { itemA -> b.maxOf { itemB -> textSimilarity(itemA, itemB) } } / a.size.toDouble()
        val backward = b.sumOf { itemB -> a.maxOf { itemA -> textSimilarity(itemB, itemA) } } / b.size.toDouble()
        return (forward + backward) / 2.0
    }

    internal fun textSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val lev = normalizedLevenshtein(a, b)
        val jw = jaroWinkler(a, b)
        return 0.6 * lev + 0.4 * jw
    }

    private fun normalizedLevenshtein(a: String, b: String): Double {
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 1.0
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return 1.0 - dp[b.length].toDouble() / maxLen.toDouble()
    }

    private fun jaroWinkler(s1: String, s2: String): Double {
        if (s1 == s2) return 1.0
        val len1 = s1.length
        val len2 = s2.length
        if (len1 == 0 || len2 == 0) return 0.0

        val matchDistance = max(0, max(len1, len2) / 2 - 1)
        val s1Matches = BooleanArray(len1)
        val s2Matches = BooleanArray(len2)
        var matches = 0

        for (i in 0 until len1) {
            val start = max(0, i - matchDistance)
            val end = min(i + matchDistance + 1, len2)
            for (j in start until end) {
                if (s2Matches[j]) continue
                if (s1[i] != s2[j]) continue
                s1Matches[i] = true
                s2Matches[j] = true
                matches++
                break
            }
        }
        if (matches == 0) return 0.0

        var t = 0
        var k = 0
        for (i in 0 until len1) {
            if (!s1Matches[i]) continue
            while (!s2Matches[k]) k++
            if (s1[i] != s2[k]) t++
            k++
        }
        val m = matches.toDouble()
        val jaro = (m / len1 + m / len2 + (m - t / 2.0) / m) / 3.0

        var prefix = 0
        val maxPrefix = min(4, min(len1, len2))
        while (prefix < maxPrefix && s1[prefix] == s2[prefix]) {
            prefix++
        }
        return jaro + prefix * 0.1 * (1.0 - jaro)
    }

    companion object {
        const val MATCHER_VERSION = 1
        private const val TITLE_HARD_MIN = 0.85
        private const val ARTIST_HARD_MIN = 0.90
        private const val WEIGHT_TITLE = 0.50
        private const val WEIGHT_ARTIST = 0.30
        private const val WEIGHT_DURATION = 0.15
        private const val WEIGHT_ALBUM = 0.05

        private val STRONG_CONFLICT_TOKENS = setOf(
            VersionToken.DJ,
            VersionToken.REMIX,
            VersionToken.INSTRUMENTAL,
            VersionToken.COVER,
        )
    }
}
