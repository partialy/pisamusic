package cn.partialy.pm.player.source

import cn.partialy.pm.fault.ResolvedPlayUrl
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toPlaybackQualityKey
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PlaybackSourceTraceTest {

    private val originSong = SongInfo(
        id = "kg_origin_1",
        type = SongType.KG,
        name = "晴天",
        artist = "周杰伦",
        coverUrl = "",
        duration = 269,
    )

    private fun policy(
        enabled: Boolean = true,
        mode: PlaybackSourceFallbackMode = PlaybackSourceFallbackMode.PREFER,
        sources: List<SongType> = listOf(SongType.KW, SongType.WY, SongType.QQ),
    ) = PlaybackSourcePolicySnapshot(
        schemaVersion = 1,
        revision = 7,
        rules = mapOf(
            SongType.KG to PlaybackSourceFallbackRuleSnapshot(
                origin = SongType.KG,
                enabled = enabled,
                mode = mode,
                sources = sources,
                minMatchScore = 0.85,
                maxDurationDiffSec = 5,
                searchLimit = 10,
                matchCacheTtlSec = 604800,
                negativeCacheTtlSec = 600,
            ),
        ),
    )

    private class FakeGateway(
        private val searchFn: suspend (SongType, String, Int) -> List<PlaybackMatchCandidate>,
    ) : PlaybackSourceSearchGateway {
        override fun canSearchAndPlay(source: SongType): Boolean = true
        override fun routeFingerprint(source: SongType): String = "fp_${source.name}"
        override suspend fun search(source: SongType, keyword: String, limit: Int): List<PlaybackMatchCandidate> =
            searchFn(source, keyword, limit)
    }

    private fun createResolver(
        snapshot: PlaybackSourcePolicySnapshot,
        sink: InMemoryPlaybackSourceTraceStore,
        gateway: PlaybackSourceSearchGateway,
        cacheStore: PlaybackSourceMatchCacheStore = InMemoryPlaybackSourceMatchCacheStore(),
        physicalCacheLookup: ((SongInfo, String) -> PhysicalCacheHit?)? = null,
        urlFn: suspend (SongInfo, DownloadQualityChoice?, Boolean) -> ResolvedPlayUrl,
    ): PlaybackSourceResolver {
        return PlaybackSourceResolver(
            policyProvider = { snapshot },
            accessStateProvider = { MusicQualityAccessState(loggedIn = true, vipActive = false) },
            isOriginalSourceEnabled = { true },
            searchGateway = gateway,
            singleUrlResolver = urlFn,
            lowestQualitySelector = { type, _ ->
                when (type) {
                    SongType.KW -> DownloadQualityChoice.Kuwo("standard")
                    SongType.WY -> DownloadQualityChoice.NeteaseLevel("standard")
                    SongType.QQ -> DownloadQualityChoice.MusicService(SongType.QQ, "standard")
                    else -> DownloadQualityChoice.Kugou("128")
                }
            },
            qualityKeyOf = { _, choice -> choice.toPlaybackQualityKey() },
            isQualityChoiceAllowed = { _, _, _ -> true },
            physicalCacheLookup = physicalCacheLookup,
            matchCache = PlaybackSourceMatchCache(cacheStore, { 1_000_000L }),
            clockMillis = { 1_000_000L },
            traceSink = sink,
        )
    }

    @Test
    fun `matcher diagnostics captures structured rejection reasons`() {
        val matcher = PlaybackSourceMatcher(
            PlaybackSourceNormalizer(converter = TraditionalToSimplifiedConverter { it }),
        )
        val candidates = listOf(
            PlaybackMatchCandidate("1", SongType.KW, "1", "晴天 (DJ)", "周杰伦", 269, searchIndex = 0),
            PlaybackMatchCandidate("2", SongType.KW, "2", "晴天", "周杰伦", 310, searchIndex = 1),
            PlaybackMatchCandidate("3", SongType.KW, "3", "晴天", "其他歌手", 269, searchIndex = 2),
            PlaybackMatchCandidate("4", SongType.KW, "4", "晴天", "周杰伦", 268, searchIndex = 3),
        )
        val diag = matcher.rankCandidatesWithDiagnostics(
            origin = originSong,
            candidates = candidates,
            minMatchScore = 0.85,
            maxDurationDiffSec = 5,
        )
        assertEquals(1, diag.qualified.size)
        assertEquals("4", diag.qualified[0].candidate.playRef)
        assertEquals(3, diag.rejected.size)
        assertEquals("strong_version_conflict", diag.rejected[0].reason)
        assertEquals("duration_diff_exceeded", diag.rejected[1].reason)
        assertEquals("artist_sim_below_min", diag.rejected[2].reason)
    }

    @Test
    fun `disabled policy records no trace while enabled policy records full multi-source trace`() = runBlocking {
        val sink = InMemoryPlaybackSourceTraceStore()
        val gateway = FakeGateway { source, _, _ ->
            when (source) {
                SongType.KW -> listOf(
                    PlaybackMatchCandidate("kw1", SongType.KW, "kw1", "晴天 (DJ)", "周杰伦", 269),
                    PlaybackMatchCandidate("kw2", SongType.KW, "kw2", "晴天", "周杰伦", 290),
                    PlaybackMatchCandidate("kw3", SongType.KW, "kw3", "晴天", "林俊杰", 269),
                    PlaybackMatchCandidate("kw4", SongType.KW, "kw4", "晴天", "李荣浩", 269),
                )
                SongType.WY -> listOf(
                    PlaybackMatchCandidate("wy1", SongType.WY, "wy1", "晴天", "周杰伦", 269),
                )
                else -> emptyList()
            }
        }

        val disabledResolver = createResolver(policy(enabled = false), sink, gateway) { _, _, _ ->
            ResolvedPlayUrl("https://cdn.example/kg.mp3?token=secret")
        }
        disabledResolver.resolve(PlaybackSourceResolveRequest(originSong))
        assertEquals(0, sink.snapshot().size)

        val enabledResolver = createResolver(policy(enabled = true), sink, gateway) { song, _, _ ->
            ResolvedPlayUrl("https://cdn.example/${song.type.name}.mp3?token=secret123")
        }
        val resolved = enabledResolver.resolve(
            PlaybackSourceResolveRequest(originSong, triggerReason = "cdn_recovery"),
        )
        assertTrue(resolved.isSwitched)
        assertEquals(SongType.WY, resolved.actualSong.type)

        val traces = sink.snapshot()
        assertEquals(1, traces.size)
        val trace = traces[0]
        assertEquals("cdn_recovery", trace.triggerReason)
        assertEquals(7, trace.policyRevision)
        assertEquals("prefer", trace.policyMode)
        assertTrue(trace.enteredFallback)
        assertEquals("switched_success", trace.finalOutcome)
        assertEquals("wy", trace.actualSource)
        assertEquals("wy1", trace.actualSongId)
        assertTrue(trace.isSwitched)
        assertNull(trace.qqInfoJson)
        assertNull(trace.kgInfoJson)

        val kwJson = JsonParser.parseString(trace.kwInfoJson).asJsonObject
        assertEquals("no_match", kwJson.get("status").asString)
        val rejectedSample = kwJson.getAsJsonObject("match").getAsJsonArray("rejectedSample")
        assertEquals(3, rejectedSample.size())
        assertEquals("strong_version_conflict", rejectedSample[0].asJsonObject.get("reason").asString)

        val wyJson = JsonParser.parseString(trace.wyInfoJson).asJsonObject
        assertEquals("success", wyJson.get("status").asString)
        val urlAttempt = wyJson.getAsJsonArray("urlAttempts")[0].asJsonObject
        assertEquals("https://cdn.example/WY.mp3", urlAttempt.get("urlHost").asString)
    }

    @Test
    fun `listen together active and physical cache hit and exhaustion record expected outcomes`() = runBlocking {
        val sink = InMemoryPlaybackSourceTraceStore()
        val emptyGateway = FakeGateway { _, _, _ -> emptyList() }

        // 1. Listen together active
        val resolver = createResolver(policy(enabled = true), sink, emptyGateway) { _, _, _ ->
            ResolvedPlayUrl("https://cdn.example/kg.mp3")
        }
        resolver.resolve(PlaybackSourceResolveRequest(originSong, listenTogetherActive = true))
        val ltTrace = sink.snapshot().last()
        assertFalse(ltTrace.enteredFallback)
        assertEquals("listen_together_active", ltTrace.skipReason)
        assertEquals("skipped_listen_together", ltTrace.finalOutcome)

        // 2. Physical cache hit (seed positive mapping first)
        val snap = policy(enabled = true)
        val rule = snap.ruleFor(SongType.KG)!!
        val cacheStore = InMemoryPlaybackSourceMatchCacheStore()
        val matchCache = PlaybackSourceMatchCache(cacheStore, { 1_000_000L })
        val cachedCandidate = PlaybackMatchCandidate("kw_kw_cached", SongType.KW, "kw_cached", "晴天", "周杰伦", 269)
        matchCache.writePositive(
            originSong = originSong,
            scored = ScoredMatchCandidate(cachedCandidate, 0.99, 1.0, 1.0, 0, true),
            routeFingerprint = emptyGateway.routeFingerprint(SongType.KW),
            paramsFingerprint = rule.matchParamsFingerprint(),
            ttlSec = 3600,
            actualQualityKey = "kw:standard",
            actualRouteIdentity = "route_kw",
        )
        val cachedSong = cachedCandidate.toSongInfo()
        val cacheResolver = createResolver(
            snap,
            sink,
            emptyGateway,
            cacheStore = cacheStore,
            physicalCacheLookup = { _, _ ->
                PhysicalCacheHit(cachedSong, "kw:standard", "route_kw", "cache_key_1")
            },
        ) { _, _, _ ->
            fail("Should not call network on physical cache hit")
            ResolvedPlayUrl("")
        }
        cacheResolver.resolve(PlaybackSourceResolveRequest(originSong))
        val cacheTrace = sink.snapshot().last()
        assertFalse(cacheTrace.enteredFallback)
        assertEquals("physical_cache_hit", cacheTrace.finalOutcome)
        assertTrue(cacheTrace.fromPhysicalCache)
        assertEquals("kw", cacheTrace.actualSource)

        // 3. Exhaustion -> no_available_source
        val failResolver = createResolver(policy(enabled = true), sink, emptyGateway) { _, _, _ ->
            throw IllegalStateException("upstream failed")
        }
        try {
            failResolver.resolve(PlaybackSourceResolveRequest(originSong))
            fail("Expected NoAvailableSourceException")
        } catch (_: NoAvailableSourceException) {
            // expected
        }
        val failTrace = sink.snapshot().last()
        assertTrue(failTrace.enteredFallback)
        assertEquals("no_available_source", failTrace.finalOutcome)
        assertNotNull(failTrace.failedStage)
    }

    @Test
    fun `in-memory store trims to max 500 evicting uploaded records first`() {
        val store = InMemoryPlaybackSourceTraceStore(maxRecords = 500)
        for (i in 1..505) {
            store.insert(
                PlaybackSourceTraceRecord(
                    traceId = "trace-$i",
                    occurredAt = i.toLong() * 1000L,
                    triggerReason = "initial",
                    policyRevision = 1,
                    policyMode = "prefer",
                    enteredFallback = true,
                    originSource = "kg",
                    originSongId = "song-$i",
                    originTitle = "Title $i",
                    originArtist = "Artist",
                    originInfoJson = "{}",
                    finalOutcome = "switched_success",
                    isUploaded = i <= 10,
                ),
            )
        }
        val all = store.snapshot()
        assertEquals(500, all.size)
        val ids = all.map { it.traceId }.toSet()
        // Oldest 5 uploaded records (trace-1..trace-5) should be evicted first
        assertFalse("trace-1" in ids)
        assertFalse("trace-5" in ids)
        assertTrue("trace-6" in ids)
        assertTrue("trace-505" in ids)

        val pending = store.pendingTraces(limit = 5)
        assertEquals(5, pending.size)
        assertEquals("trace-11", pending[0].traceId)
        store.markUploaded(listOf("trace-11", "trace-12"), uploadedAt = 9_999_999L)
        assertEquals("trace-13", store.pendingTraces(limit = 1).first().traceId)

        val uploadItem = pending[0].toUploadItem()
        assertEquals("trace-11", uploadItem.traceId)
        assertEquals("kg", uploadItem.originSource)

        assertEquals(
            "https://cdn.example/track.mp3",
            PlaybackSourceTraceSanitizer.stripUrlQuery("https://cdn.example/track.mp3?sign=abc&exp=123"),
        )
        assertEquals(
            "请求失败 https://cdn.example/api",
            PlaybackSourceTraceSanitizer.sanitizeErrorText("请求失败 https://cdn.example/api?token=secret"),
        )
    }

    @Test
    fun `trace records matchingMetadata and searchAttempts cleanly`() {
        val collector = PlaybackSourceTraceCollector(
            originSong = originSong,
            originalChoice = DownloadQualityChoice.Kugou("128"),
            triggerReason = "initial",
            policy = policy(),
            rule = policy().ruleFor(SongType.KG)!!,
            access = MusicQualityAccessState(loggedIn = true, vipActive = false),
            listenTogetherActive = false,
            allowNetwork = true,
            excludedCandidates = emptySet(),
            startedAtMs = 1_000L,
        )
        collector.recordMatchingMetadata(
            MetadataResolveOutcome(
                metadata = TrackMatchMetadata(
                    primaryTitle = "晴天",
                    rawTitle = "晴天",
                    artists = listOf(MatchArtist("周杰伦", "100")),
                    durationMs = 269000L,
                    provenance = MatchMetadataSource.KG_KRM,
                    identityVerified = true,
                ),
                cacheStatus = MetadataCacheStatus.MISS_FETCHED,
                elapsedMs = 45L,
            ),
        )
        collector.recordSearchAttempt(
            SongType.KW,
            SearchAttemptTraceRecord(
                query = "晴天 周杰伦",
                route = "fp",
                resultCount = 3,
                elapsedMs = 80L,
                outcome = "ok",
            ),
        )
        val record = collector.buildRecord(endedAtMs = 1_200L, finalOutcome = "switched_success")
        val originJson = JsonParser.parseString(record.originInfoJson).asJsonObject
        val metaJson = originJson.getAsJsonObject("matchingMetadata")
        assertNotNull(metaJson)
        assertEquals("KG_KRM", metaJson.get("source").asString)
        assertEquals("MISS_FETCHED", metaJson.get("cacheStatus").asString)

        val kwJson = JsonParser.parseString(record.kwInfoJson).asJsonObject
        assertEquals(1, kwJson.getAsJsonArray("searchAttempts").size())
    }
}
