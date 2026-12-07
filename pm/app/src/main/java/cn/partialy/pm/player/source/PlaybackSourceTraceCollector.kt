package cn.partialy.pm.player.source

import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.model.toPlaybackQualityKey
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.util.UUID
import kotlin.math.roundToLong

internal class PlaybackSourceTraceCollector(
    private val originSong: SongInfo,
    private val originalChoice: DownloadQualityChoice?,
    private val triggerReason: String,
    private val policy: PlaybackSourcePolicySnapshot,
    private val rule: PlaybackSourceFallbackRuleSnapshot,
    private val access: MusicQualityAccessState,
    private val listenTogetherActive: Boolean,
    private val allowNetwork: Boolean,
    private val excludedCandidates: Set<String>,
    private val startedAtMs: Long,
) {
    private val traceId: String = UUID.randomUUID().toString()
    private val plannedOrder: List<SongType> = if (listenTogetherActive) {
        listOf(originSong.type)
    } else {
        rule.buildOrder()
    }

    private var enteredFallback: Boolean = false
    private var skipReason: String? = null
    private var physicalCacheChecked: Boolean = false
    private var physicalCacheHit: Boolean = false
    private var physicalCacheKey: String? = null
    private var physicalCacheTargetSource: String? = null
    private var metadataOutcome: MetadataResolveOutcome? = null

    private val timeline = mutableListOf<PlaybackSourceAttempt>()
    private val sourceRecords = linkedMapOf<String, SourceTraceBuilder>()

    private fun builderFor(source: SongType): SourceTraceBuilder {
        val canonical = source.toCanonicalSource()
        return sourceRecords.getOrPut(canonical) {
            val idx = plannedOrder.indexOf(source).let { if (it >= 0) it + 1 else sourceRecords.size + 1 }
            SourceTraceBuilder(source = canonical, orderIndex = idx)
        }
    }

    fun markEnteredFallback() {
        enteredFallback = true
    }

    fun markSkipReason(reason: String) {
        skipReason = reason
    }

    fun recordMatchingMetadata(outcome: MetadataResolveOutcome) {
        metadataOutcome = outcome
    }

    fun updateMatchingMetadata(metadata: TrackMatchMetadata) {
        val prev = metadataOutcome
        metadataOutcome = if (prev != null) {
            prev.copy(metadata = metadata)
        } else {
            MetadataResolveOutcome(metadata = metadata)
        }
    }

    fun recordPhysicalCacheCheck(hit: PhysicalCacheHit?) {
        physicalCacheChecked = true
        if (hit != null) {
            physicalCacheHit = true
            physicalCacheKey = hit.cacheKey
            physicalCacheTargetSource = hit.actualSong.type.toCanonicalSource()
        }
    }

    fun recordCapability(source: SongType, allowed: Boolean, reason: String?) {
        val b = builderFor(source)
        b.capabilityAllowed = allowed
        b.capabilityReason = reason
        if (!allowed) {
            b.status = reason ?: "skipped_unavailable"
            b.summary = if (reason == "skipped_disabled") "音源已禁用" else "音源搜索或播放未启用"
        }
    }

    fun recordMatchCache(source: SongType, result: String) {
        val b = builderFor(source)
        b.matchCacheChecked = true
        b.matchCacheResult = result
        if (result == "negative_hit") {
            b.status = "negative_cache"
            b.summary = "命中未匹配负缓存"
        }
    }

    fun recordSearch(
        source: SongType,
        query: String,
        route: String?,
        durationMs: Long,
        rawCount: Int?,
        error: String?,
    ) {
        val b = builderFor(source)
        b.searchQuery = query
        b.searchRoute = route
        b.searchDurationMs = durationMs
        b.searchRawCount = rawCount
        b.searchError = PlaybackSourceTraceSanitizer.sanitizeErrorText(error)
        b.totalDurationMs += durationMs.coerceAtLeast(0L)
        if (error != null) {
            b.status = if (error.contains("timeout", ignoreCase = true) || error.contains("超时")) "timeout" else "failed"
            b.summary = "搜索异常：${b.searchError}"
        }
    }

    fun recordSearchAttempt(source: SongType, attempt: SearchAttemptTraceRecord) {
        val b = builderFor(source)
        b.searchAttempts.add(
            attempt.copy(error = PlaybackSourceTraceSanitizer.sanitizeErrorText(attempt.error)),
        )
    }

    fun recordMatch(
        source: SongType,
        qualified: List<ScoredMatchCandidate>,
        rejected: List<RejectedMatchCandidate>,
    ) {
        val b = builderFor(source)
        b.qualifiedCount = qualified.size
        b.selectedCandidates.clear()
        qualified.take(PlaybackSourceResolver.MAX_CANDIDATES_PER_SOURCE).forEach { item ->
            b.selectedCandidates.add(
                SelectedCandidateTrace(
                    playRef = item.candidate.playRef,
                    title = item.candidate.title,
                    artist = item.candidate.artist,
                    score = round4(item.score),
                    titleSim = round4(item.titleSim),
                    artistSim = round4(item.artistSim),
                    durationDiffSec = item.durationDiffSec,
                    durationDiffMs = item.durationDiffMs,
                    sameVersionClass = item.sameVersionClass,
                    matchedTitleVariant = item.matchedTitleVariant,
                    artistPairs = item.artistPairs,
                    aliasEvidence = item.aliasEvidence,
                ),
            )
        }
        b.rejectedSample.clear()
        rejected.take(MAX_REJECTED_SAMPLE).forEach { rej ->
            b.rejectedSample.add(
                RejectedCandidateTrace(
                    playRef = rej.candidate.playRef,
                    title = rej.candidate.title,
                    artist = rej.candidate.artist,
                    titleSim = rej.titleSim?.let(::round4),
                    artistSim = rej.artistSim?.let(::round4),
                    durationDiffSec = rej.durationDiffSec,
                    durationDiffMs = rej.durationDiffMs,
                    score = rej.score?.let(::round4),
                    reason = rej.reason,
                    matchedTitleVariant = rej.matchedTitleVariant,
                    artistPairs = rej.artistPairs,
                    aliasEvidence = rej.aliasEvidence,
                    versionConflict = rej.versionConflict,
                ),
            )
        }
        if (qualified.isEmpty()) {
            b.status = "no_match"
            val topReason = rejected.firstOrNull()?.reason
            b.summary = if (topReason != null) "无合格候选（首条原因：$topReason）" else "无合格候选"
        }
    }

    fun recordUrlAttempt(
        source: SongType,
        candidateId: String?,
        requestedQualityKey: String?,
        effectiveQualityKey: String?,
        fromMatchCache: Boolean,
        outcome: String,
        durationMs: Long,
        rawUrl: String?,
        error: String?,
    ) {
        val b = builderFor(source)
        val sanitizedUrl = PlaybackSourceTraceSanitizer.stripUrlQuery(rawUrl)
        val sanitizedErr = PlaybackSourceTraceSanitizer.sanitizeErrorText(error)
        b.urlAttempts.add(
            UrlAttemptTrace(
                candidateId = candidateId,
                requestedQualityKey = requestedQualityKey,
                effectiveQualityKey = effectiveQualityKey,
                fromMatchCache = fromMatchCache,
                outcome = outcome,
                durationMs = durationMs,
                urlHost = sanitizedUrl,
                error = sanitizedErr,
            ),
        )
        b.totalDurationMs += durationMs.coerceAtLeast(0L)
        when (outcome) {
            "success", "cache_hit_success", "quality_downgraded_accepted" -> {
                b.status = outcome
                b.summary = when (outcome) {
                    "cache_hit_success" -> "命中映射缓存并取链成功"
                    "quality_downgraded_accepted" -> "降档取链成功（${effectiveQualityKey.orEmpty()}）"
                    else -> "取链成功（${effectiveQualityKey ?: requestedQualityKey.orEmpty()}）"
                }
            }
            "no_allowed_quality" -> {
                b.status = "no_allowed_quality"
                b.summary = "当前账号无可用播放音质"
            }
            "timeout" -> {
                b.status = "timeout"
                b.summary = "取链超时${sanitizedErr?.let { "：$it" }.orEmpty()}"
            }
            else -> {
                b.status = "failed"
                b.summary = sanitizedErr ?: "取链失败（$outcome）"
            }
        }
    }

    fun setTimeline(attempts: List<PlaybackSourceAttempt>) {
        timeline.clear()
        timeline.addAll(attempts)
    }

    fun buildRecord(
        endedAtMs: Long,
        finalOutcome: String,
        actualSong: SongInfo? = null,
        actualQualityKey: String? = null,
        isSwitched: Boolean = false,
        fromMatchCache: Boolean = false,
        fromPhysicalCache: Boolean = false,
        failedStage: String? = null,
        errorSummary: String? = null,
    ): PlaybackSourceTraceRecord {
        val durationSec = originSong.duration?.takeIf { it > 0 }
            ?: originSong.durationMs?.takeIf { it > 0L }?.let { (it / 1000L).toInt().coerceAtLeast(1) }

        val extraMap = JsonObject()
        for ((src, builder) in sourceRecords) {
            if (src !in KNOWN_SOURCE_COLUMNS) {
                extraMap.add(src, builder.toJsonObject())
            }
        }

        return PlaybackSourceTraceRecord(
            traceId = traceId,
            occurredAt = startedAtMs,
            triggerReason = triggerReason.ifBlank { "initial" },
            policyRevision = policy.revision,
            policyMode = rule.mode.wireValue,
            enteredFallback = enteredFallback,
            skipReason = skipReason,
            tryOrder = plannedOrder.joinToString(",") { it.toCanonicalSource() },
            originSource = originSong.type.toCanonicalSource(),
            originSongId = originSong.id,
            originTitle = originSong.name,
            originArtist = originSong.artist,
            originDurationSec = durationSec,
            originInfoJson = gson.toJson(buildOriginInfoJson(durationSec)),
            kwInfoJson = sourceRecords["kw"]?.let { gson.toJson(it.toJsonObject()) },
            wyInfoJson = sourceRecords["wy"]?.let { gson.toJson(it.toJsonObject()) },
            qqInfoJson = sourceRecords["qq"]?.let { gson.toJson(it.toJsonObject()) },
            kgInfoJson = sourceRecords["kg"]?.let { gson.toJson(it.toJsonObject()) },
            extraSourcesJson = if (extraMap.size() > 0) gson.toJson(extraMap) else null,
            finalOutcome = finalOutcome,
            actualSource = actualSong?.type?.toCanonicalSource(),
            actualSongId = actualSong?.id,
            actualQualityKey = actualQualityKey,
            isSwitched = isSwitched,
            fromMatchCache = fromMatchCache,
            fromPhysicalCache = fromPhysicalCache,
            failedStage = failedStage,
            errorSummary = PlaybackSourceTraceSanitizer.sanitizeErrorText(errorSummary, 500),
            totalDurationMs = (endedAtMs - startedAtMs).coerceAtLeast(0L),
            timelineJson = gson.toJson(buildTimelineJsonArray()),
            isUploaded = false,
            uploadedAt = null,
        )
    }

    private fun buildOriginInfoJson(durationSec: Int?): JsonObject = JsonObject().apply {
        addProperty("source", originSong.type.toCanonicalSource())
        addProperty("songId", originSong.id)
        addProperty("title", originSong.name)
        addProperty("artist", originSong.artist)
        addNullableString("album", originSong.album)
        addNullableInt("durationSec", durationSec)
        addProperty("originalQualityKey", originalChoice?.toPlaybackQualityKey() ?: "auto")
        addProperty("triggerReason", triggerReason)
        addProperty("listenTogetherActive", listenTogetherActive)
        addProperty("allowNetwork", allowNetwork)
        addProperty("loggedIn", access.loggedIn)
        addProperty("vipActive", access.vipActive)
        addProperty("physicalCacheChecked", physicalCacheChecked)
        addProperty("physicalCacheHit", physicalCacheHit)
        addNullableString("physicalCacheKey", physicalCacheKey)
        addNullableString("physicalCacheTargetSource", physicalCacheTargetSource)
        add("excludedCandidates", JsonArray().apply { excludedCandidates.forEach(::add) })
        add("policy", JsonObject().apply {
            addProperty("schemaVersion", policy.schemaVersion)
            addProperty("revision", policy.revision)
            addProperty("enabled", rule.enabled)
            addProperty("mode", rule.mode.wireValue)
            add("sources", JsonArray().apply { rule.sources.forEach { add(it.toCanonicalSource()) } })
            addProperty("minMatchScore", rule.minMatchScore)
            addProperty("maxDurationDiffSec", rule.maxDurationDiffSec)
            addProperty("searchLimit", rule.searchLimit)
            addProperty("matchCacheTtlSec", rule.matchCacheTtlSec)
            addProperty("negativeCacheTtlSec", rule.negativeCacheTtlSec)
        })
        metadataOutcome?.let { outcome ->
            val meta = outcome.metadata
            add("matchingMetadata", JsonObject().apply {
                addNullableString("source", meta?.provenance?.name)
                addProperty("identityVerified", meta?.identityVerified == true)
                addProperty("cacheStatus", outcome.cacheStatus.name)
                addProperty("elapsedMs", outcome.elapsedMs)
                addNullableString("primaryTitle", meta?.primaryTitle)
                add("titleAliases", JsonArray().apply { meta?.titleAliases?.forEach(::add) })
                add("featuredArtists", JsonArray().apply { meta?.featuredArtists?.forEach(::add) })
                add("artists", JsonArray().apply {
                    meta?.artists?.forEach { artist ->
                        add(JsonObject().apply {
                            addProperty("name", artist.name)
                            addNullableString("sourceArtistId", artist.sourceArtistId)
                            add("aliases", JsonArray().apply { artist.aliases.forEach(::add) })
                            add("aliasEvidence", JsonArray().apply { artist.aliasEvidence.values.forEach(::add) })
                        })
                    }
                })
                addNullableLong("durationMs", meta?.durationMs)
                add("versionTokens", JsonArray().apply { meta?.versionTokens?.forEach { add(it.name) } })
                addNullableString("failureReason", PlaybackSourceTraceSanitizer.sanitizeErrorText(outcome.failureReason))
            })
        }
    }

    private fun buildTimelineJsonArray(): JsonArray = JsonArray().apply {
        for (item in timeline) {
            add(JsonObject().apply {
                addProperty("source", item.source.toCanonicalSource())
                addNullableString("candidateId", item.candidateId)
                addNullableString("qualityKey", item.qualityKey)
                addProperty("stage", item.stage)
                addProperty("outcome", item.outcome)
                addProperty("durationMs", item.durationMs)
                addNullableString("detail", PlaybackSourceTraceSanitizer.sanitizeErrorText(item.detail))
            })
        }
    }

    private data class SelectedCandidateTrace(
        val playRef: String,
        val title: String,
        val artist: String,
        val score: Double,
        val titleSim: Double,
        val artistSim: Double,
        val durationDiffSec: Int?,
        val durationDiffMs: Long?,
        val sameVersionClass: Boolean,
        val matchedTitleVariant: String?,
        val artistPairs: List<ArtistMatchPair>,
        val aliasEvidence: List<String>,
    )

    private data class RejectedCandidateTrace(
        val playRef: String,
        val title: String,
        val artist: String,
        val titleSim: Double?,
        val artistSim: Double?,
        val durationDiffSec: Int?,
        val durationDiffMs: Long?,
        val score: Double?,
        val reason: String,
        val matchedTitleVariant: String?,
        val artistPairs: List<ArtistMatchPair>,
        val aliasEvidence: List<String>,
        val versionConflict: String?,
    )

    private data class UrlAttemptTrace(
        val candidateId: String?,
        val requestedQualityKey: String?,
        val effectiveQualityKey: String?,
        val fromMatchCache: Boolean,
        val outcome: String,
        val durationMs: Long,
        val urlHost: String?,
        val error: String?,
    )

    private class SourceTraceBuilder(
        val source: String,
        val orderIndex: Int,
    ) {
        var status: String = "attempted"
        var totalDurationMs: Long = 0L
        var summary: String? = null
        var capabilityAllowed: Boolean = true
        var capabilityReason: String? = null
        var matchCacheChecked: Boolean = false
        var matchCacheResult: String? = null
        var searchQuery: String? = null
        var searchRoute: String? = null
        var searchDurationMs: Long? = null
        var searchRawCount: Int? = null
        var searchError: String? = null
        var qualifiedCount: Int? = null
        val searchAttempts = mutableListOf<SearchAttemptTraceRecord>()
        val selectedCandidates = mutableListOf<SelectedCandidateTrace>()
        val rejectedSample = mutableListOf<RejectedCandidateTrace>()
        val urlAttempts = mutableListOf<UrlAttemptTrace>()

        fun toJsonObject(): JsonObject = JsonObject().apply {
            addProperty("source", source)
            addProperty("orderIndex", orderIndex)
            addProperty("status", status)
            addProperty("totalDurationMs", totalDurationMs)
            addNullableString("summary", summary)
            add("capability", JsonObject().apply {
                addProperty("allowed", capabilityAllowed)
                addNullableString("reason", capabilityReason)
            })
            add("matchCache", JsonObject().apply {
                addProperty("checked", matchCacheChecked)
                addNullableString("result", matchCacheResult)
            })
            if (searchQuery != null) {
                add("search", JsonObject().apply {
                    addProperty("query", searchQuery)
                    addNullableString("route", searchRoute)
                    addNullableLong("durationMs", searchDurationMs)
                    addNullableInt("rawCount", searchRawCount)
                    addNullableString("error", searchError)
                })
            } else {
                add("search", JsonNull.INSTANCE)
            }
            if (searchAttempts.isNotEmpty()) {
                add("searchAttempts", JsonArray().apply {
                    for (attempt in searchAttempts) {
                        add(JsonObject().apply {
                            addProperty("query", attempt.query)
                            addNullableString("route", attempt.route)
                            addNullableInt("resultCount", attempt.resultCount)
                            addProperty("elapsedMs", attempt.elapsedMs)
                            addProperty("outcome", attempt.outcome)
                            addNullableString("error", attempt.error)
                        })
                    }
                })
            }
            if (qualifiedCount != null || selectedCandidates.isNotEmpty() || rejectedSample.isNotEmpty()) {
                add("match", JsonObject().apply {
                    addNullableInt("qualifiedCount", qualifiedCount)
                    add("selected", JsonArray().apply {
                        for (sel in selectedCandidates) {
                            add(JsonObject().apply {
                                addProperty("playRef", sel.playRef)
                                addProperty("title", sel.title)
                                addProperty("artist", sel.artist)
                                addProperty("score", sel.score)
                                addProperty("titleSim", sel.titleSim)
                                addProperty("artistSim", sel.artistSim)
                                addNullableInt("durationDiffSec", sel.durationDiffSec)
                                addNullableLong("durationDiffMs", sel.durationDiffMs)
                                addProperty("sameVersionClass", sel.sameVersionClass)
                                addNullableString("matchedTitleVariant", sel.matchedTitleVariant)
                                add("aliasEvidence", JsonArray().apply { sel.aliasEvidence.forEach(::add) })
                                add("artistPairs", artistPairsJson(sel.artistPairs))
                            })
                        }
                    })
                    add("rejectedSample", JsonArray().apply {
                        for (rej in rejectedSample) {
                            add(JsonObject().apply {
                                addProperty("playRef", rej.playRef)
                                addProperty("title", rej.title)
                                addProperty("artist", rej.artist)
                                addNullableDouble("titleSim", rej.titleSim)
                                addNullableDouble("artistSim", rej.artistSim)
                                addNullableInt("durationDiffSec", rej.durationDiffSec)
                                addNullableLong("durationDiffMs", rej.durationDiffMs)
                                addNullableDouble("score", rej.score)
                                addProperty("reason", rej.reason)
                                addNullableString("matchedTitleVariant", rej.matchedTitleVariant)
                                addNullableString("versionConflict", rej.versionConflict)
                                add("aliasEvidence", JsonArray().apply { rej.aliasEvidence.forEach(::add) })
                                add("artistPairs", artistPairsJson(rej.artistPairs))
                            })
                        }
                    })
                })
            } else {
                add("match", JsonNull.INSTANCE)
            }
            add("urlAttempts", JsonArray().apply {
                for (attempt in urlAttempts) {
                    add(JsonObject().apply {
                        addNullableString("candidateId", attempt.candidateId)
                        addNullableString("requestedQualityKey", attempt.requestedQualityKey)
                        addNullableString("effectiveQualityKey", attempt.effectiveQualityKey)
                        addProperty("fromMatchCache", attempt.fromMatchCache)
                        addProperty("outcome", attempt.outcome)
                        addProperty("durationMs", attempt.durationMs)
                        addNullableString("urlHost", attempt.urlHost)
                        addNullableString("error", attempt.error)
                    })
                }
            })
        }
    }

    companion object {
        private const val MAX_REJECTED_SAMPLE = 3
        private val KNOWN_SOURCE_COLUMNS = setOf("kw", "wy", "qq", "kg")
        private val gson = Gson()

        private fun round4(value: Double): Double = (value * 10000.0).roundToLong() / 10000.0

        private fun artistPairsJson(pairs: List<ArtistMatchPair>): JsonArray = JsonArray().apply {
            for (pair in pairs) {
                add(JsonObject().apply {
                    addProperty("originArtist", pair.originArtist)
                    addProperty("candidateArtist", pair.candidateArtist)
                    addProperty("score", round4(pair.score))
                    addProperty("matchedBy", pair.matchedBy)
                    addNullableString("aliasEvidence", pair.aliasEvidence)
                })
            }
        }

        private fun JsonObject.addNullableString(key: String, value: String?) {
            if (value == null) add(key, JsonNull.INSTANCE) else addProperty(key, value)
        }

        private fun JsonObject.addNullableInt(key: String, value: Int?) {
            if (value == null) add(key, JsonNull.INSTANCE) else addProperty(key, value)
        }

        private fun JsonObject.addNullableLong(key: String, value: Long?) {
            if (value == null) add(key, JsonNull.INSTANCE) else addProperty(key, value)
        }

        private fun JsonObject.addNullableDouble(key: String, value: Double?) {
            if (value == null) add(key, JsonNull.INSTANCE) else addProperty(key, value)
        }
    }
}
