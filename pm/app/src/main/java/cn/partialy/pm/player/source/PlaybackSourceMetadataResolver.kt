package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackSourceMetadataResolver internal constructor(
    private val gateway: PlaybackSourceMetadataGateway,
    private val cache: PlaybackSourceMetadataCache,
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
    private val parser: PlaybackSourceMetadataParser = PlaybackSourceMetadataParser(normalizer),
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        gateway: PlaybackSourceMetadataGateway,
        cache: PlaybackSourceMetadataCache,
    ) : this(
        gateway = gateway,
        cache = cache,
        normalizer = PlaybackSourceNormalizer(),
        clockMillis = System::currentTimeMillis,
    )
    private val inFlightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trackInFlight = ConcurrentHashMap<String, Deferred<MetadataResolveOutcome>>()

    suspend fun resolveOriginMetadata(
        song: SongInfo,
        deadlineMs: Long,
        accountScope: String = "anonymous",
    ): MetadataResolveOutcome {
        val startedAt = clockMillis()
        if (song.type != SongType.KG) {
            return MetadataResolveOutcome(
                metadata = localFallbackMetadata(song),
                cacheStatus = MetadataCacheStatus.NOT_NEEDED,
                elapsedMs = 0L,
            )
        }

        val canonicalHash = PlaybackSourceMetadataParser.normalizeHex32(song.id)
            ?: return MetadataResolveOutcome(
                metadata = localFallbackMetadata(song),
                cacheStatus = MetadataCacheStatus.IDENTITY_MISMATCH,
                elapsedMs = 0L,
                failureReason = "invalid_origin_hash",
            )

        val routeFp = gateway.routeFingerprint(SongType.KG)
        cache.readTrack("kg", routeFp, canonicalHash, accountScope, startedAt)?.let { hit ->
            val mixMismatch = !song.kgMixSongId.isNullOrBlank() &&
                !hit.kgMixSongId.isNullOrBlank() &&
                song.kgMixSongId.trim() != hit.kgMixSongId.trim()
            if (!mixMismatch) {
                return MetadataResolveOutcome(
                    metadata = hit,
                    cacheStatus = MetadataCacheStatus.CACHE_HIT,
                    elapsedMs = (clockMillis() - startedAt).coerceAtLeast(0L),
                )
            }
        }

        if (!gateway.canFetchMetadata(SongType.KG)) {
            return MetadataResolveOutcome(
                metadata = localFallbackMetadata(song, transientFailure = true),
                cacheStatus = MetadataCacheStatus.ERROR,
                elapsedMs = (clockMillis() - startedAt).coerceAtLeast(0L),
                failureReason = "metadata_gateway_unavailable",
            )
        }

        val failureKey = "track|kg|$accountScope|$routeFp|$canonicalHash"
        cache.readFailure(failureKey, startedAt)?.let { cachedErr ->
            return MetadataResolveOutcome(
                metadata = localFallbackMetadata(song, transientFailure = true),
                cacheStatus = MetadataCacheStatus.FAILURE_CACHED,
                elapsedMs = (clockMillis() - startedAt).coerceAtLeast(0L),
                failureReason = cachedErr,
            )
        }

        val remaining = (deadlineMs - startedAt).coerceAtMost(METADATA_BUDGET_MS)
        if (remaining <= 50L) {
            return MetadataResolveOutcome(
                metadata = localFallbackMetadata(song, transientFailure = true),
                cacheStatus = MetadataCacheStatus.TIMEOUT,
                elapsedMs = 0L,
                failureReason = "metadata_budget_exhausted",
            )
        }

        val flightKey = "$accountScope|$routeFp|$canonicalHash|${song.kgMixSongId.orEmpty()}"
        val existing = trackInFlight[flightKey]
        if (existing != null && existing.isActive) {
            return existing.await()
        }

        val deferred = inFlightScope.async {
            try {
                resolveTrackRemote(song, canonicalHash, routeFp, accountScope, startedAt, deadlineMs)
            } finally {
                trackInFlight.remove(flightKey)
            }
        }
        val raced = trackInFlight.putIfAbsent(flightKey, deferred)
        if (raced != null && raced.isActive) {
            deferred.cancel()
            return raced.await()
        }
        return deferred.await()
    }

    private suspend fun resolveTrackRemote(
        song: SongInfo,
        canonicalHash: String,
        routeFp: String,
        accountScope: String,
        startedAt: Long,
        deadlineMs: Long,
    ): MetadataResolveOutcome {
        val metaDeadline = minOf(deadlineMs, startedAt + METADATA_BUDGET_MS)
        var lastFailureReason: String? = null
        var lastStatus = MetadataCacheStatus.ERROR

        try {
            val mixId = song.kgMixSongId?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
            if (mixId != null) {
                val rem = metaDeadline - clockMillis()
                if (rem > 40L) {
                    val krmOutcome = withTimeout(rem) {
                        gateway.fetchKrmAudio(mixId)
                    }
                    krmOutcome.fold(
                        onSuccess = { resp ->
                            when (val parsed = parser.parseKrmAudio(resp, mixId, canonicalHash)) {
                                is MetadataParseResult.Success -> {
                                    val now = clockMillis()
                                    cache.writeTrack("kg", routeFp, canonicalHash, parsed.value, accountScope, now)
                                    return MetadataResolveOutcome(
                                        metadata = parsed.value,
                                        cacheStatus = MetadataCacheStatus.MISS_FETCHED,
                                        elapsedMs = (now - startedAt).coerceAtLeast(0L),
                                    )
                                }
                                is MetadataParseResult.IdentityMismatch -> {
                                    lastStatus = MetadataCacheStatus.IDENTITY_MISMATCH
                                    lastFailureReason = parsed.reason
                                }
                                is MetadataParseResult.EmptyOrInvalid -> {
                                    lastStatus = MetadataCacheStatus.ERROR
                                    lastFailureReason = parsed.reason
                                }
                            }
                        },
                        onFailure = { err ->
                            if (err is CancellationException) throw err
                            lastStatus = MetadataCacheStatus.ERROR
                            lastFailureReason = err.message ?: err.javaClass.simpleName
                        },
                    )
                } else {
                    lastStatus = MetadataCacheStatus.TIMEOUT
                    lastFailureReason = "krm_budget_exhausted"
                }
            }

            // KRM 不可用、无 MixSongID 或身份校验失败时，在剩余预算内尝试严格 hash 搜索
            val searchRemaining = metaDeadline - clockMillis()
            val keyword = buildMetadataSearchKeyword(song)
            if (searchRemaining > 60L && keyword.isNotBlank()) {
                val searchRes = withTimeout(searchRemaining) {
                    gateway.searchKgForHash(keyword, METADATA_SEARCH_LIMIT)
                }
                searchRes.fold(
                    onSuccess = { items ->
                        when (val parsed = parser.parseSearchExactHash(items, canonicalHash)) {
                            is MetadataParseResult.Success -> {
                                val now = clockMillis()
                                cache.writeTrack("kg", routeFp, canonicalHash, parsed.value, accountScope, now)
                                return MetadataResolveOutcome(
                                    metadata = parsed.value,
                                    cacheStatus = MetadataCacheStatus.MISS_FETCHED,
                                    elapsedMs = (now - startedAt).coerceAtLeast(0L),
                                )
                            }
                            is MetadataParseResult.IdentityMismatch -> {
                                lastStatus = MetadataCacheStatus.IDENTITY_MISMATCH
                                lastFailureReason = parsed.reason
                            }
                            is MetadataParseResult.EmptyOrInvalid -> {
                                lastStatus = MetadataCacheStatus.ERROR
                                lastFailureReason = parsed.reason
                            }
                        }
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        lastStatus = MetadataCacheStatus.ERROR
                        lastFailureReason = err.message ?: err.javaClass.simpleName
                    },
                )
            }
        } catch (timeout: TimeoutCancellationException) {
            lastStatus = MetadataCacheStatus.TIMEOUT
            lastFailureReason = "metadata_timeout"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Throwable) {
            lastStatus = MetadataCacheStatus.ERROR
            lastFailureReason = err.message ?: err.javaClass.simpleName
        }

        val now = clockMillis()
        val reason = lastFailureReason ?: "metadata_unavailable"
        cache.writeFailure("track|kg|$accountScope|$routeFp|$canonicalHash", reason, now)
        return MetadataResolveOutcome(
            metadata = localFallbackMetadata(song, transientFailure = true),
            cacheStatus = lastStatus,
            elapsedMs = (now - startedAt).coerceAtLeast(0L),
            failureReason = reason,
        )
    }

    suspend fun enrichArtistAliases(
        metadata: TrackMatchMetadata,
        targetAuthorIds: List<String>,
        deadlineMs: Long,
        accountScope: String = "anonymous",
    ): Pair<TrackMatchMetadata, Boolean> {
        val ids = targetAuthorIds.distinct().take(MAX_ALIAS_LOOKUP_IDS)
        if (ids.isEmpty() || !gateway.canFetchMetadata(SongType.KG)) {
            return metadata to false
        }
        val startedAt = clockMillis()
        val routeFp = gateway.routeFingerprint(SongType.KG)
        val resolvedByAuthorId = LinkedHashMap<String, ArtistAliasResult>()
        val toFetch = ArrayList<Pair<String, String?>>()
        var transientFailure = false

        for (id in ids) {
            val expectedName = metadata.artists.firstOrNull { it.sourceArtistId == id }?.name
            val cached = cache.readArtist("kg", routeFp, id, accountScope, startedAt)
            if (cached != null) {
                resolvedByAuthorId[id] = cached
            } else {
                val failKey = "artist|kg|$accountScope|$routeFp|$id"
                if (cache.readFailure(failKey, startedAt) != null) {
                    transientFailure = true
                } else {
                    toFetch.add(id to expectedName)
                }
            }
        }

        if (toFetch.isNotEmpty()) {
            val remaining = (deadlineMs - startedAt).coerceAtMost(ALIAS_BUDGET_MS)
            if (remaining > 50L) {
                try {
                    val fetched = withTimeout(remaining) {
                        toFetch.map { (id, expectedName) ->
                            inFlightScope.async {
                                val res = gateway.fetchArtistDetail(id)
                                Triple(id, expectedName, res)
                            }
                        }.awaitAll()
                    }
                    val now = clockMillis()
                    for ((id, expectedName, res) in fetched) {
                        res.fold(
                            onSuccess = { resp ->
                                when (val parsed = parser.parseArtistAliases(resp, id, expectedName)) {
                                    is MetadataParseResult.Success -> {
                                        cache.writeArtist("kg", routeFp, id, parsed.value, accountScope, now)
                                        resolvedByAuthorId[id] = parsed.value
                                    }
                                    is MetadataParseResult.IdentityMismatch,
                                    is MetadataParseResult.EmptyOrInvalid,
                                    -> {
                                        cache.writeFailure("artist|kg|$accountScope|$routeFp|$id", "artist_parse_invalid", now)
                                        transientFailure = true
                                    }
                                }
                            },
                            onFailure = { err ->
                                if (err is CancellationException) throw err
                                cache.writeFailure(
                                    "artist|kg|$accountScope|$routeFp|$id",
                                    err.message ?: "artist_fetch_error",
                                    now,
                                )
                                transientFailure = true
                            },
                        )
                    }
                } catch (timeout: TimeoutCancellationException) {
                    transientFailure = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                }
            } else {
                transientFailure = true
            }
        }

        if (resolvedByAuthorId.isEmpty()) {
            return metadata.copy(
                transientEnrichmentFailure = metadata.transientEnrichmentFailure || transientFailure,
            ) to transientFailure
        }

        val updatedArtists = metadata.artists.map { artist ->
            val enriched = artist.sourceArtistId?.let(resolvedByAuthorId::get)
            if (enriched == null) {
                artist
            } else {
                artist.copy(
                    aliases = artist.aliases + enriched.aliases,
                    aliasEvidence = artist.aliasEvidence + enriched.evidence,
                )
            }
        }
        return metadata.copy(
            artists = updatedArtists,
            transientEnrichmentFailure = metadata.transientEnrichmentFailure || transientFailure,
        ) to transientFailure
    }

    private fun buildMetadataSearchKeyword(song: SongInfo): String {
        val normTitle = normalizer.normalizeTitle(song.name)
        val core = normTitle.lowConfidenceCore ?: normTitle.baseTitle
        val firstArtist = normalizer.normalizeArtists(song.artist).firstOrNull().orEmpty()
        return listOf(core, firstArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
    }

    private fun localFallbackMetadata(
        song: SongInfo,
        transientFailure: Boolean = false,
    ): TrackMatchMetadata {
        val normTitle = normalizer.normalizeTitle(song.name)
        val artists = normalizer.normalizeArtists(song.artist).map { MatchArtist(name = it) }
        val durationMs = song.durationMs?.takeIf { it > 0L }
            ?: song.duration?.takeIf { it > 0 }?.toLong()?.times(1000L)
        val durationSec = song.duration?.takeIf { it > 0 }
            ?: durationMs?.let { ((it + 500L) / 1000L).toInt().coerceAtLeast(1) }
        return TrackMatchMetadata(
            primaryTitle = normTitle.baseTitle.ifBlank { song.name.trim() },
            rawTitle = song.name,
            artists = artists,
            featuredArtists = normTitle.featuredArtists,
            versionTokens = normTitle.versionTokens,
            partNumberTokens = normTitle.partNumberTokens,
            album = song.album?.trim()?.takeIf { it.isNotEmpty() },
            durationMs = durationMs,
            durationSec = durationSec,
            kgMixSongId = song.kgMixSongId?.trim()?.takeIf { it.isNotEmpty() },
            verifiedHashes = emptySet(),
            provenance = MatchMetadataSource.LOCAL,
            identityVerified = false,
            transientEnrichmentFailure = transientFailure,
        )
    }

    companion object {
        const val METADATA_BUDGET_MS = 1500L
        const val ALIAS_BUDGET_MS = 800L
        const val MAX_ALIAS_LOOKUP_IDS = 2
        const val METADATA_SEARCH_LIMIT = 10
    }
}
