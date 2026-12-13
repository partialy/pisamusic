package cn.partialy.pm.localmedia

import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.source.PlaybackSourceMatcher
import cn.partialy.pm.player.source.PlaybackSourceNormalizer
import kotlin.math.abs
import kotlin.math.max

data class LocalMediaCandidate(
    val song: SongInfo,
    val score: Double,
    val autoEligible: Boolean,
    val durationDiffMs: Long?,
)

sealed interface LocalMediaMatchResult {
    data class Matched(val candidate: LocalMediaCandidate, val method: LocalMediaMatchMethod) : LocalMediaMatchResult
    data class NeedsConfirmation(val candidates: List<LocalMediaCandidate>) : LocalMediaMatchResult
    data object NotFound : LocalMediaMatchResult
}

/** 独立词图策略，复用换源的标题/歌手标准化与相似度算法，不耦合播放策略。 */
class LocalMediaMatcher(
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
) {
    private val similarity = PlaybackSourceMatcher(normalizer)

    fun rank(local: SongInfo, rows: List<SearchTrackRow>): List<LocalMediaCandidate> {
        val origin = normalizer.normalizeTitle(local.name)
        if (origin.baseTitle.isBlank()) return emptyList()
        val artists = normalizer.normalizeArtists(local.artist) + origin.featuredArtists
        val localDuration = local.durationMs?.takeIf { it > 0 }
        val localAlbum = local.album?.let(normalizer::cleanTokensText).orEmpty()
        return rows.filter { it.source in setOf(SongType.KG, SongType.WY, SongType.QQ) && it.playRef.isNotBlank() }.mapNotNull { row ->
            val title = normalizer.normalizeTitle(row.title)
            if (origin.versionTokens != title.versionTokens || origin.partNumberTokens != title.partNumberTokens) return@mapNotNull null
            val titleScore = similarity.textSimilarity(normalizer.compactKey(origin.baseTitle), normalizer.compactKey(title.baseTitle))
            if (titleScore < .75) return@mapNotNull null
            val remoteArtists = (row.structuredArtists?.flatMap { normalizer.normalizeArtists(it) }?.toSet()
                ?.takeIf { it.isNotEmpty() } ?: normalizer.normalizeArtists(row.artist)) + title.featuredArtists
            val hasArtist = artists.isNotEmpty() && remoteArtists.isNotEmpty()
            val artistScore = if (hasArtist) similarity.artistSetSimilarity(artists, remoteArtists) else 0.0
            if (hasArtist && artistScore < .55) return@mapNotNull null
            val remoteDuration = row.durationMs?.takeIf { it > 0 } ?: row.durationSec?.takeIf { it > 0 }?.toLong()?.times(1000)
            val difference = if (localDuration != null && remoteDuration != null) abs(localDuration - remoteDuration) else null
            if (difference != null && difference > max(8000L, localDuration!! / 20)) return@mapNotNull null
            val durationTolerance = localDuration?.let { max(3000L, it / 50) }
            val durationScore = if (difference != null && durationTolerance != null)
                (1.0 - difference.toDouble() / (durationTolerance * 2.0)).coerceIn(0.0, 1.0) else 0.0
            val remoteAlbum = row.album?.let(normalizer::cleanTokensText).orEmpty()
            val hasAlbum = localAlbum.isNotBlank() && remoteAlbum.isNotBlank()
            val albumScore = if (hasAlbum) similarity.textSimilarity(localAlbum, remoteAlbum) else 0.0
            val weight = 45 + (if (hasArtist) 30 else 0) + (if (difference != null) 20 else 0) + (if (hasAlbum) 5 else 0)
            val score = (45 * titleScore + 30 * artistScore + 20 * durationScore + 5 * albumScore) / weight * 100
            val auto = titleScore >= .98 && hasArtist && artistScore >= .98 &&
                difference != null && durationTolerance != null && difference <= durationTolerance
            LocalMediaCandidate(row.toSongInfo(), score.coerceIn(0.0, 100.0), auto, difference)
                .takeIf { it.score >= 75 }
        }.sortedWith(compareByDescending<LocalMediaCandidate> { it.score }
            .thenBy { it.durationDiffMs ?: Long.MAX_VALUE })
            // KG mix id identifies same recording; otherwise only exact hash deduplication.
            .distinctBy {
                val prefix = it.song.type.name
                it.song.kgMixSongId?.takeIf { id -> id.isNotBlank() && id != "0" }?.let { id -> "$prefix:mix:$id" }
                    ?: "$prefix:hash:${it.song.id.lowercase(java.util.Locale.ROOT)}"
            }
    }

    fun decide(candidates: List<LocalMediaCandidate>): LocalMediaMatchResult {
        val first = candidates.firstOrNull() ?: return LocalMediaMatchResult.NotFound
        val second = candidates.getOrNull(1)
        return if (first.autoEligible && first.score >= 90 && (second == null || first.score - second.score >= 8)) {
            LocalMediaMatchResult.Matched(first, LocalMediaMatchMethod.SEARCH)
        } else LocalMediaMatchResult.NeedsConfirmation(candidates.take(5))
    }
}
