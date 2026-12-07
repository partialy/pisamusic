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
    val matchedTitleVariant: String? = null,
    val artistPairs: List<ArtistMatchPair> = emptyList(),
    val aliasEvidence: List<String> = emptyList(),
    val durationDiffMs: Long? = null,
    val versionConflict: String? = null,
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
    ): MatchCandidateEvaluation = evaluateCandidateInternal(
        origin = origin,
        originMetadata = null,
        candidate = candidate,
        minMatchScore = minMatchScore,
        maxDurationDiffSec = maxDurationDiffSec,
    )

    fun evaluateCandidate(
        origin: SongInfo,
        originMetadata: TrackMatchMetadata?,
        candidate: PlaybackMatchCandidate,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): MatchCandidateEvaluation = evaluateCandidateInternal(
        origin = origin,
        originMetadata = originMetadata,
        candidate = candidate,
        minMatchScore = minMatchScore,
        maxDurationDiffSec = maxDurationDiffSec,
    )

    private fun evaluateCandidateInternal(
        origin: SongInfo,
        originMetadata: TrackMatchMetadata?,
        candidate: PlaybackMatchCandidate,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): MatchCandidateEvaluation {
        val originTitleNorm = normalizer.normalizeTitle(origin.name)
        val candTitleNorm = normalizer.normalizeTitle(candidate.title)
        val candMeta = candidate.metadata

        val candPrimaryBase = candMeta?.primaryTitle
            ?.let(normalizer::normalizeTitle)
            ?.baseTitle
            ?.takeIf { it.isNotEmpty() }
            ?: candTitleNorm.baseTitle

        if (originTitleNorm.baseTitle.isEmpty() && originMetadata?.primaryTitle.isNullOrBlank()) {
            return rejected(candidate, "empty_title")
        }
        if (candPrimaryBase.isEmpty()) {
            return rejected(candidate, "empty_title")
        }

        // 版本与 Part/Vol 序号冲突检查
        val originTokens = LinkedHashSet<VersionToken>().apply {
            addAll(originTitleNorm.versionTokens)
            originMetadata?.versionTokens?.let(::addAll)
        }
        val candTokens = LinkedHashSet<VersionToken>().apply {
            addAll(candTitleNorm.versionTokens)
            candMeta?.versionTokens?.let(::addAll)
        }
        val originParts = LinkedHashSet<String>().apply {
            addAll(originTitleNorm.partNumberTokens)
            originMetadata?.partNumberTokens?.let(::addAll)
        }
        val candParts = LinkedHashSet<String>().apply {
            addAll(candTitleNorm.partNumberTokens)
            candMeta?.partNumberTokens?.let(::addAll)
        }

        for (strong in STRONG_CONFLICT_TOKENS) {
            if ((strong in originTokens) != (strong in candTokens)) {
                return rejected(
                    candidate = candidate,
                    reason = if (originMetadata != null) "version_conflict" else "strong_version_conflict",
                    versionConflict = strong.name.lowercase(),
                )
            }
        }
        if (originParts != candParts) {
            return rejected(
                candidate = candidate,
                reason = "version_conflict",
                versionConflict = "part_number:${originParts.joinToString(",")}_vs_${candParts.joinToString(",")}",
            )
        }

        // 时长计算（优先毫秒精度）
        val originDurationMs = originMetadata?.durationMs?.takeIf { it > 0L }
            ?: origin.durationMs?.takeIf { it > 0L }
            ?: origin.duration?.takeIf { it > 0 }?.toLong()?.times(1000L)
        val candDurationMs = candMeta?.durationMs?.takeIf { it > 0L }
            ?: candidate.durationMs?.takeIf { it > 0L }
            ?: candidate.durationSec?.takeIf { it > 0 }?.toLong()?.times(1000L)
        val bothDurationKnown = originDurationMs != null && candDurationMs != null
        val durationDiffMs = if (bothDurationKnown) abs(originDurationMs - candDurationMs) else null
        val durationDiffSec = durationDiffMs?.let { ((it + 500L) / 1000L).toInt() }

        val liveDiff = (VersionToken.LIVE in originTokens) != (VersionToken.LIVE in candTokens)
        if (liveDiff) {
            if (!bothDurationKnown) {
                return rejected(
                    candidate = candidate,
                    reason = "live_without_duration",
                    durationDiffSec = durationDiffSec,
                    durationDiffMs = durationDiffMs,
                    versionConflict = "live_without_duration",
                )
            }
            // V2 有元数据校正时对 Live 与录音室差异采用严格拒绝；V1 无元数据旧路径保留兼容
            if (originMetadata != null) {
                return rejected(
                    candidate = candidate,
                    reason = "version_conflict",
                    durationDiffSec = durationDiffSec,
                    durationDiffMs = durationDiffMs,
                    versionConflict = "live_vs_studio",
                )
            }
        }

        val maxDiffMs = maxDurationDiffSec.coerceAtLeast(0).toLong() * 1000L
        if (bothDurationKnown && durationDiffMs!! > maxDiffMs) {
            return rejected(
                candidate = candidate,
                reason = "duration_diff_exceeded",
                durationDiffSec = durationDiffSec,
                durationDiffMs = durationDiffMs,
            )
        }

        // 标题候选集合（可信变体 vs 低置信跨文字括号变体）
        val trustedOriginVariants = buildOriginTitleVariants(origin, originTitleNorm, originMetadata)
        val candVariants = buildCandidateTitleVariants(candPrimaryBase, candTitleNorm, candMeta)

        var bestTrustedTitleSim = -1.0
        var bestTrustedVariantName: String? = null
        for ((variantLabel, oTitle) in trustedOriginVariants) {
            for (cTitle in candVariants) {
                val sim = textSimilarity(oTitle, cTitle)
                if (sim > bestTrustedTitleSim) {
                    bestTrustedTitleSim = sim
                    bestTrustedVariantName = variantLabel
                }
            }
        }

        val shortTitleViolation = isShortTitleViolation(trustedOriginVariants.map { it.second }, candVariants, originTitleNorm, candTitleNorm)
        var usedLowConfidenceVariant = false
        var titleSim = bestTrustedTitleSim
        var matchedTitleVariant = bestTrustedVariantName

        if ((shortTitleViolation || titleSim < TITLE_HARD_MIN) &&
            originMetadata == null &&
            originTitleNorm.lowConfidenceCore != null
        ) {
            val lowCore = originTitleNorm.lowConfidenceCore
            if (candVariants.any { it == lowCore }) {
                usedLowConfidenceVariant = true
                titleSim = 1.0
                matchedTitleVariant = "low_confidence_core"
            }
        }

        if (shortTitleViolation && !usedLowConfidenceVariant) {
            return rejected(
                candidate = candidate,
                reason = "short_title_mismatch",
                titleSim = titleSim.takeIf { it >= 0.0 },
                durationDiffSec = durationDiffSec,
                durationDiffMs = durationDiffMs,
                matchedTitleVariant = matchedTitleVariant,
            )
        }

        if (titleSim < TITLE_HARD_MIN) {
            return rejected(
                candidate = candidate,
                reason = "title_sim_below_min",
                titleSim = titleSim,
                durationDiffSec = durationDiffSec,
                durationDiffMs = durationDiffMs,
                matchedTitleVariant = matchedTitleVariant,
            )
        }

        // 歌手集合构建与最大权重一对一匹配
        val originArtists = buildOriginArtists(origin, originTitleNorm, originMetadata)
        val candArtistNames = buildCandidateArtists(candidate, candTitleNorm, candMeta)
        if (originArtists.isEmpty() || candArtistNames.isEmpty()) {
            return rejected(
                candidate = candidate,
                reason = "empty_artist",
                titleSim = titleSim,
                durationDiffSec = durationDiffSec,
                durationDiffMs = durationDiffMs,
                matchedTitleVariant = matchedTitleVariant,
            )
        }

        val artistMatch = matchArtistsOneToOne(originArtists, candArtistNames)
        if (artistMatch.conflictReason != null) {
            return rejected(
                candidate = candidate,
                reason = artistMatch.conflictReason,
                titleSim = titleSim,
                artistSim = artistMatch.averageScore,
                durationDiffSec = durationDiffSec,
                durationDiffMs = durationDiffMs,
                matchedTitleVariant = matchedTitleVariant,
                artistPairs = artistMatch.pairs,
                aliasEvidence = artistMatch.evidences,
            )
        }

        if (usedLowConfidenceVariant) {
            val lowValid = bothDurationKnown &&
                durationDiffMs!! <= LOW_CONFIDENCE_MAX_DURATION_DIFF_MS &&
                artistMatch.averageScore >= ARTIST_HARD_MIN &&
                originTokens == candTokens
            if (!lowValid) {
                return rejected(
                    candidate = candidate,
                    reason = "unverified_title_variant",
                    titleSim = titleSim,
                    artistSim = artistMatch.averageScore,
                    durationDiffSec = durationDiffSec,
                    durationDiffMs = durationDiffMs,
                    matchedTitleVariant = matchedTitleVariant,
                    artistPairs = artistMatch.pairs,
                    aliasEvidence = artistMatch.evidences,
                )
            }
        }

        if (!bothDurationKnown) {
            val exactTitleMatch = trustedOriginVariants.any { (_, oTitle) -> oTitle in candVariants }
            if (!exactTitleMatch ||
                artistMatch.averageScore < 1.0 - 1e-6 ||
                originTokens != candTokens
            ) {
                return rejected(
                    candidate = candidate,
                    reason = "unknown_duration_strict_mismatch",
                    titleSim = titleSim,
                    artistSim = artistMatch.averageScore,
                    durationDiffSec = durationDiffSec,
                    durationDiffMs = durationDiffMs,
                    matchedTitleVariant = matchedTitleVariant,
                    artistPairs = artistMatch.pairs,
                    aliasEvidence = artistMatch.evidences,
                )
            }
        }

        val originAlbum = (originMetadata?.album ?: origin.album)
            ?.let(normalizer::cleanTokensText)
            ?.takeIf { it.isNotEmpty() }
        val candAlbum = (candMeta?.album ?: candidate.album)
            ?.let(normalizer::cleanTokensText)
            ?.takeIf { it.isNotEmpty() }
        val albumSim = if (originAlbum != null && candAlbum != null) {
            textSimilarity(originAlbum, candAlbum)
        } else {
            null
        }

        val durationSim = if (durationDiffMs != null) {
            if (maxDiffMs == 0L) {
                if (durationDiffMs == 0L) 1.0 else 0.0
            } else {
                (1.0 - durationDiffMs.toDouble() / maxDiffMs.toDouble()).coerceIn(0.0, 1.0)
            }
        } else {
            null
        }

        var weightedSum = titleSim * WEIGHT_TITLE + artistMatch.averageScore * WEIGHT_ARTIST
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
            return rejected(
                candidate = candidate,
                reason = "score_below_min",
                titleSim = titleSim,
                artistSim = artistMatch.averageScore,
                durationDiffSec = durationDiffSec,
                durationDiffMs = durationDiffMs,
                score = finalScore,
                matchedTitleVariant = matchedTitleVariant,
                artistPairs = artistMatch.pairs,
                aliasEvidence = artistMatch.evidences,
            )
        }

        return MatchCandidateEvaluation.Qualified(
            ScoredMatchCandidate(
                candidate = candidate,
                score = finalScore,
                titleSim = titleSim,
                artistSim = artistMatch.averageScore,
                durationDiffSec = durationDiffSec,
                sameVersionClass = originTokens == candTokens && originParts == candParts,
                matchedTitleVariant = matchedTitleVariant,
                artistPairs = artistMatch.pairs,
                aliasEvidence = artistMatch.evidences,
                durationDiffMs = durationDiffMs,
            ),
        )
    }

    /**
     * 筛选在标题、版本、时长均符合且至少有一名歌手已匹配的前提下，
     * 仅因跨语言合作歌手未对应而需要查询官方别名的原曲 authorId（最多 2 个）。
     */
    fun findAuthorIdsNeedingAliasLookup(
        origin: SongInfo,
        originMetadata: TrackMatchMetadata,
        candidates: List<PlaybackMatchCandidate>,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
    ): List<String> {
        val originArtists = buildOriginArtists(origin, normalizer.normalizeTitle(origin.name), originMetadata)
        val lookupCandidates = originArtists.filter { !it.sourceArtistId.isNullOrBlank() && it.aliases.isEmpty() }
        if (lookupCandidates.isEmpty()) return emptyList()

        val neededIds = LinkedHashSet<String>()
        for (cand in candidates) {
            val eval = evaluateCandidate(origin, originMetadata, cand, minMatchScore, maxDurationDiffSec)
            if (eval is MatchCandidateEvaluation.Qualified) {
                return emptyList()
            }
            val rej = (eval as MatchCandidateEvaluation.Rejected).rejected
            if (rej.reason !in setOf("artist_identity_conflict", "artist_sim_below_min")) continue
            val matchedOriginNames = rej.artistPairs
                .filter { it.score >= ARTIST_HARD_MIN }
                .map { it.originArtist }
                .toSet()
            if (matchedOriginNames.isEmpty()) continue
            for (artist in lookupCandidates) {
                val normName = normalizer.normalizeText(artist.name)
                if (normName !in matchedOriginNames && hasCrossScriptCandidate(normName, rej.artistPairs)) {
                    artist.sourceArtistId?.let(neededIds::add)
                    if (neededIds.size >= PlaybackSourceMetadataResolver.MAX_ALIAS_LOOKUP_IDS) {
                        return neededIds.toList()
                    }
                }
            }
        }
        return neededIds.toList()
    }

    private fun hasCrossScriptCandidate(originNorm: String, pairs: List<ArtistMatchPair>): Boolean {
        val originLatin = originNorm.any { it in 'a'..'z' }
        val originNonLatin = originNorm.any { it.code > 127 }
        return pairs.any { pair ->
            pair.score < ARTIST_HARD_MIN &&
                ((originLatin && pair.candidateArtist.any { it.code > 127 }) ||
                    (originNonLatin && pair.candidateArtist.any { it in 'a'..'z' }))
        }
    }

    private fun buildOriginTitleVariants(
        origin: SongInfo,
        originTitleNorm: NormalizedTrackTitle,
        meta: TrackMatchMetadata?,
    ): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>(4)
        val seen = LinkedHashSet<String>()
        fun addVariant(label: String, raw: String?) {
            val cleaned = raw?.let { normalizer.normalizeTitle(it).baseTitle }?.takeIf { it.isNotEmpty() } ?: return
            if (seen.add(cleaned)) list.add(label to cleaned)
        }
        if (meta != null) {
            addVariant("primaryTitle", meta.primaryTitle)
            meta.titleAliases.forEachIndexed { idx, alias -> addVariant("titleAlias_$idx", alias) }
            addVariant("rawTitle", meta.rawTitle)
        }
        if (originTitleNorm.baseTitle.isNotEmpty() && seen.add(originTitleNorm.baseTitle)) {
            list.add("originBase" to originTitleNorm.baseTitle)
        }
        return list
    }

    private fun buildCandidateTitleVariants(
        candPrimaryBase: String,
        candTitleNorm: NormalizedTrackTitle,
        meta: TrackMatchMetadata?,
    ): Set<String> {
        val set = LinkedHashSet<String>()
        if (candPrimaryBase.isNotEmpty()) set.add(candPrimaryBase)
        if (candTitleNorm.baseTitle.isNotEmpty()) set.add(candTitleNorm.baseTitle)
        meta?.titleAliases?.forEach { alias ->
            normalizer.normalizeTitle(alias).baseTitle.takeIf { it.isNotEmpty() }?.let(set::add)
        }
        return set
    }

    private fun isShortTitleViolation(
        originVariants: List<String>,
        candVariants: Set<String>,
        originNorm: NormalizedTrackTitle,
        candNorm: NormalizedTrackTitle,
    ): Boolean {
        val anyShort = originNorm.isShortTitle || candNorm.isShortTitle ||
            originVariants.any { isCompactShort(it) } || candVariants.any { isCompactShort(it) }
        if (!anyShort) return false
        return originVariants.none { it in candVariants }
    }

    private fun isCompactShort(base: String): Boolean {
        val compact = base.replace(" ", "")
        if (compact.isEmpty()) return true
        val hasCjk = compact.any { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' }
        return if (hasCjk) compact.length <= 2 else compact.length <= 3
    }

    private fun buildOriginArtists(
        origin: SongInfo,
        originTitleNorm: NormalizedTrackTitle,
        meta: TrackMatchMetadata?,
    ): List<MatchArtist> {
        val result = ArrayList<MatchArtist>()
        val seenCompact = LinkedHashSet<String>()
        val knownAliasCompacts = LinkedHashSet<String>()
        fun addArtist(artist: MatchArtist) {
            val norm = normalizer.normalizeText(artist.name)
            val compact = normalizer.compactKey(norm)
            if (compact.isEmpty() || compact in knownAliasCompacts) return
            if (seenCompact.add(compact)) {
                artist.aliases.forEach { alias ->
                    val aliasCompact = normalizer.compactKey(normalizer.normalizeText(alias))
                    if (aliasCompact.isNotEmpty()) knownAliasCompacts.add(aliasCompact)
                }
                result.add(artist.copy(name = norm))
            }
        }
        if (meta != null && meta.identityVerified && meta.artists.isNotEmpty()) {
            meta.artists.forEach(::addArtist)
        } else {
            if (meta != null && meta.artists.isNotEmpty()) {
                meta.artists.forEach(::addArtist)
                meta.featuredArtists.forEach { feat -> addArtist(MatchArtist(name = feat)) }
            } else {
                normalizer.normalizeArtists(origin.artist).forEach { addArtist(MatchArtist(name = it)) }
            }
            originTitleNorm.featuredArtists.forEach { feat -> addArtist(MatchArtist(name = feat)) }
        }
        return result
    }

    private fun buildCandidateArtists(
        candidate: PlaybackMatchCandidate,
        candTitleNorm: NormalizedTrackTitle,
        meta: TrackMatchMetadata?,
    ): List<String> {
        val rawList = ArrayList<String>()
        if (meta != null && meta.artists.isNotEmpty()) {
            meta.artists.forEach { rawList.add(it.name) }
            rawList.addAll(meta.featuredArtists)
        } else if (!candidate.structuredArtists.isNullOrEmpty()) {
            rawList.addAll(candidate.structuredArtists)
        } else {
            rawList.addAll(normalizer.normalizeArtists(candidate.artist))
        }
        rawList.addAll(candTitleNorm.featuredArtists)
        return normalizer.normalizeArtistList(rawList)
    }

    private data class OneToOneArtistMatchResult(
        val averageScore: Double,
        val pairs: List<ArtistMatchPair>,
        val evidences: List<String>,
        val conflictReason: String?,
    )

    private fun matchArtistsOneToOne(
        originArtists: List<MatchArtist>,
        candArtists: List<String>,
    ): OneToOneArtistMatchResult {
        if (originArtists.size > MAX_ARTISTS_PER_SIDE || candArtists.size > MAX_ARTISTS_PER_SIDE) {
            val origCompact = originArtists.map { normalizer.compactKey(it.name) }.toSet()
            val candCompact = candArtists.map { normalizer.compactKey(it) }.toSet()
            return if (origCompact == candCompact) {
                OneToOneArtistMatchResult(1.0, emptyList(), emptyList(), null)
            } else {
                OneToOneArtistMatchResult(0.0, emptyList(), emptyList(), "artist_identity_conflict")
            }
        }

        val n = originArtists.size
        val m = candArtists.size
        val size = max(n, m)
        val matrix = Array(size) { DoubleArray(size) { 0.0 } }
        val methodMatrix = Array(size) { Array(size) { "text" } }
        val evidenceMatrix = Array(size) { Array<String?>(size) { null } }

        for (i in 0 until n) {
            val orig = originArtists[i]
            val origCompact = normalizer.compactKey(orig.name)
            val aliasNorms = orig.aliases.map { normalizer.normalizeText(it) }
            val aliasCompacts = aliasNorms.map { normalizer.compactKey(it) }.toSet()

            for (j in 0 until m) {
                val cand = candArtists[j]
                val candCompact = normalizer.compactKey(cand)
                when {
                    orig.name == cand -> {
                        matrix[i][j] = 1.0
                        methodMatrix[i][j] = "exact"
                    }
                    origCompact.isNotEmpty() && origCompact == candCompact -> {
                        matrix[i][j] = 1.0
                        methodMatrix[i][j] = "compact"
                    }
                    cand in aliasNorms || candCompact in aliasCompacts -> {
                        matrix[i][j] = 1.0
                        methodMatrix[i][j] = "alias"
                        evidenceMatrix[i][j] = orig.aliasEvidence[cand]
                            ?: orig.aliasEvidence.entries.firstOrNull { normalizer.compactKey(it.key) == candCompact }?.value
                            ?: "${orig.name}→$cand"
                    }
                    else -> {
                        matrix[i][j] = textSimilarity(orig.name, cand)
                        methodMatrix[i][j] = "text"
                    }
                }
            }
        }

        val assignment = maxWeightBipartiteMatch(matrix, size)
        val pairs = ArrayList<ArtistMatchPair>(min(n, m))
        val evidences = ArrayList<String>()
        var scoreSum = 0.0
        var hasLowPair = false

        for (i in 0 until n) {
            val j = assignment[i]
            if (j < m) {
                val s = matrix[i][j]
                scoreSum += s
                if (s < ARTIST_HARD_MIN) hasLowPair = true
                val ev = evidenceMatrix[i][j]
                if (ev != null) evidences.add(ev)
                pairs.add(
                    ArtistMatchPair(
                        originArtist = originArtists[i].name,
                        candidateArtist = candArtists[j],
                        score = s,
                        matchedBy = methodMatrix[i][j],
                        aliasEvidence = ev,
                    ),
                )
            } else {
                hasLowPair = true
            }
        }

        val countMismatch = n != m
        val avgScore = scoreSum / size.toDouble()
        val conflictReason = when {
            countMismatch -> "artist_identity_conflict"
            hasLowPair && n > 1 -> "artist_identity_conflict"
            hasLowPair || avgScore < ARTIST_HARD_MIN -> "artist_sim_below_min"
            else -> null
        }

        return OneToOneArtistMatchResult(
            averageScore = avgScore,
            pairs = pairs,
            evidences = evidences,
            conflictReason = conflictReason,
        )
    }

    /** 确定性匈牙利最大权重匹配算法（方阵大小 <= 16）。 */
    private fun maxWeightBipartiteMatch(weights: Array<DoubleArray>, n: Int): IntArray {
        val u = DoubleArray(n + 1)
        val v = DoubleArray(n + 1)
        val p = IntArray(n + 1)
        val way = IntArray(n + 1)

        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minv = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
            val used = BooleanArray(n + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = Double.POSITIVE_INFINITY
                var j1 = 0
                for (j in 1..n) {
                    if (!used[j]) {
                        val cur = -weights[i0 - 1][j - 1] - u[i0] - v[j]
                        if (cur < minv[j]) {
                            minv[j] = cur
                            way[j] = j0
                        }
                        if (minv[j] < delta) {
                            delta = minv[j]
                            j1 = j
                        }
                    }
                }
                for (j in 0..n) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else {
                        minv[j] -= delta
                    }
                }
                j0 = j1
            } while (p[j0] != 0)
            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }

        val result = IntArray(n)
        for (j in 1..n) {
            if (p[j] in 1..n) {
                result[p[j] - 1] = j - 1
            }
        }
        return result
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
        originMetadata: TrackMatchMetadata? = null,
    ): RankedMatchDiagnostics {
        val qualified = ArrayList<ScoredMatchCandidate>()
        val rejectedList = ArrayList<RejectedMatchCandidate>()
        candidates.forEachIndexed { index, item ->
            val withIndex = if (item.searchIndex == index) item else item.copy(searchIndex = index)
            when (val eval = evaluateCandidate(origin, originMetadata, withIndex, minMatchScore, maxDurationDiffSec)) {
                is MatchCandidateEvaluation.Qualified -> qualified.add(eval.scored)
                is MatchCandidateEvaluation.Rejected -> rejectedList.add(eval.rejected)
            }
        }
        val sortedQualified = qualified.sortedWith(
            compareByDescending<ScoredMatchCandidate> { it.sameVersionClass }
                .thenByDescending { it.score }
                .thenBy { it.durationDiffMs ?: it.durationDiffSec?.toLong()?.times(1000L) ?: Long.MAX_VALUE }
                .thenBy { it.candidate.searchIndex }
                .thenBy { it.candidate.stableId },
        )
        return RankedMatchDiagnostics(
            qualified = sortedQualified,
            rejected = rejectedList,
        )
    }

    fun rankCandidates(
        origin: SongInfo,
        candidates: List<PlaybackMatchCandidate>,
        minMatchScore: Double,
        maxDurationDiffSec: Int,
        originMetadata: TrackMatchMetadata? = null,
    ): List<ScoredMatchCandidate> =
        rankCandidatesWithDiagnostics(origin, candidates, minMatchScore, maxDurationDiffSec, originMetadata).qualified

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

    private fun rejected(
        candidate: PlaybackMatchCandidate,
        reason: String,
        titleSim: Double? = null,
        artistSim: Double? = null,
        durationDiffSec: Int? = null,
        durationDiffMs: Long? = null,
        score: Double? = null,
        matchedTitleVariant: String? = null,
        artistPairs: List<ArtistMatchPair> = emptyList(),
        aliasEvidence: List<String> = emptyList(),
        versionConflict: String? = null,
    ): MatchCandidateEvaluation.Rejected = MatchCandidateEvaluation.Rejected(
        RejectedMatchCandidate(
            candidate = candidate,
            reason = reason,
            titleSim = titleSim,
            artistSim = artistSim,
            durationDiffSec = durationDiffSec,
            score = score,
            matchedTitleVariant = matchedTitleVariant,
            artistPairs = artistPairs,
            aliasEvidence = aliasEvidence,
            durationDiffMs = durationDiffMs,
            versionConflict = versionConflict,
        ),
    )

    companion object {
        const val MATCHER_VERSION = 2
        private const val TITLE_HARD_MIN = 0.85
        private const val ARTIST_HARD_MIN = 0.90
        private const val WEIGHT_TITLE = 0.50
        private const val WEIGHT_ARTIST = 0.30
        private const val WEIGHT_DURATION = 0.15
        private const val WEIGHT_ALBUM = 0.05
        private const val MAX_ARTISTS_PER_SIDE = 16
        private const val LOW_CONFIDENCE_MAX_DURATION_DIFF_MS = 2_000L

        private val STRONG_CONFLICT_TOKENS = setOf(
            VersionToken.DJ,
            VersionToken.REMIX,
            VersionToken.INSTRUMENTAL,
            VersionToken.COVER,
            VersionToken.SPEED,
            VersionToken.RE_RECORDED,
        )
    }
}
