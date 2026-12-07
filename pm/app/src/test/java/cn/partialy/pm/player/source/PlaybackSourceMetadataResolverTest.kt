package cn.partialy.pm.player.source

import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.SearchSongResponse
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PlaybackSourceMetadataResolverTest {
    private val gson = Gson()
    private val normalizer = PlaybackSourceNormalizer(TraditionalToSimplifiedConverter { it })

    private fun readResource(name: String): String =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("playback-source/$name"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun originSong(mixId: String? = "60576270") = SongInfo(
        id = "975683AC7C56CCE1467F8B5F018CE867",
        type = SongType.KG,
        name = "죽을 만큼 아파서 (死一样的痛苦)(Feat. 멜로우)",
        artist = "MC 몽、Mellow",
        coverUrl = "",
        duration = 270,
        kgMixSongId = mixId,
    )

    private class FakeMetadataGateway(
        private val krmFn: suspend (String) -> Result<KgKrmAudioResponse> = { Result.failure(IllegalStateException("no krm")) },
        private val searchFn: suspend (String, Int) -> Result<List<SearchSongInfo>> = { _, _ -> Result.success(emptyList()) },
        private val artistFn: suspend (String) -> Result<KgArtistDetailResponse> = { Result.failure(IllegalStateException("no artist")) },
    ) : PlaybackSourceMetadataGateway {
        var krmCalls = 0
        var searchCalls = 0
        var artistCalls = 0

        override fun canFetchMetadata(source: SongType): Boolean = source == SongType.KG
        override fun routeFingerprint(source: SongType): String = "meta_route_kg"
        override suspend fun fetchKrmAudio(mixSongId: String): Result<KgKrmAudioResponse> {
            krmCalls += 1
            return krmFn(mixSongId)
        }
        override suspend fun searchKgForHash(keyword: String, limit: Int): Result<List<SearchSongInfo>> {
            searchCalls += 1
            return searchFn(keyword, limit)
        }
        override suspend fun fetchArtistDetail(authorId: String): Result<KgArtistDetailResponse> {
            artistCalls += 1
            return artistFn(authorId)
        }
    }

    @Test
    fun `cache hit avoids remote krm and search calls`() = runBlocking {
        val krmResp = gson.fromJson(readResource("kg-krm-audio-60576270.json"), KgKrmAudioResponse::class.java)
        val gw = FakeMetadataGateway(krmFn = { Result.success(krmResp) })
        val cache = PlaybackSourceMetadataCache(InMemoryPlaybackSourceMetadataStore())
        val resolver = PlaybackSourceMetadataResolver(gw, cache, normalizer, clockMillis = { 10_000L })

        val first = resolver.resolveOriginMetadata(originSong(), deadlineMs = 25_000L)
        assertEquals(MetadataCacheStatus.MISS_FETCHED, first.cacheStatus)
        assertEquals(1, gw.krmCalls)

        val second = resolver.resolveOriginMetadata(originSong(), deadlineMs = 25_000L)
        assertEquals(MetadataCacheStatus.CACHE_HIT, second.cacheStatus)
        assertEquals(1, gw.krmCalls)
    }

    @Test
    fun `falls back to exact hash search when krm fails`() = runBlocking {
        val rawObj = JsonParser.parseString(readResource("kg-search-core.json")).asJsonObject
        val searchData = gson.fromJson(rawObj.getAsJsonObject("data"), SearchSongResponse::class.java)
        val gw = FakeMetadataGateway(
            krmFn = { Result.failure(IllegalStateException("krm 502")) },
            searchFn = { _, _ -> Result.success(searchData.lists) },
        )
        val cache = PlaybackSourceMetadataCache(InMemoryPlaybackSourceMetadataStore())
        val resolver = PlaybackSourceMetadataResolver(gw, cache, normalizer, clockMillis = { 10_000L })

        val outcome = resolver.resolveOriginMetadata(originSong(), deadlineMs = 25_000L)
        assertEquals(MetadataCacheStatus.MISS_FETCHED, outcome.cacheStatus)
        assertEquals(MatchMetadataSource.KG_SEARCH_EXACT_HASH, outcome.metadata?.provenance)
        assertEquals(1, gw.krmCalls)
        assertEquals(1, gw.searchCalls)
    }

    @Test
    fun `merges concurrent metadata requests via single flight`() = runBlocking {
        val krmResp = gson.fromJson(readResource("kg-krm-audio-60576270.json"), KgKrmAudioResponse::class.java)
        val gw = FakeMetadataGateway(krmFn = {
            delay(60)
            Result.success(krmResp)
        })
        val cache = PlaybackSourceMetadataCache(InMemoryPlaybackSourceMetadataStore())
        val resolver = PlaybackSourceMetadataResolver(gw, cache, normalizer, clockMillis = { 10_000L })

        val results = listOf(
            async { resolver.resolveOriginMetadata(originSong(), deadlineMs = 25_000L) },
            async { resolver.resolveOriginMetadata(originSong(), deadlineMs = 25_000L) },
        ).awaitAll()

        assertEquals(1, gw.krmCalls)
        assertNotNull(results[0].metadata)
        assertNotNull(results[1].metadata)
    }

    @Test
    fun `propagates CancellationException from gateway`() = runBlocking {
        val gw = FakeMetadataGateway(krmFn = { throw CancellationException("cancelled") })
        val cache = PlaybackSourceMetadataCache(InMemoryPlaybackSourceMetadataStore())
        val resolver = PlaybackSourceMetadataResolver(gw, cache, normalizer, clockMillis = { 10_000L })

        try {
            resolver.resolveOriginMetadata(originSong(), deadlineMs = 25_000L)
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun `enriches artist alias and caches result`() = runBlocking {
        val krmResp = gson.fromJson(readResource("kg-krm-audio-60576270.json"), KgKrmAudioResponse::class.java)
        val artistResp = gson.fromJson(readResource("kg-artist-mellow.json"), KgArtistDetailResponse::class.java)
        val gw = FakeMetadataGateway(
            krmFn = { Result.success(krmResp) },
            artistFn = { Result.success(artistResp) },
        )
        val cache = PlaybackSourceMetadataCache(InMemoryPlaybackSourceMetadataStore())
        val resolver = PlaybackSourceMetadataResolver(gw, cache, normalizer, clockMillis = { 10_000L })

        val originMeta = resolver.resolveOriginMetadata(originSong(), deadlineMs = 25_000L).metadata!!
        val (enriched, transientFail) = resolver.enrichArtistAliases(originMeta, listOf("96582"), deadlineMs = 25_000L)
        assertTrue(!transientFail)
        assertEquals(1, gw.artistCalls)
        val mellow = enriched.artists.first { it.sourceArtistId == "96582" }
        assertTrue("멜로우" in mellow.aliases)

        // Second call hits artist cache
        resolver.enrichArtistAliases(originMeta, listOf("96582"), deadlineMs = 25_000L)
        assertEquals(1, gw.artistCalls)
    }
}
