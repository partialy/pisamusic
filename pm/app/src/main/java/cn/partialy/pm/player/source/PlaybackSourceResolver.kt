package cn.partialy.pm.player.source

import cn.partialy.pm.fault.ResolvedPlayUrl
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.matchesSongType
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.api.PlaybackQualityChangedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class PlaybackSourceResolveRequest(
    val song: SongInfo,
    val originalChoice: DownloadQualityChoice? = null,
    val accountGeneration: Long = 0L,
    val listenTogetherActive: Boolean = false,
    val excludedCandidates: Set<String> = emptySet(),
    val allowNetwork: Boolean = true,
    val triggerReason: String = "initial",
)

@Singleton
class PlaybackSourceResolver internal constructor(
    private val policyProvider: () -> PlaybackSourcePolicySnapshot,
    private val accessStateProvider: () -> MusicQualityAccessState,
    private val isOriginalSourceEnabled: (SongType) -> Boolean,
    private val searchGateway: PlaybackSourceSearchGateway,
    private val singleUrlResolver: suspend (SongInfo, DownloadQualityChoice?, Boolean) -> ResolvedPlayUrl,
    private val lowestQualitySelector: (SongType, MusicQualityAccessState) -> DownloadQualityChoice?,
    private val qualityKeyOf: (SongInfo, DownloadQualityChoice) -> String,
    private val isQualityChoiceAllowed: (SongType, DownloadQualityChoice, MusicQualityAccessState) -> Boolean,
    private val physicalCacheLookup: ((SongInfo, String) -> PhysicalCacheHit?)?,
    private val matchCache: PlaybackSourceMatchCache,
    private val matcher: PlaybackSourceMatcher = PlaybackSourceMatcher(),
    private val normalizer: PlaybackSourceNormalizer = PlaybackSourceNormalizer(),
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val traceSink: PlaybackSourceTraceSink = NoOpPlaybackSourceTraceSink,
    private val metadataResolver: PlaybackSourceMetadataResolver? = null,
    private val queryPlanner: PlaybackSourceQueryPlanner = PlaybackSourceQueryPlanner(normalizer),
) {
    @Inject
    constructor(
        configManager: cn.partialy.pm.network.config.ConfigManager,
        searchGateway: PlaybackSourceSearchGateway,
        playUrlGetter: cn.partialy.pm.player.PlayUrlGetter,
        playbackMediaCache: cn.partialy.pm.player.cache.PlaybackMediaCache,
        matchCache: PlaybackSourceMatchCache,
        traceSink: PlaybackSourceTraceSink,
        metadataResolver: PlaybackSourceMetadataResolver,
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    ) : this(
        policyProvider = { configManager.getRuntimeBootstrapState().playbackSourceFallback },
        accessStateProvider = {
            val session = cn.partialy.pm.network.auth.AccountSessionStore.read(context)
            MusicQualityAccessState(session.loggedIn, session.vipActive)
        },
        isOriginalSourceEnabled = { type -> playUrlGetter.isSourceEnabled(type) },
        searchGateway = searchGateway,
        singleUrlResolver = { song, choice, allowFallback ->
            playUrlGetter.getUrl(song, choice, allowFallback)
        },
        lowestQualitySelector = { type, access ->
            PlaybackSourceQualitySelector.selectLowestAllowedQuality(type, access)
        },
        qualityKeyOf = { song, choice ->
            playUrlGetter.cacheQualityKey(song, choice.toPlaybackQualityKey())
        },
        isQualityChoiceAllowed = { type, choice, access ->
            MusicQualityAccessPolicy.isPlaybackChoiceAllowed(type, choice, access)
        },
        physicalCacheLookup = { actualSong, actualQualityKey ->
            if (playbackMediaCache.isPhysicalCacheReady(actualSong, actualQualityKey)) {
                PhysicalCacheHit(
                    actualSong = actualSong,
                    actualQualityKey = actualQualityKey,
                    actualRouteIdentity = playUrlGetter.originRouteIdentity(actualSong).orEmpty(),
                    cacheKey = playbackMediaCache.cacheKeyOf(actualSong, actualQualityKey),
                )
            } else {
                null
            }
        },
        matchCache = matchCache,
        traceSink = traceSink,
        metadataResolver = metadataResolver,
    )

    private data class InFlightKey(
        val originKey: String,
        val accountGeneration: Long,
        val listenTogetherActive: Boolean,
        val excluded: Set<String>,
        val originalChoiceKey: String?,
        val allowNetwork: Boolean,
    )

    private val inFlightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<InFlightKey, Deferred<ResolvedPlaybackSource>>()

    /** 一起听活跃态跳过换源调度时，补充记录一条决策轨迹。 */
    internal fun recordListenTogetherSkipped(
        song: SongInfo,
        originalChoice: DownloadQualityChoice?,
        triggerReason: String = "initial",
    ) {
        val policy = policyProvider()
        val rule = policy.ruleFor(song.type) ?: return
        if (!rule.enabled) return
        val now = clockMillis()
        val access = accessStateProvider()
        val collector = PlaybackSourceTraceCollector(
            originSong = song,
            originalChoice = originalChoice,
            triggerReason = triggerReason,
            policy = policy,
            rule = rule,
            access = access,
            listenTogetherActive = true,
            allowNetwork = true,
            excludedCandidates = emptySet(),
            startedAtMs = now,
        )
        collector.markSkipReason("listen_together_active")
        val resolvedQuality = originalChoice?.let { qualityKeyOf(song, it) } ?: "auto"
        persistTraceSafely(
            collector.buildRecord(
                endedAtMs = now,
                finalOutcome = "skipped_listen_together",
                actualSong = song,
                actualQualityKey = resolvedQuality,
                isSwitched = false,
            ),
        )
    }

    suspend fun resolve(request: PlaybackSourceResolveRequest): ResolvedPlaybackSource {
        val song = request.song
        require(song.availableForPlayback) { "song is disabled" }

        val key = InFlightKey(
            originKey = "${song.type}_${song.id}",
            accountGeneration = request.accountGeneration,
            listenTogetherActive = request.listenTogetherActive,
            excluded = request.excludedCandidates,
            originalChoiceKey = request.originalChoice?.toPlaybackQualityKey(),
            allowNetwork = request.allowNetwork,
        )

        val existing = inFlight[key]
        if (existing != null && existing.isActive) {
            return existing.await()
        }

        val parent = kotlin.coroutines.coroutineContext[cn.partialy.pm.logging.trace.RequestTraceContext]
        val deferred = inFlightScope.async(parent ?: kotlin.coroutines.EmptyCoroutineContext) {
            try {
                cn.partialy.pm.logging.trace.withPlaybackDiagnosticScope("resolve", song.type.name) {
                    resolveInternal(request)
                }
            } finally {
                inFlight.remove(key)
            }
        }
        val raced = inFlight.putIfAbsent(key, deferred)
        if (raced != null && raced.isActive) {
            deferred.cancel()
            return raced.await()
        }
        return deferred.await()
    }

    private suspend fun resolveInternal(request: PlaybackSourceResolveRequest): ResolvedPlaybackSource {
        val startedAtMs = clockMillis()
        val song = request.song
        val policy = policyProvider()
        val rule = policy.ruleFor(song.type)
        val access = accessStateProvider()
        val attempts = mutableListOf<PlaybackSourceAttempt>()
        val collector = if (rule != null && rule.enabled) {
            PlaybackSourceTraceCollector(
                originSong = song,
                originalChoice = request.originalChoice,
                triggerReason = request.triggerReason,
                policy = policy,
                rule = rule,
                access = access,
                listenTogetherActive = request.listenTogetherActive,
                allowNetwork = request.allowNetwork,
                excludedCandidates = request.excludedCandidates,
                startedAtMs = startedAtMs,
            )
        } else {
            null
        }

        // 一起听房间活跃态或未启用自动换源：固定仅走原源
        if (request.listenTogetherActive || rule == null || !rule.enabled) {
            if (request.listenTogetherActive) {
                collector?.markSkipReason("listen_together_active")
            }
            if (!isOriginalSourceEnabled(song.type)) {
                collector?.recordCapability(song.type, allowed = false, reason = "skipped_disabled")
                collector?.setTimeline(attempts)
                collector?.let {
                    persistTraceSafely(
                        it.buildRecord(
                            endedAtMs = clockMillis(),
                            finalOutcome = if (request.listenTogetherActive) "skipped_listen_together" else "no_available_source",
                            failedStage = "capability",
                            errorSummary = "原音源已禁用",
                        ),
                    )
                }
                throw NoAvailableSourceException("原音源已禁用", attempts)
            }
            if (!request.allowNetwork) {
                collector?.markSkipReason(if (request.listenTogetherActive) "listen_together_active" else "network_disallowed")
                collector?.setTimeline(attempts)
                collector?.let {
                    persistTraceSafely(
                        it.buildRecord(
                            endedAtMs = clockMillis(),
                            finalOutcome = if (request.listenTogetherActive) "skipped_listen_together" else "no_available_source",
                            failedStage = "capability",
                            errorSummary = "离线恢复未命中缓存",
                        ),
                    )
                }
                throw NoAvailableSourceException("离线恢复未命中缓存", attempts)
            }
            val resolved = try {
                resolveOriginalSingleSource(song, request.originalChoice, attempts, policy.revision, collector)
            } catch (error: Throwable) {
                collector?.setTimeline(attempts)
                collector?.let {
                    persistTraceSafely(
                        it.buildRecord(
                            endedAtMs = clockMillis(),
                            finalOutcome = if (error is CancellationException) "cancelled" else "terminal_error",
                            failedStage = "resolve_url",
                            errorSummary = error.message ?: "原源取链异常",
                        ),
                    )
                }
                throw error
            }
            if (resolved == null) {
                collector?.setTimeline(attempts)
                collector?.let {
                    persistTraceSafely(
                        it.buildRecord(
                            endedAtMs = clockMillis(),
                            finalOutcome = if (request.listenTogetherActive) "skipped_listen_together" else "no_available_source",
                            failedStage = "resolve_url",
                            errorSummary = attempts.lastOrNull()?.detail ?: "该歌曲无可用源",
                        ),
                    )
                }
                throw NoAvailableSourceException("该歌曲无可用源", attempts)
            }
            collector?.setTimeline(attempts)
            collector?.let {
                persistTraceSafely(
                    it.buildRecord(
                        endedAtMs = clockMillis(),
                        finalOutcome = if (request.listenTogetherActive) "skipped_listen_together" else "origin_success",
                        actualSong = resolved.actualSong,
                        actualQualityKey = resolved.actualQualityKey,
                        isSwitched = false,
                    ),
                )
            }
            return resolved
        }

        // 先尝试已验证映射对应的完整物理缓存（零网络复用，按规则顺序优先检查）
        val physicalHit = findPhysicalCacheHit(song, rule, access, request.excludedCandidates)
        collector?.recordPhysicalCacheCheck(physicalHit)
        if (physicalHit != null) {
            collector?.markSkipReason("physical_cache_hit")
            collector?.setTimeline(attempts)
            collector?.let {
                persistTraceSafely(
                    it.buildRecord(
                        endedAtMs = clockMillis(),
                        finalOutcome = "physical_cache_hit",
                        actualSong = physicalHit.actualSong,
                        actualQualityKey = physicalHit.actualQualityKey,
                        isSwitched = physicalHit.actualSong.type != song.type,
                        fromMatchCache = true,
                        fromPhysicalCache = true,
                    ),
                )
            }
            return ResolvedPlaybackSource(
                originalSong = song,
                actualSong = physicalHit.actualSong,
                actualQualityKey = physicalHit.actualQualityKey,
                url = "",
                isSwitched = physicalHit.actualSong.type != song.type,
                fromPhysicalCache = true,
                fromMatchCache = true,
                policyRevision = policy.revision,
                attempts = attempts,
                routeIdentity = physicalHit.actualRouteIdentity,
            )
        }

        if (!request.allowNetwork) {
            collector?.markSkipReason("network_disallowed")
            collector?.setTimeline(attempts)
            collector?.let {
                persistTraceSafely(
                    it.buildRecord(
                        endedAtMs = clockMillis(),
                        finalOutcome = "no_available_source",
                        failedStage = "capability",
                        errorSummary = "离线恢复未命中缓存",
                    ),
                )
            }
            throw NoAvailableSourceException("离线恢复未命中缓存", attempts)
        }

        val deadlineMs = clockMillis() + TOTAL_TIMEOUT_MS
        val order = rule.buildOrder()
        var enteredFallback = false
        val metadataState = SharedMetadataState()

        try {
            return withTimeout(TOTAL_TIMEOUT_MS) {
                for ((orderIndex, targetSource) in order.withIndex()) {
                    val remainingTotal = deadlineMs - clockMillis()
                    if (remainingTotal <= 0L) break

                    if (targetSource == song.type) {
                        if (!isOriginalSourceEnabled(song.type)) {
                            attempts.add(
                                PlaybackSourceAttempt(
                                    source = targetSource,
                                    stage = "capability",
                                    outcome = "skipped_disabled",
                                ),
                            )
                            collector?.recordCapability(targetSource, allowed = false, reason = "skipped_disabled")
                            continue
                        }
                        collector?.recordCapability(targetSource, allowed = true, reason = null)
                        val originalResolved = runCatchingWithTerminalPropagate {
                            withTimeout(remainingTotal.coerceAtMost(PER_SOURCE_TIMEOUT_MS)) {
                                resolveOriginalSingleSource(song, request.originalChoice, attempts, policy.revision, collector)
                            }
                        }
                        if (originalResolved != null) {
                            if (!enteredFallback) {
                                collector?.markSkipReason("origin_success")
                            }
                            collector?.setTimeline(attempts)
                            collector?.let {
                                persistTraceSafely(
                                    it.buildRecord(
                                        endedAtMs = clockMillis(),
                                        finalOutcome = "origin_success",
                                        actualSong = originalResolved.actualSong,
                                        actualQualityKey = originalResolved.actualQualityKey,
                                        isSwitched = false,
                                    ),
                                )
                            }
                            return@withTimeout originalResolved
                        }
                        continue
                    }

                    enteredFallback = true
                    collector?.markEnteredFallback()

                    if (!searchGateway.canSearchAndPlay(targetSource)) {
                        attempts.add(
                            PlaybackSourceAttempt(
                                source = targetSource,
                                stage = "capability",
                                outcome = "skipped_unavailable",
                            ),
                        )
                        collector?.recordCapability(targetSource, allowed = false, reason = "skipped_unavailable")
                        continue
                    }
                    collector?.recordCapability(targetSource, allowed = true, reason = null)

                    // prefer 模式给最后的原音源保留一次完整取链机会，不能只因前序换源超时就跳过。
                    val originReserve = if (song.type in order.drop(orderIndex + 1) && isOriginalSourceEnabled(song.type)) {
                        URL_TIMEOUT_MS + 250L
                    } else 0L
                    val sourceBudget = (remainingTotal - originReserve).coerceAtMost(PER_SOURCE_TIMEOUT_MS)
                    if (sourceBudget <= 0L) continue
                    val resolved = runCatchingWithTerminalPropagate {
                        withTimeout(sourceBudget) {
                            resolveTargetSource(
                                originSong = song,
                                targetSource = targetSource,
                                rule = rule,
                                revision = policy.revision,
                                access = access,
                                excludedCandidates = request.excludedCandidates,
                                metadataState = metadataState,
                                resolveDeadlineMs = deadlineMs,
                                attempts = attempts,
                                collector = collector,
                            )
                        }
                    }
                    if (resolved != null) {
                        collector?.setTimeline(attempts)
                        collector?.let {
                            persistTraceSafely(
                                it.buildRecord(
                                    endedAtMs = clockMillis(),
                                    finalOutcome = "switched_success",
                                    actualSong = resolved.actualSong,
                                    actualQualityKey = resolved.actualQualityKey,
                                    isSwitched = true,
                                    fromMatchCache = resolved.fromMatchCache,
                                    fromPhysicalCache = resolved.fromPhysicalCache,
                                ),
                            )
                        }
                        return@withTimeout resolved
                    }
                }
                val lastAttempt = attempts.lastOrNull()
                val summary = attempts.lastOrNull { !it.detail.isNullOrBlank() }?.detail ?: "该歌曲无可用源"
                collector?.setTimeline(attempts)
                collector?.let {
                    persistTraceSafely(
                        it.buildRecord(
                            endedAtMs = clockMillis(),
                            finalOutcome = "no_available_source",
                            failedStage = lastAttempt?.stage,
                            errorSummary = summary,
                        ),
                    )
                }
                throw NoAvailableSourceException("该歌曲无可用源", attempts)
            }
        } catch (timeout: TimeoutCancellationException) {
            attempts.add(
                PlaybackSourceAttempt(
                    source = song.type,
                    stage = "total_budget",
                    outcome = "timeout",
                    detail = timeout.message,
                ),
            )
            collector?.setTimeline(attempts)
            collector?.let {
                persistTraceSafely(
                    it.buildRecord(
                        endedAtMs = clockMillis(),
                        finalOutcome = "timeout",
                        failedStage = "total_budget",
                        errorSummary = timeout.message ?: "换源总预算超时",
                    ),
                )
            }
            throw NoAvailableSourceException("该歌曲无可用源", attempts, timeout)
        } catch (cancelled: CancellationException) {
            collector?.setTimeline(attempts)
            collector?.let {
                persistTraceSafely(
                    it.buildRecord(
                        endedAtMs = clockMillis(),
                        finalOutcome = "cancelled",
                        failedStage = attempts.lastOrNull()?.stage,
                        errorSummary = "播放解析已取消",
                    ),
                )
            }
            throw cancelled
        } catch (noSource: NoAvailableSourceException) {
            throw noSource
        } catch (terminal: Throwable) {
            collector?.setTimeline(attempts)
            collector?.let {
                persistTraceSafely(
                    it.buildRecord(
                        endedAtMs = clockMillis(),
                        finalOutcome = "terminal_error",
                        failedStage = attempts.lastOrNull()?.stage,
                        errorSummary = terminal.message ?: terminal.javaClass.simpleName,
                    ),
                )
            }
            throw terminal
        }
    }

    private fun persistTraceSafely(record: PlaybackSourceTraceRecord) {
        if (record.finalOutcome in setOf("no_available_source", "timeout", "terminal_error")) {
            runCatching { traceSink.insert(record) }
        }
    }

    private fun findPhysicalCacheHit(
        originSong: SongInfo,
        rule: PlaybackSourceFallbackRuleSnapshot,
        access: MusicQualityAccessState,
        excludedCandidates: Set<String>,
    ): PhysicalCacheHit? {
        val lookup = physicalCacheLookup ?: return null
        val paramsFp = rule.matchParamsFingerprint()
        val mappings = matchCache.findValidPositiveMappings(
            originSong = originSong,
            paramsFingerprint = paramsFp,
            routeFingerprintOf = searchGateway::routeFingerprint,
        )
        if (mappings.isEmpty()) return null

        val allowedTargets = rule.sources.toSet()
        for (target in rule.sources) {
            if (target !in allowedTargets || !searchGateway.canSearchAndPlay(target)) continue
            val entry = mappings.firstOrNull { it.targetSource == target } ?: continue
            val candidateSong = entry.toCandidate()?.toSongInfo() ?: continue
            if ("${candidateSong.type.toCanonicalSource()}_${candidateSong.id}" in excludedCandidates) continue
            val qualityChoice = entry.actualQualityKey
                ?.substringBefore("|ms=")
                ?.let(::playbackQualityChoiceFromKey)
                ?.takeIf { it.matchesSongType(target) && isQualityChoiceAllowed(target, it, access) }
                ?: lowestQualitySelector(target, access)
                ?: continue
            val qualityKey = qualityKeyOf(candidateSong, qualityChoice)
            val hit = lookup(candidateSong, qualityKey)
            if (hit != null) return hit
        }
        return null
    }

    private suspend fun resolveOriginalSingleSource(
        song: SongInfo,
        originalChoice: DownloadQualityChoice?,
        attempts: MutableList<PlaybackSourceAttempt>,
        revision: Int,
        collector: PlaybackSourceTraceCollector?,
    ): ResolvedPlaybackSource? {
        val startMs = clockMillis()
        val requestedKey = originalChoice?.toPlaybackQualityKey()
        val result = try {
            withTimeout(URL_TIMEOUT_MS) {
                singleUrlResolver(song, originalChoice, true)
            }
        } catch (error: Throwable) {
            val elapsed = clockMillis() - startMs
            val outcome = if (error is TimeoutCancellationException) "timeout" else "error"
            attempts.add(
                PlaybackSourceAttempt(
                    source = song.type,
                    candidateId = song.id,
                    qualityKey = requestedKey,
                    stage = "resolve_url",
                    outcome = outcome,
                    durationMs = elapsed,
                    detail = error.message,
                ),
            )
            collector?.recordUrlAttempt(
                source = song.type,
                candidateId = song.id,
                requestedQualityKey = requestedKey,
                effectiveQualityKey = null,
                fromMatchCache = false,
                outcome = outcome,
                durationMs = elapsed,
                rawUrl = null,
                error = error.message,
            )
            if (PlaybackSourceErrorClassifier.isTerminalNonSourceError(error)) {
                throw error
            }
            return null
        }

        val elapsed = clockMillis() - startMs
        if (!isValidHttpUrl(result.url)) {
            attempts.add(
                PlaybackSourceAttempt(
                    source = song.type,
                    candidateId = song.id,
                    qualityKey = requestedKey,
                    stage = "resolve_url",
                    outcome = "invalid_url",
                    durationMs = elapsed,
                ),
            )
            collector?.recordUrlAttempt(
                source = song.type,
                candidateId = song.id,
                requestedQualityKey = requestedKey,
                effectiveQualityKey = null,
                fromMatchCache = false,
                outcome = "invalid_url",
                durationMs = elapsed,
                rawUrl = result.url,
                error = "返回地址无效",
            )
            return null
        }

        val resolvedQuality = originalChoice?.let { qualityKeyOf(song, it) } ?: "auto"
        attempts.add(
            PlaybackSourceAttempt(
                source = song.type,
                candidateId = song.id,
                qualityKey = resolvedQuality,
                stage = "resolve_url",
                outcome = "success",
                durationMs = elapsed,
            ),
        )
        collector?.recordUrlAttempt(
            source = song.type,
            candidateId = song.id,
            requestedQualityKey = requestedKey ?: "auto",
            effectiveQualityKey = resolvedQuality,
            fromMatchCache = false,
            outcome = "success",
            durationMs = elapsed,
            rawUrl = result.url,
            error = null,
        )
        return ResolvedPlaybackSource(
            originalSong = song,
            actualSong = song,
            actualQualityKey = resolvedQuality,
            url = result.url,
            isSwitched = false,
            policyRevision = revision,
            trace = result.trace,
            attempts = attempts.toList(),
        )
    }

    private class SharedMetadataState(
        var resolvedOnce: Boolean = false,
        var metadata: TrackMatchMetadata? = null,
        var aliasEnrichedOnce: Boolean = false,
    )

    private suspend fun resolveTargetSource(
        originSong: SongInfo,
        targetSource: SongType,
        rule: PlaybackSourceFallbackRuleSnapshot,
        revision: Int,
        access: MusicQualityAccessState,
        excludedCandidates: Set<String>,
        metadataState: SharedMetadataState,
        resolveDeadlineMs: Long,
        attempts: MutableList<PlaybackSourceAttempt>,
        collector: PlaybackSourceTraceCollector?,
    ): ResolvedPlaybackSource? {
        val routeFp = searchGateway.routeFingerprint(targetSource)
        val paramsFp = rule.matchParamsFingerprint()

        val cached = matchCache.read(originSong, targetSource, routeFp, paramsFp)
        if (cached != null) {
            if (cached.isNegative) {
                attempts.add(
                    PlaybackSourceAttempt(
                        source = targetSource,
                        stage = "match_cache",
                        outcome = "negative_hit",
                    ),
                )
                collector?.recordMatchCache(targetSource, "negative_hit")
                return null
            }

            val cachedCandidate = cached.toCandidate()
            val excludedKey = cachedCandidate?.let { "${it.source.toCanonicalSource()}_${it.playRef}" }
            if (cachedCandidate != null && excludedKey !in excludedCandidates) {
                collector?.recordMatchCache(targetSource, "hit")
                val cachedResolved = tryCandidateUrl(
                    originSong = originSong,
                    candidate = cachedCandidate,
                    matchScore = cached.matchScore,
                    fromMatchCache = true,
                    revision = revision,
                    access = access,
                    attempts = attempts,
                    collector = collector,
                )
                if (cachedResolved != null) {
                    return cachedResolved
                }
                // 缓存候选失效：删映射并允许本次重新搜索一次
                matchCache.invalidate(originSong, targetSource, routeFp, paramsFp)
                collector?.recordMatchCache(targetSource, "stale_invalidated")
            } else if (cachedCandidate != null) {
                collector?.recordMatchCache(targetSource, "excluded_candidate")
            }
        } else {
            collector?.recordMatchCache(targetSource, "miss")
        }

        // Lazy per-resolve 元数据校正（跨目标源共享一次，仅在缓存未命中且需要搜索时触发）
        if (metadataResolver != null && !metadataState.resolvedOnce) {
            metadataState.resolvedOnce = true
            val outcome = metadataResolver.resolveOriginMetadata(
                song = originSong,
                deadlineMs = resolveDeadlineMs,
            )
            metadataState.metadata = outcome.metadata
            collector?.recordMatchingMetadata(outcome)
        }

        val queries = queryPlanner.planQueries(originSong, metadataState.metadata)
        if (queries.isEmpty()) return null

        val sourceSearchDeadline = clockMillis() + SEARCH_TIMEOUT_MS
        val mergedByKey = LinkedHashMap<String, PlaybackMatchCandidate>()
        var anySearchFailedOrTimedOut = false
        var aliasLookupTransientFailure = false
        var primarySearchRecorded = false
        var latestDiagnostics = RankedMatchDiagnostics(emptyList(), emptyList())
        var ranked = mutableListOf<ScoredMatchCandidate>()
        var excludedRejections = mutableListOf<RejectedMatchCandidate>()

        for (query in queries) {
            val remainingSearch = (sourceSearchDeadline - clockMillis()).coerceAtMost(resolveDeadlineMs - clockMillis())
            if (remainingSearch <= 40L) {
                anySearchFailedOrTimedOut = true
                break
            }

            val searchStartMs = clockMillis()
            val rawCandidates = try {
                withTimeout(remainingSearch) {
                    searchGateway.search(targetSource, query, rule.searchLimit)
                }
            } catch (error: Throwable) {
                val searchElapsed = clockMillis() - searchStartMs
                val outcome = if (error is TimeoutCancellationException) "timeout" else "error"
                anySearchFailedOrTimedOut = true
                attempts.add(
                    PlaybackSourceAttempt(
                        source = targetSource,
                        stage = "search",
                        outcome = outcome,
                        durationMs = searchElapsed,
                        detail = error.message,
                    ),
                )
                if (!primarySearchRecorded) {
                    primarySearchRecorded = true
                    collector?.recordSearch(
                        source = targetSource,
                        query = query,
                        route = routeFp.take(16),
                        durationMs = searchElapsed,
                        rawCount = null,
                        error = error.message ?: outcome,
                    )
                }
                collector?.recordSearchAttempt(
                    targetSource,
                    SearchAttemptTraceRecord(
                        query = query,
                        route = routeFp.take(16),
                        resultCount = null,
                        elapsedMs = searchElapsed,
                        outcome = outcome,
                        error = error.message ?: outcome,
                    ),
                )
                if (PlaybackSourceErrorClassifier.isTerminalNonSourceError(error)) {
                    throw error
                }
                break
            }

            val searchElapsed = clockMillis() - searchStartMs
            attempts.add(
                PlaybackSourceAttempt(
                    source = targetSource,
                    stage = "search",
                    outcome = "ok_${rawCandidates.size}",
                    durationMs = searchElapsed,
                ),
            )
            if (!primarySearchRecorded) {
                primarySearchRecorded = true
                collector?.recordSearch(
                    source = targetSource,
                    query = query,
                    route = routeFp.take(16),
                    durationMs = searchElapsed,
                    rawCount = rawCandidates.size,
                    error = null,
                )
            }
            collector?.recordSearchAttempt(
                targetSource,
                SearchAttemptTraceRecord(
                    query = query,
                    route = routeFp.take(16),
                    resultCount = rawCandidates.size,
                    elapsedMs = searchElapsed,
                    outcome = "ok",
                ),
            )

            for (cand in rawCandidates) {
                val key = "${cand.source.toCanonicalSource()}_${cand.playRef}"
                if (key !in mergedByKey) {
                    mergedByKey[key] = cand
                }
            }

            val mergedList = mergedByKey.values.toList()
            latestDiagnostics = matcher.rankCandidatesWithDiagnostics(
                origin = originSong,
                candidates = mergedList,
                minMatchScore = rule.minMatchScore,
                maxDurationDiffSec = rule.maxDurationDiffSec,
                originMetadata = metadataState.metadata,
            )

            ranked = mutableListOf()
            excludedRejections = mutableListOf()
            for (scored in latestDiagnostics.qualified) {
                val candidateKey = "${scored.candidate.source.toCanonicalSource()}_${scored.candidate.playRef}"
                if (candidateKey in excludedCandidates) {
                    excludedRejections.add(
                        RejectedMatchCandidate(
                            candidate = scored.candidate,
                            reason = "excluded_candidate",
                            titleSim = scored.titleSim,
                            artistSim = scored.artistSim,
                            durationDiffSec = scored.durationDiffSec,
                            durationDiffMs = scored.durationDiffMs,
                            score = scored.score,
                        ),
                    )
                } else {
                    ranked.add(scored)
                }
            }

            // 若当前轮无合格候选且存在跨语言未配对歌手，在剩余预算内查一次歌手官方别名后重排（不浪费下一轮重搜）
            val currentMeta = metadataState.metadata
            if (ranked.isEmpty() &&
                mergedList.isNotEmpty() &&
                metadataResolver != null &&
                currentMeta != null &&
                !metadataState.aliasEnrichedOnce
            ) {
                val needAuthorIds = matcher.findAuthorIdsNeedingAliasLookup(
                    origin = originSong,
                    originMetadata = currentMeta,
                    candidates = mergedList,
                    minMatchScore = rule.minMatchScore,
                    maxDurationDiffSec = rule.maxDurationDiffSec,
                )
                if (needAuthorIds.isNotEmpty()) {
                    metadataState.aliasEnrichedOnce = true
                    val (enrichedMeta, transientFail) = metadataResolver.enrichArtistAliases(
                        metadata = currentMeta,
                        targetAuthorIds = needAuthorIds,
                        deadlineMs = resolveDeadlineMs,
                    )
                    aliasLookupTransientFailure = transientFail
                    metadataState.metadata = enrichedMeta
                    collector?.updateMatchingMetadata(enrichedMeta)

                    latestDiagnostics = matcher.rankCandidatesWithDiagnostics(
                        origin = originSong,
                        candidates = mergedList,
                        minMatchScore = rule.minMatchScore,
                        maxDurationDiffSec = rule.maxDurationDiffSec,
                        originMetadata = enrichedMeta,
                    )
                    ranked = mutableListOf()
                    excludedRejections = mutableListOf()
                    for (scored in latestDiagnostics.qualified) {
                        val candidateKey = "${scored.candidate.source.toCanonicalSource()}_${scored.candidate.playRef}"
                        if (candidateKey in excludedCandidates) {
                            excludedRejections.add(
                                RejectedMatchCandidate(
                                    candidate = scored.candidate,
                                    reason = "excluded_candidate",
                                    titleSim = scored.titleSim,
                                    artistSim = scored.artistSim,
                                    durationDiffSec = scored.durationDiffSec,
                                    durationDiffMs = scored.durationDiffMs,
                                    score = scored.score,
                                ),
                            )
                        } else {
                            ranked.add(scored)
                        }
                    }
                }
            }

            if (ranked.isNotEmpty()) {
                break
            }
        }

        collector?.recordMatch(
            source = targetSource,
            qualified = ranked,
            rejected = latestDiagnostics.rejected + excludedRejections,
        )

        if (ranked.isEmpty()) {
            val uncertain = anySearchFailedOrTimedOut ||
                excludedRejections.isNotEmpty() ||
                aliasLookupTransientFailure ||
                metadataState.metadata?.transientEnrichmentFailure == true
            if (!uncertain) {
                matchCache.writeNegative(
                    originSong = originSong,
                    targetSource = targetSource,
                    routeFingerprint = routeFp,
                    paramsFingerprint = paramsFp,
                    ttlSec = rule.negativeCacheTtlSec,
                )
            }
            attempts.add(
                PlaybackSourceAttempt(
                    source = targetSource,
                    stage = "match",
                    outcome = "no_qualified_candidate",
                ),
            )
            return null
        }

        for (scored in ranked.take(MAX_CANDIDATES_PER_SOURCE)) {
            val resolved = tryCandidateUrl(
                originSong = originSong,
                candidate = scored.candidate,
                matchScore = scored.score,
                fromMatchCache = false,
                revision = revision,
                access = access,
                attempts = attempts,
                collector = collector,
            )
            if (resolved != null) {
                matchCache.writePositive(
                    originSong = originSong,
                    scored = scored,
                    routeFingerprint = routeFp,
                    paramsFingerprint = paramsFp,
                    ttlSec = rule.matchCacheTtlSec,
                    actualQualityKey = resolved.actualQualityKey,
                    actualRouteIdentity = resolved.routeIdentity,
                )
                return resolved
            }
        }
        return null
    }

    private suspend fun tryCandidateUrl(
        originSong: SongInfo,
        candidate: PlaybackMatchCandidate,
        matchScore: Double?,
        fromMatchCache: Boolean,
        revision: Int,
        access: MusicQualityAccessState,
        attempts: MutableList<PlaybackSourceAttempt>,
        collector: PlaybackSourceTraceCollector?,
    ): ResolvedPlaybackSource? {
        val candidateSong = candidate.toSongInfo()
        val qualityChoice = lowestQualitySelector(candidate.source, access)
        if (qualityChoice == null) {
            attempts.add(
                PlaybackSourceAttempt(
                    source = candidate.source,
                    candidateId = candidate.playRef,
                    stage = "quality_select",
                    outcome = "no_allowed_quality",
                ),
            )
            collector?.recordUrlAttempt(
                source = candidate.source,
                candidateId = candidate.playRef,
                requestedQualityKey = null,
                effectiveQualityKey = null,
                fromMatchCache = fromMatchCache,
                outcome = "no_allowed_quality",
                durationMs = 0L,
                rawUrl = null,
                error = "当前账号无可用播放音质",
            )
            return null
        }

        val requestedQualityKey = qualityChoice.toPlaybackQualityKey()
        val startMs = clockMillis()
        try {
            val result = withTimeout(URL_TIMEOUT_MS) {
                singleUrlResolver(candidateSong, qualityChoice, false)
            }
            val elapsed = clockMillis() - startMs
            if (!isValidHttpUrl(result.url)) {
                attempts.add(
                    PlaybackSourceAttempt(
                        source = candidate.source,
                        candidateId = candidate.playRef,
                        qualityKey = requestedQualityKey,
                        stage = "resolve_url",
                        outcome = "invalid_url",
                        durationMs = elapsed,
                    ),
                )
                collector?.recordUrlAttempt(
                    source = candidate.source,
                    candidateId = candidate.playRef,
                    requestedQualityKey = requestedQualityKey,
                    effectiveQualityKey = null,
                    fromMatchCache = fromMatchCache,
                    outcome = "invalid_url",
                    durationMs = elapsed,
                    rawUrl = result.url,
                    error = "返回地址无效",
                )
                return null
            }

            val actualQualityKey = qualityKeyOf(candidateSong, qualityChoice)
            val outcome = if (fromMatchCache) "cache_hit_success" else "success"
            attempts.add(
                PlaybackSourceAttempt(
                    source = candidate.source,
                    candidateId = candidate.playRef,
                    qualityKey = actualQualityKey,
                    stage = "resolve_url",
                    outcome = outcome,
                    durationMs = elapsed,
                ),
            )
            collector?.recordUrlAttempt(
                source = candidate.source,
                candidateId = candidate.playRef,
                requestedQualityKey = requestedQualityKey,
                effectiveQualityKey = actualQualityKey,
                fromMatchCache = fromMatchCache,
                outcome = outcome,
                durationMs = elapsed,
                rawUrl = result.url,
                error = null,
            )
            return ResolvedPlaybackSource(
                originalSong = originSong,
                actualSong = candidateSong,
                actualQualityKey = actualQualityKey,
                url = result.url,
                isSwitched = true,
                fromMatchCache = fromMatchCache,
                matchScore = matchScore,
                policyRevision = revision,
                trace = result.trace,
                attempts = attempts.toList(),
                routeIdentity = candidate.routeIdentity,
            )
        } catch (changed: PlaybackQualityChangedException) {
            val elapsed = clockMillis() - startMs
            // 内部消化替代源音质降级异常：带合法 resolvedUrl 时直接绑定目标源有效档位，不二次取链、不改原 KG 设置
            val effectiveChoice = playbackQualityChoiceFromKey(changed.effectiveKey)
            val resolvedUrl = changed.resolvedUrl
            if (effectiveChoice != null &&
                effectiveChoice.matchesSongType(candidate.source) &&
                isQualityChoiceAllowed(candidate.source, effectiveChoice, access) &&
                isValidHttpUrl(resolvedUrl)
            ) {
                val actualQualityKey = qualityKeyOf(candidateSong, effectiveChoice)
                attempts.add(
                    PlaybackSourceAttempt(
                        source = candidate.source,
                        candidateId = candidate.playRef,
                        qualityKey = actualQualityKey,
                        stage = "resolve_url",
                        outcome = "quality_downgraded_accepted",
                        durationMs = elapsed,
                    ),
                )
                collector?.recordUrlAttempt(
                    source = candidate.source,
                    candidateId = candidate.playRef,
                    requestedQualityKey = requestedQualityKey,
                    effectiveQualityKey = actualQualityKey,
                    fromMatchCache = fromMatchCache,
                    outcome = "quality_downgraded_accepted",
                    durationMs = elapsed,
                    rawUrl = resolvedUrl,
                    error = null,
                )
                return ResolvedPlaybackSource(
                    originalSong = originSong,
                    actualSong = candidateSong,
                    actualQualityKey = actualQualityKey,
                    url = resolvedUrl!!,
                    isSwitched = true,
                    fromMatchCache = fromMatchCache,
                    matchScore = matchScore,
                    policyRevision = revision,
                    attempts = attempts.toList(),
                    routeIdentity = candidate.routeIdentity,
                )
            }
            attempts.add(
                PlaybackSourceAttempt(
                    source = candidate.source,
                    candidateId = candidate.playRef,
                    qualityKey = changed.effectiveKey,
                    stage = "resolve_url",
                    outcome = "quality_changed_rejected",
                    durationMs = elapsed,
                ),
            )
            collector?.recordUrlAttempt(
                source = candidate.source,
                candidateId = candidate.playRef,
                requestedQualityKey = requestedQualityKey,
                effectiveQualityKey = changed.effectiveKey,
                fromMatchCache = fromMatchCache,
                outcome = "quality_changed_rejected",
                durationMs = elapsed,
                rawUrl = resolvedUrl,
                error = "音质变更校验未通过",
            )
            return null
        } catch (error: Throwable) {
            val elapsed = clockMillis() - startMs
            val outcome = if (error is TimeoutCancellationException) "timeout" else "error"
            attempts.add(
                PlaybackSourceAttempt(
                    source = candidate.source,
                    candidateId = candidate.playRef,
                    qualityKey = requestedQualityKey,
                    stage = "resolve_url",
                    outcome = outcome,
                    durationMs = elapsed,
                    detail = error.message,
                ),
            )
            collector?.recordUrlAttempt(
                source = candidate.source,
                candidateId = candidate.playRef,
                requestedQualityKey = requestedQualityKey,
                effectiveQualityKey = null,
                fromMatchCache = fromMatchCache,
                outcome = outcome,
                durationMs = elapsed,
                rawUrl = null,
                error = error.message,
            )
            if (PlaybackSourceErrorClassifier.isTerminalNonSourceError(error)) {
                throw error
            }
            return null
        }
    }

    private suspend inline fun <T> runCatchingWithTerminalPropagate(
        block: () -> T?,
    ): T? {
        return try {
            block()
        } catch (error: Throwable) {
            if (PlaybackSourceErrorClassifier.isTerminalNonSourceError(error)) {
                throw error
            }
            null
        }
    }

    private fun buildSearchQuery(song: SongInfo): String {
        val title = normalizer.cleanTokensText(song.name).ifBlank { song.name.trim() }
        val artist = normalizer.normalizeArtists(song.artist).joinToString(" ").ifBlank { song.artist.trim() }
        return listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ").trim()
    }

    private fun isValidHttpUrl(value: String?): Boolean {
        val parsed = value?.toHttpUrlOrNull() ?: return false
        return parsed.scheme == "http" || parsed.scheme == "https"
    }

    companion object {
        const val SEARCH_TIMEOUT_MS = 2_500L
        const val URL_TIMEOUT_MS = 3_500L
        const val PER_SOURCE_TIMEOUT_MS = 6_000L
        const val TOTAL_TIMEOUT_MS = 15_000L
        const val MAX_CANDIDATES_PER_SOURCE = 2
    }
}
