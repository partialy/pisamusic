package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongInfo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class RejectedMatchCandidate(
    val candidate: PlaybackMatchCandidate,
    val reason: String,
    val titleSim: Double? = null,
    val artistSim: Double? = null,
    val durationDiffSec: Int? = null,
    val score: Double? = null,
)

sealed interface MatchCandidateEvaluation {
    data class Qualified(val scored: ScoredMatchCandidate) : MatchCandidateEvaluation
    data class Rejected(val rejected: RejectedMatchCandidate) : MatchCandidateEvaluation
}

data class RankedMatchDiagnostics(
    val qualified: List<ScoredMatchCandidate>,
    val rejected: List<RejectedMatchCandidate>,
)

class PlaybackSourceMatcher(
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
) {
    fun evaluateCandidate(
        origin: SongInfo,
        candidate: PlaybackMatchCandidate,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): MatchCandidateEvaluation {
        val originTitle = normalizer.normalizeTitle(origin.name)
        val candTitle = normalizer.normalizeTitle(candidate.title)
        if (originTitle.baseTitle.isEmpty() || candTitle.baseTitle.isEmpty()) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(candidate = candidate, reason = "empty_title"),
            )
        }

        val originTokens = originTitle.versionTokens
        val candTokens = candTitle.versionTokens

        // 强版本冲突（DJ/Remix/伴奏/翻唱仅单方存在）直接拒绝
        for (strong in STRONG_CONFLICT_TOKENS) {
            if ((strong in originTokens) != (strong in candTokens)) {
                return MatchCandidateEvaluation.Rejected(
                    RejectedMatchCandidate(candidate = candidate, reason = "strong_version_conflict"),
                )
            }
        }

        val originDuration = origin.duration?.takeIf { it > 0 }
            ?: origin.durationMs?.takeIf { it > 0L }?.let { (it / 1000L).toInt().coerceAtLeast(1) }
        val candDuration = candidate.durationSec?.takeIf { it > 0 }
        val bothDurationKnown = originDuration != null && candDuration != null
        val durationDiff = if (bothDurationKnown) abs(originDuration - candDuration) else null

        val liveDiff = (VersionToken.LIVE in originTokens) != (VersionToken.LIVE in candTokens)
        if (liveDiff && !bothDurationKnown) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(
                    candidate = candidate,
                    reason = "live_without_duration",
                    durationDiffSec = durationDiff,
                ),
            )
        }

        if (bothDurationKnown && durationDiff!! > maxDurationDiffSec) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(
                    candidate = candidate,
                    reason = "duration_diff_exceeded",
                    durationDiffSec = durationDiff,
                ),
            )
        }

        if ((originTitle.isShortTitle || candTitle.isShortTitle) && originTitle.baseTitle != candTitle.baseTitle) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(
                    candidate = candidate,
                    reason = "short_title_mismatch",
                    durationDiffSec = durationDiff,
                ),
            )
        }

        val originArtists = normalizer.normalizeArtists(origin.artist)
        val candArtists = normalizer.normalizeArtists(candidate.artist)
        if (originArtists.isEmpty() || candArtists.isEmpty()) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(
                    candidate = candidate,
                    reason = "empty_artist",
                    durationDiffSec = durationDiff,
                ),
            )
        }

        if (!bothDurationKnown) {
            if (originTitle.baseTitle != candTitle.baseTitle ||
                originArtists != candArtists ||
                originTokens != candTokens
            ) {
                return MatchCandidateEvaluation.Rejected(
                    RejectedMatchCandidate(
                        candidate = candidate,
                        reason = "unknown_duration_strict_mismatch",
                        durationDiffSec = durationDiff,
                    ),
                )
            }
        }

        val titleSim = textSimilarity(originTitle.baseTitle, candTitle.baseTitle)
        if (titleSim < TITLE_HARD_MIN) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(
                    candidate = candidate,
                    reason = "title_sim_below_min",
                    titleSim = titleSim,
                    durationDiffSec = durationDiff,
                ),
            )
        }

        val artistSim = artistSetSimilarity(originArtists, candArtists)
        if (artistSim < ARTIST_HARD_MIN) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(
                    candidate = candidate,
                    reason = "artist_sim_below_min",
                    titleSim = titleSim,
                    artistSim = artistSim,
                    durationDiffSec = durationDiff,
                ),
            )
        }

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
        if (finalScore < minMatchScore) {
            return MatchCandidateEvaluation.Rejected(
                RejectedMatchCandidate(
                    candidate = candidate,
                    reason = "score_below_min",
                    titleSim = titleSim,
                    artistSim = artistSim,
                    durationDiffSec = durationDiff,
                    score = finalScore,
                ),
            )
        }

        return MatchCandidateEvaluation.Qualified(
            ScoredMatchCandidate(
                candidate = candidate,
                score = finalScore,
                titleSim = titleSim,
                artistSim = artistSim,
                durationDiffSec = durationDiff,
                sameVersionClass = originTokens == candTokens,
            ),
        )
    }

    fun scoreCandidate(
        origin: SongInfo,
        candidate: PlaybackMatchCandidate,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): ScoredMatchCandidate? =
        (evaluateCandidate(origin, candidate, minMatchScore, maxDurationDiffSec) as? MatchCandidateEvaluation.Qualified)?.scored

    fun rankCandidatesWithDiagnostics(
        origin: SongInfo,
        candidates: List<PlaybackMatchCandidate>,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): RankedMatchDiagnostics {
        val qualified = ArrayList<ScoredMatchCandidate>()
        val rejected = ArrayList<RejectedMatchCandidate>()
        candidates.forEachIndexed { index, item ->
            val withIndex = if (item.searchIndex == index) item else item.copy(searchIndex = index)
            when (val eval = evaluateCandidate(origin, withIndex, minMatchScore, maxDurationDiffSec)) {
                is MatchCandidateEvaluation.Qualified -> qualified.add(eval.scored)
                is MatchCandidateEvaluation.Rejected -> rejected.add(eval.rejected)
            }
        }
        val sortedQualified = qualified.sortedWith(
            compareByDescending<ScoredMatchCandidate> { it.sameVersionClass }
                .thenByDescending { it.score }
                .thenBy { it.durationDiffSec ?: Int.MAX_VALUE }
                .thenBy { it.candidate.searchIndex }
                .thenBy { it.candidate.stableId },
        )
        return RankedMatchDiagnostics(
            qualified = sortedQualified,
            rejected = rejected,
        )
    }

    fun rankCandidates(
        origin: SongInfo,
        candidates: List<PlaybackMatchCandidate>,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): List<ScoredMatchCandidate> =
        rankCandidatesWithDiagnostics(origin, candidates, minMatchScore, maxDurationDiffSec).qualified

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
