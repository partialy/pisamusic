package cn.partialy.pm.player.source

import cn.partialy.pm.fault.ResolvedPlayUrl
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.api.PlaybackQualityChangedException
import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PlaybackSourceResolverTest {

    private val kgSong = SongInfo(
        id = "kg_hash_abc",
        type = SongType.KG,
        name = "晴天",
        artist = "周杰伦",
        coverUrl = "",
        duration = 269,
    )

    private fun rule(
        enabled: Boolean = true,
        mode: PlaybackSourceFallbackMode = PlaybackSourceFallbackMode.PREFER,
        sources: List<SongType> = listOf(SongType.KW, SongType.WY, SongType.QQ),
    ) = PlaybackSourcePolicySnapshot(
        schemaVersion = 1,
        revision = 1,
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

    private class FakeSearchGateway(
        private val enabledSources: Set<SongType> = setOf(SongType.KW, SongType.WY, SongType.QQ),
        private val searchHandler: suspend (SongType, String, Int) -> List<PlaybackMatchCandidate>,
    ) : PlaybackSourceSearchGateway {
        val searchedSources = mutableListOf<SongType>()
        override fun canSearchAndPlay(source: SongType): Boolean = source in enabledSources
        override fun routeFingerprint(source: SongType): String = "route_${source.name}"
        override suspend fun search(source: SongType, keyword: String, limit: Int): List<PlaybackMatchCandidate> {
            searchedSources.add(source)
            return searchHandler(source, keyword, limit)
        }
    }

    private fun lowestFor(type: SongType): DownloadQualityChoice = when (type) {
        SongType.KW -> DownloadQualityChoice.Kuwo("standard")
        SongType.WY -> DownloadQualityChoice.NeteaseLevel("standard")
        SongType.QQ -> DownloadQualityChoice.MusicService(SongType.QQ, "standard")
        SongType.KG -> DownloadQualityChoice.Kugou("128")
        else -> DownloadQualityChoice.Kugou("128")
    }

    private fun createResolver(
        policy: PlaybackSourcePolicySnapshot,
        originalEnabled: Boolean = true,
        gateway: FakeSearchGateway,
        cacheStore: PlaybackSourceMatchCacheStore = InMemoryPlaybackSourceMatchCacheStore(),
        nowMillis: () -> Long = { 10_000L },
        physicalCacheLookup: ((SongInfo, String) -> PhysicalCacheHit?)? = null,
        urlHandler: suspend (SongInfo, DownloadQualityChoice?, Boolean) -> ResolvedPlayUrl,
    ): PlaybackSourceResolver {
        return PlaybackSourceResolver(
            policyProvider = { policy },
            accessStateProvider = { MusicQualityAccessState(loggedIn = true, vipActive = false) },
            isOriginalSourceEnabled = { type -> type != SongType.KG || originalEnabled },
            searchGateway = gateway,
            singleUrlResolver = urlHandler,
            lowestQualitySelector = { type, _ -> lowestFor(type) },
            qualityKeyOf = { _, choice -> choice.toPlaybackQualityKey() },
            isQualityChoiceAllowed = { _, _, _ -> true },
            physicalCacheLookup = physicalCacheLookup,
            matchCache = PlaybackSourceMatchCache(cacheStore, nowMillis),
            clockMillis = nowMillis,
        )
    }

    private fun kwCandidate(id: String = "kw1", title: String = "晴天", artist: String = "周杰伦", index: Int = 0) =
        PlaybackMatchCandidate("kw_$id", SongType.KW, id, title, artist, 269, searchIndex = index)

    private fun wyCandidate(id: String = "wy1", title: String = "晴天", artist: String = "周杰伦", index: Int = 0) =
        PlaybackMatchCandidate("wy_$id", SongType.WY, id, title, artist, 269, searchIndex = index)

    private fun qqCandidate(id: String = "qq1", title: String = "晴天", artist: String = "周杰伦", index: Int = 0) =
        PlaybackMatchCandidate("qq_$id", SongType.QQ, id, title, artist, 269, searchIndex = index)

    @Test
    fun `prefer mode hits kw and never requests kg`() = runBlocking {
        val urlCalls = mutableListOf<SongType>()
        val gateway = FakeSearchGateway { source, _, _ ->
            if (source == SongType.KW) listOf(kwCandidate()) else emptyList()
        }
        val resolver = createResolver(rule(), gateway = gateway) { song, _, _ ->
            urlCalls.add(song.type)
            ResolvedPlayUrl("https://cdn.example/${song.type.name}.mp3")
        }

        val resolved = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertTrue(resolved.isSwitched)
        assertEquals(SongType.KW, resolved.actualSong.type)
        assertEquals("kw:standard", resolved.actualQualityKey)
        assertEquals(listOf(SongType.KW), urlCalls)
        assertEquals(listOf(SongType.KW), gateway.searchedSources)
    }

    @Test
    fun `falls back sequentially kw unmatched to wy failed to qq to kg`() = runBlocking {
        val urlCalls = mutableListOf<SongType>()
        val gateway = FakeSearchGateway { source, _, _ ->
            when (source) {
                SongType.KW -> emptyList()
                SongType.WY -> listOf(wyCandidate())
                SongType.QQ -> listOf(qqCandidate())
                else -> emptyList()
            }
        }
        val resolver = createResolver(rule(), gateway = gateway) { song, _, _ ->
            urlCalls.add(song.type)
            if (song.type == SongType.KG) ResolvedPlayUrl("https://cdn.example/kg.mp3")
            else ResolvedPlayUrl("error")
        }

        val resolved = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertFalse(resolved.isSwitched)
        assertEquals(SongType.KG, resolved.actualSong.type)
        assertEquals(listOf(SongType.WY, SongType.QQ, SongType.KG), urlCalls)
    }

    @Test
    fun `failure mode tries kg first and switches when kg fails`() = runBlocking {
        val urlCalls = mutableListOf<SongType>()
        val gateway = FakeSearchGateway { source, _, _ ->
            if (source == SongType.KW) listOf(kwCandidate()) else emptyList()
        }
        val resolver = createResolver(
            rule(mode = PlaybackSourceFallbackMode.FAILURE),
            gateway = gateway,
        ) { song, _, _ ->
            urlCalls.add(song.type)
            if (song.type == SongType.KG) ResolvedPlayUrl("error")
            else ResolvedPlayUrl("https://cdn.example/kw.mp3")
        }

        val resolved = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertTrue(resolved.isSwitched)
        assertEquals(listOf(SongType.KG, SongType.KW), urlCalls)
    }

    @Test
    fun `platform disabled kg still switches to kw`() = runBlocking {
        val gateway = FakeSearchGateway { source, _, _ ->
            if (source == SongType.KW) listOf(kwCandidate()) else emptyList()
        }
        val resolver = createResolver(rule(), originalEnabled = false, gateway = gateway) { song, _, _ ->
            ResolvedPlayUrl("https://cdn.example/${song.type.name}.mp3")
        }

        val resolved = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertTrue(resolved.isSwitched)
        assertEquals(SongType.KW, resolved.actualSong.type)
    }

    @Test
    fun `listen together active disables fallback and uses kg only`() = runBlocking {
        val gateway = FakeSearchGateway { _, _, _ -> listOf(kwCandidate()) }
        val resolver = createResolver(rule(), gateway = gateway) { song, _, _ ->
            ResolvedPlayUrl("https://cdn.example/${song.type.name}.mp3")
        }

        val resolved = resolver.resolve(PlaybackSourceResolveRequest(kgSong, listenTogetherActive = true))
        assertFalse(resolved.isSwitched)
        assertEquals(SongType.KG, resolved.actualSong.type)
        assertTrue(gateway.searchedSources.isEmpty())
    }

    @Test
    fun `positive cache skips search and stale mapping deletes and researches once`() = runBlocking {
        val cacheStore = InMemoryPlaybackSourceMatchCacheStore()
        var kwSearchCount = 0
        var kwCandidateId = "kw_old"
        var failKwOld = false
        val gateway = FakeSearchGateway { source, _, _ ->
            if (source == SongType.KW) {
                kwSearchCount++
                listOf(kwCandidate(id = kwCandidateId))
            } else {
                emptyList()
            }
        }
        val resolver = createResolver(rule(), gateway = gateway, cacheStore = cacheStore) { song, _, _ ->
            if (failKwOld && song.id == "kw_old") ResolvedPlayUrl("error")
            else ResolvedPlayUrl("https://cdn.example/${song.id}.mp3")
        }

        // 第一次：搜索命中 kw_old 并写入正缓存
        val first = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertEquals("kw_old", first.actualSong.id)
        assertEquals(1, kwSearchCount)

        // 第二次（未失效）：直接命中正缓存，不触发搜索
        val hit = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertEquals("kw_old", hit.actualSong.id)
        assertTrue(hit.fromMatchCache)
        assertEquals(1, kwSearchCount)

        // 第三次（kw_old 失效）：删除旧映射并重搜一次拿到 kw_new
        failKwOld = true
        kwCandidateId = "kw_new"
        val second = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertEquals("kw_new", second.actualSong.id)
        assertEquals(2, kwSearchCount)
    }

    @Test
    fun `search error does not write negative cache while empty qualified writes negative cache`() = runBlocking {
        val cacheStore = InMemoryPlaybackSourceMatchCacheStore()
        var shouldThrow = true
        val gateway = FakeSearchGateway { source, _, _ ->
            if (source == SongType.KW) {
                if (shouldThrow) throw RuntimeException("network boom")
                emptyList()
            } else {
                listOf(wyCandidate())
            }
        }
        val resolver = createResolver(rule(), gateway = gateway, cacheStore = cacheStore) { song, _, _ ->
            ResolvedPlayUrl("https://cdn.example/${song.type.name}.mp3")
        }

        resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        val kwCountAfterErr = gateway.searchedSources.count { it == SongType.KW }
        assertEquals(1, kwCountAfterErr)

        // 上一次是异常，不应该写负缓存，本次还会再搜 KW
        shouldThrow = false
        resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        val kwCountAfterEmpty = gateway.searchedSources.count { it == SongType.KW }
        assertTrue(kwCountAfterEmpty > kwCountAfterErr)

        // 本次是搜索成功但无合格候选，写了负缓存；第三次应直接跳过 KW 搜索
        resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertEquals(kwCountAfterEmpty, gateway.searchedSources.count { it == SongType.KW })
    }

    @Test
    fun `physical cache hit returns immediately without network and respects disabled policy`() = runBlocking {
        val cacheStore = InMemoryPlaybackSourceMatchCacheStore()
        val matchCache = PlaybackSourceMatchCache(cacheStore, { 10_000L })
        val snapshot = rule()
        val r = snapshot.ruleFor(SongType.KG)!!
        matchCache.writePositive(
            originSong = kgSong,
            scored = ScoredMatchCandidate(kwCandidate(), 0.99, 1.0, 1.0, 0, true),
            routeFingerprint = "route_KW",
            paramsFingerprint = r.matchParamsFingerprint(),
            ttlSec = r.matchCacheTtlSec,
            actualQualityKey = "kw:standard",
        )

        val gateway = FakeSearchGateway { _, _, _ -> throw AssertionError("Should not search when physical cache hits") }
        val resolverEnabled = createResolver(
            policy = snapshot,
            gateway = gateway,
            cacheStore = cacheStore,
            physicalCacheLookup = { song, qKey ->
                if (song.type == SongType.KW && song.id == "kw1" && qKey == "kw:standard") {
                    PhysicalCacheHit(song, qKey, "route_KW", "physical_key_1")
                } else {
                    null
                }
            },
        ) { _, _, _ -> throw AssertionError("Should not resolve URL when physical cache hits") }

        val hit = resolverEnabled.resolve(PlaybackSourceResolveRequest(kgSong))
        assertTrue(hit.fromPhysicalCache)
        assertTrue(hit.isSwitched)
        assertEquals(SongType.KW, hit.actualSong.type)

        // 关闭换源后不复用替代源物理缓存
        val resolverDisabled = createResolver(
            policy = rule(enabled = false),
            gateway = gateway,
            cacheStore = cacheStore,
            physicalCacheLookup = { _, _ -> throw AssertionError("Disabled policy must not lookup fallback cache") },
        ) { song, _, _ -> ResolvedPlayUrl("https://cdn.example/${song.type.name}.mp3") }

        val original = resolverDisabled.resolve(PlaybackSourceResolveRequest(kgSong))
        assertFalse(original.fromPhysicalCache)
        assertFalse(original.isSwitched)
        assertEquals(SongType.KG, original.actualSong.type)
    }

    @Test
    fun `absorbs target PlaybackQualityChangedException with resolvedUrl`() = runBlocking {
        val gateway = FakeSearchGateway { source, _, _ ->
            if (source == SongType.WY) listOf(wyCandidate()) else emptyList()
        }
        val resolver = createResolver(
            rule(sources = listOf(SongType.WY)),
            gateway = gateway,
        ) { song, _, _ ->
            if (song.type == SongType.WY) {
                throw PlaybackQualityChangedException(
                    effectiveKey = "wy-level:standard",
                    resolvedUrl = "https://cdn.example/wy-downgraded.mp3",
                    songKey = "WY_wy1",
                )
            }
            ResolvedPlayUrl("https://cdn.example/kg.mp3")
        }

        val resolved = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertTrue(resolved.isSwitched)
        assertEquals(SongType.WY, resolved.actualSong.type)
        assertEquals("https://cdn.example/wy-downgraded.mp3", resolved.url)
        assertEquals("wy-level:standard", resolved.actualQualityKey)
    }

    @Test
    fun `quota exception and cancellation propagate immediately without fallback`() = runBlocking {
        val gateway = FakeSearchGateway { _, _, _ -> listOf(kwCandidate()) }

        val quotaResolver = createResolver(rule(), gateway = gateway) { _, _, _ ->
            throw GuestPlaybackQuotaException("游客次数已用完", exhausted = true)
        }
        try {
            quotaResolver.resolve(PlaybackSourceResolveRequest(kgSong))
            fail("Expected GuestPlaybackQuotaException")
        } catch (expected: GuestPlaybackQuotaException) {
            assertTrue(expected.exhausted)
        }

        val cancelResolver = createResolver(rule(), gateway = gateway) { _, _, _ ->
            throw CancellationException("user cancelled")
        }
        try {
            cancelResolver.resolve(PlaybackSourceResolveRequest(kgSong))
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun `respects max 2 candidates per source and excludedCandidates and throws NoAvailableSourceException`() = runBlocking {
        val triedIds = mutableListOf<String>()
        val gateway = FakeSearchGateway { source, _, _ ->
            if (source == SongType.KW) {
                listOf(
                    kwCandidate("kw1", index = 0),
                    kwCandidate("kw2", index = 1),
                    kwCandidate("kw3", index = 2),
                )
            } else {
                emptyList()
            }
        }
        val resolver = createResolver(
            rule(sources = listOf(SongType.KW)),
            originalEnabled = false,
            gateway = gateway,
        ) { song, _, _ ->
            triedIds.add(song.id)
            ResolvedPlayUrl("error")
        }

        try {
            resolver.resolve(
                PlaybackSourceResolveRequest(
                    song = kgSong,
                    excludedCandidates = setOf("kw_kw1"),
                ),
            )
            fail("Expected NoAvailableSourceException")
        } catch (ex: NoAvailableSourceException) {
            assertEquals("该歌曲无可用源", ex.message)
            assertEquals(listOf("kw2", "kw3"), triedIds)
        }
    }

    @Test
    fun `internal timeout moves on to next source`() = runBlocking {
        val gateway = FakeSearchGateway { source, _, _ ->
            when (source) {
                SongType.KW -> {
                    delay(3_000L) // 超过 SEARCH_TIMEOUT_MS (2500ms)
                    listOf(kwCandidate())
                }
                SongType.WY -> listOf(wyCandidate())
                else -> emptyList()
            }
        }
        val resolver = createResolver(
            rule(sources = listOf(SongType.KW, SongType.WY)),
            gateway = gateway,
        ) { song, _, _ ->
            ResolvedPlayUrl("https://cdn.example/${song.type.name}.mp3")
        }

        val resolved = resolver.resolve(PlaybackSourceResolveRequest(kgSong))
        assertEquals(SongType.WY, resolved.actualSong.type)
    }

    @Test
    fun `v2 enriches artist alias lazily and avoids uncertain negative cache`() = runBlocking {
        val gson = Gson()
        fun readRes(name: String) = requireNotNull(
            this@PlaybackSourceResolverTest.javaClass.classLoader?.getResourceAsStream("playback-source/$name"),
        ).bufferedReader(Charsets.UTF_8).use { it.readText() }

        val krmResp = gson.fromJson(readRes("kg-krm-audio-60576270.json"), KgKrmAudioResponse::class.java)
        val artistResp = gson.fromJson(readRes("kg-artist-mellow.json"), KgArtistDetailResponse::class.java)
        var artistLookups = 0
        val metaGateway = object : PlaybackSourceMetadataGateway {
            override fun canFetchMetadata(source: SongType): Boolean = source == SongType.KG
            override fun routeFingerprint(source: SongType): String = "meta_kg"
            override suspend fun fetchKrmAudio(mixSongId: String) = Result.success(krmResp)
            override suspend fun searchKgForHash(keyword: String, limit: Int) = Result.success(emptyList<SearchSongInfo>())
            override suspend fun fetchArtistDetail(authorId: String): Result<KgArtistDetailResponse> {
                artistLookups += 1
                return Result.success(artistResp)
            }
        }
        val normalizer = PlaybackSourceNormalizer(TraditionalToSimplifiedConverter { it })
        val metaResolver = PlaybackSourceMetadataResolver(
            gateway = metaGateway,
            cache = PlaybackSourceMetadataCache(InMemoryPlaybackSourceMetadataStore()),
            normalizer = normalizer,
            clockMillis = { 10_000L },
        )
        val searchQueries = mutableListOf<String>()
        val searchGateway = FakeSearchGateway(enabledSources = setOf(SongType.KW)) { _, keyword, _ ->
            searchQueries.add(keyword)
            listOf(
                PlaybackMatchCandidate(
                    stableId = "kw_real",
                    source = SongType.KW,
                    playRef = "kw_real",
                    title = "죽을 만큼 아파서 (Feat. 멜로우)",
                    artist = "MC몽",
                    durationSec = 270,
                ),
            )
        }
        val resolver = PlaybackSourceResolver(
            policyProvider = { rule(sources = listOf(SongType.KW)) },
            accessStateProvider = { MusicQualityAccessState(loggedIn = true, vipActive = false) },
            isOriginalSourceEnabled = { false },
            searchGateway = searchGateway,
            singleUrlResolver = { song, _, _ -> ResolvedPlayUrl("https://cdn.example/${song.id}.mp3") },
            lowestQualitySelector = { type, _ -> lowestFor(type) },
            qualityKeyOf = { _, choice -> choice.toPlaybackQualityKey() },
            isQualityChoiceAllowed = { _, _, _ -> true },
            physicalCacheLookup = null,
            matchCache = PlaybackSourceMatchCache(InMemoryPlaybackSourceMatchCacheStore(), nowMillis = { 10_000L }),
            matcher = PlaybackSourceMatcher(normalizer),
            normalizer = normalizer,
            clockMillis = { 10_000L },
            metadataResolver = metaResolver,
        )

        val origin = SongInfo(
            id = "975683AC7C56CCE1467F8B5F018CE867",
            type = SongType.KG,
            name = "죽을 만큼 아파서 (死一样的痛苦)(Feat. 멜로우)",
            artist = "MC 몽、Mellow",
            coverUrl = "",
            duration = 270,
            kgMixSongId = "60576270",
        )
        val resolved = resolver.resolve(PlaybackSourceResolveRequest(origin))
        assertEquals(SongType.KW, resolved.actualSong.type)
        assertEquals("kw_real", resolved.actualSong.id)
        assertEquals(1, artistLookups)
        assertEquals(1, searchQueries.size)
    }
}
