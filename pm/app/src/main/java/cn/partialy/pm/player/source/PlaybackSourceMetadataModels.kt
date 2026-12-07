package cn.partialy.pm.player.source

enum class MatchMetadataSource {
    KG_KRM,
    KG_SEARCH_EXACT_HASH,
    KG_HASH_AUDIO,
    LOCAL,
}

enum class MetadataCacheStatus {
    NOT_NEEDED,
    CACHE_HIT,
    MISS_FETCHED,
    FAILURE_CACHED,
    TIMEOUT,
    ERROR,
    IDENTITY_MISMATCH,
}

data class MatchArtist(
    val name: String,
    val sourceArtistId: String? = null,
    val aliases: Set<String> = emptySet(),
    val aliasEvidence: Map<String, String> = emptyMap(),
)

data class TrackMatchMetadata(
    val primaryTitle: String,
    val rawTitle: String,
    val titleAliases: Set<String> = emptySet(),
    val suffix: String? = null,
    val artists: List<MatchArtist>,
    val featuredArtists: Set<String> = emptySet(),
    val versionTokens: Set<VersionToken> = emptySet(),
    val partNumberTokens: Set<String> = emptySet(),
    val album: String? = null,
    val durationMs: Long? = null,
    val durationSec: Int? = null,
    val kgMixSongId: String? = null,
    val verifiedHashes: Set<String> = emptySet(),
    val provenance: MatchMetadataSource,
    val identityVerified: Boolean = false,
    val transientEnrichmentFailure: Boolean = false,
)

data class MetadataResolveOutcome(
    val metadata: TrackMatchMetadata? = null,
    val cacheStatus: MetadataCacheStatus = MetadataCacheStatus.NOT_NEEDED,
    val elapsedMs: Long = 0L,
    val failureReason: String? = null,
)

data class ArtistAliasResult(
    val authorId: String,
    val authorName: String,
    val aliases: Set<String>,
    val evidence: Map<String, String>,
)

data class ArtistMatchPair(
    val originArtist: String,
    val candidateArtist: String,
    val score: Double,
    val matchedBy: String,
    val aliasEvidence: String? = null,
)

data class SearchAttemptTraceRecord(
    val query: String,
    val route: String?,
    val resultCount: Int?,
    val elapsedMs: Long,
    val outcome: String,
    val error: String? = null,
)
