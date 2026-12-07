package cn.partialy.pm.player.source

import cn.partialy.pm.fault.PlaybackRequestTrace
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType

data class PlaybackSourceAttempt(
    val source: SongType,
    val candidateId: String? = null,
    val qualityKey: String? = null,
    val stage: String,
    val outcome: String,
    val durationMs: Long = 0L,
    val detail: String? = null,
)

data class PlaybackMatchCandidate(
    val stableId: String,
    val source: SongType,
    val playRef: String,
    val title: String,
    val artist: String,
    val durationSec: Int?,
    val album: String? = null,
    val musicServiceExtra: Map<String, String>? = null,
    val routeIdentity: String = "",
    val searchIndex: Int = 0,
    val durationMs: Long? = null,
    val structuredArtists: List<String>? = null,
    val metadata: TrackMatchMetadata? = null,
) {
    fun toSongInfo(): SongInfo = SongInfo(
        id = playRef,
        type = source,
        name = title,
        artist = artist,
        coverUrl = "",
        album = album,
        duration = durationSec,
        durationMs = durationMs?.takeIf { it > 0L } ?: durationSec?.takeIf { it > 0 }?.toLong()?.times(1000L),
        musicServiceExtra = musicServiceExtra,
    )
}

data class ScoredMatchCandidate(
    val candidate: PlaybackMatchCandidate,
    val score: Double,
    val titleSim: Double,
    val artistSim: Double,
    val durationDiffSec: Int?,
    val sameVersionClass: Boolean,
    val matchedTitleVariant: String? = null,
    val artistPairs: List<ArtistMatchPair> = emptyList(),
    val aliasEvidence: List<String> = emptyList(),
    val durationDiffMs: Long? = null,
)

data class PhysicalCacheHit(
    val actualSong: SongInfo,
    val actualQualityKey: String,
    val actualRouteIdentity: String,
    val cacheKey: String,
)

data class ResolvedPlaybackSource(
    val originalSong: SongInfo,
    val actualSong: SongInfo,
    val actualQualityKey: String,
    val url: String,
    val isSwitched: Boolean,
    val fromPhysicalCache: Boolean = false,
    val fromMatchCache: Boolean = false,
    val matchScore: Double? = null,
    val policyRevision: Int = 0,
    val trace: PlaybackRequestTrace? = null,
    val attempts: List<PlaybackSourceAttempt> = emptyList(),
    val routeIdentity: String = "",
)

data class ActivePlaybackSourceState(
    val mediaId: String,
    val generation: Long,
    val originalSource: SongType,
    val actualSource: SongType,
    val actualQualityKey: String,
    val isSwitched: Boolean,
    val policyRevision: Int = 0,
    val fromCache: Boolean = false,
)
