package cn.partialy.pm.network.kglite

import cn.partialy.pm.R
import cn.partialy.pm.listen.supportsListenTogether
import cn.partialy.pm.model.BootstrapMusicQuality
import cn.partialy.pm.model.BootstrapMusicSource
import cn.partialy.pm.model.BootstrapMusicSources
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.KgLiteQualityPanelMapper
import cn.partialy.pm.model.KgLiteSearchEnvelope
import cn.partialy.pm.model.SearchSongInfo
import cn.partialy.pm.model.SearchSongResponse
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.canDownload
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.qualityOptionsForSongType
import cn.partialy.pm.model.toCanonicalSong
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.model.toSongInfo
import cn.partialy.pm.network.api.KgLiteApiService
import cn.partialy.pm.network.api.KgLitePlayLinkRequest
import cn.partialy.pm.network.api.KgLiteQualityItemDto
import cn.partialy.pm.network.api.KgLiteQualityState
import cn.partialy.pm.network.api.KgLiteSongQualitiesPayload
import cn.partialy.pm.network.api.KgLiteSongQualitiesResponse
import cn.partialy.pm.network.api.PlaybackQualityChangedException
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.RuntimeEndpointInterceptor
import cn.partialy.pm.network.config.RuntimeEndpointKind
import cn.partialy.pm.network.repository.KgLiteRepository
import cn.partialy.pm.network.search.toKgLiteSearchTrackRow
import cn.partialy.pm.nfc.ui.NfcUiLauncher
import cn.partialy.pm.player.KgLiteSinglePostResolver
import cn.partialy.pm.player.PersistedSong
import cn.partialy.pm.player.cache.CacheIdentity
import cn.partialy.pm.player.history.toHistorySong
import cn.partialy.pm.player.toPersistedSong
import cn.partialy.pm.player.toSongInfo
import cn.partialy.pm.share.toShareCreateRequest
import cn.partialy.pm.sync.SyncPayloads
import com.google.gson.Gson
import com.google.gson.JsonObject
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class KgLiteIntegrationContractTest {
    private val gson = Gson()
    private val httpsScheme = "https" + "://"
    private val httpScheme = "http" + "://"
    private val gatewayHost = listOf("gateway", "partialy", "cn").joinToString(".")
    private val gatewayBase = "$httpsScheme$gatewayHost"
    private val kgLiteBase = "$gatewayBase/kg-lite-service/"

    private val baseEndpoints = ConfigManager.RuntimeEndpoints(
        kgBaseUrl = "$gatewayBase/kg-service/",
        wyBaseUrl = "$gatewayBase/wy-service/",
        proxyBaseUrl = "$gatewayBase/proxy-service/",
        kwBaseUrl = "$gatewayBase/kw-service/",
        kgSongUrl = "$gatewayBase/kg-service/song/url",
        wySongUrl = "$gatewayBase/wy-service/song/url",
        wySongUrlV1 = "$gatewayBase/wy-service/song/url/v1",
        msBaseUrl = "$gatewayBase/music-service/",
        kgLiteBaseUrl = kgLiteBase,
    )

    private fun bootstrapState(
        musicSources: BootstrapMusicSources? = null,
        kgLiteUrl: String = kgLiteBase,
    ): ConfigManager.RuntimeBootstrapState = ConfigManager.RuntimeBootstrapState(
        endpoints = baseEndpoints.copy(kgLiteBaseUrl = kgLiteUrl),
        gatewaySign = ConfigManager.RuntimeGatewaySign("secret", "as"),
        gatewayEndpointPrefixes = setOf(baseEndpoints.kgBaseUrl, baseEndpoints.msBaseUrl, kgLiteUrl),
        musicSources = musicSources,
    )

    @Test
    fun `wire source mapping is explicit and unknown source never falls back to KG`() {
        assertEquals("kg-lite", SongType.KGL.toCanonicalSource())
        assertEquals(SongType.KGL, SongType.fromCanonicalSourceOrNull("kg-lite"))
        assertEquals(SongType.KGL, SongType.fromCanonicalSourceOrNull(" KG-LITE "))
        assertEquals(SongType.KG, SongType.fromCanonicalSourceOrNull("kg"))
        assertNull(SongType.fromCanonicalSourceOrNull("kgl"))
        assertNull(SongType.fromCanonicalSourceOrNull("future-source"))
    }

    @Test
    fun `legacy bootstrap disables KL while direct search can work without the link endpoint`() {
        val legacyState = bootstrapState(musicSources = null)
        assertFalse(MusicSourceRuntime.can(SongType.KGL, MusicCapability.SEARCH, legacyState))
        assertFalse(MusicSourceRuntime.can(SongType.KGL, MusicCapability.PLAY, legacyState))
        assertFalse(MusicSourceRuntime.can(SongType.KGL, MusicCapability.QUALITY, legacyState))
        assertNull(MusicSourceRuntime.kgLiteServiceBaseUrl(legacyState))

        val blankUrlState = bootstrapState(
            musicSources = BootstrapMusicSources(
                sources = mapOf(
                    "kg-lite" to BootstrapMusicSource(
                        enabled = true,
                        trial = false,
                        capabilities = listOf("search", "play", "quality"),
                        serviceBaseUrl = "   ",
                    ),
                ),
                kuwo = null,
            ),
        )
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.SEARCH, blankUrlState))
        assertFalse(MusicSourceRuntime.can(SongType.KGL, MusicCapability.PLAY, blankUrlState))
        assertNull(MusicSourceRuntime.kgLiteServiceBaseUrl(blankUrlState))

        val loopbackHost = listOf("127", "0", "0", "1").joinToString(".")
        val httpUrlState = bootstrapState(
            musicSources = BootstrapMusicSources(
                sources = mapOf(
                    "kg-lite" to BootstrapMusicSource(
                        enabled = true,
                        trial = false,
                        capabilities = listOf("search", "play", "quality"),
                        serviceBaseUrl = "$httpScheme$loopbackHost:31002/",
                    ),
                ),
                kuwo = null,
            ),
        )
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.SEARCH, httpUrlState))
        assertFalse(MusicSourceRuntime.can(SongType.KGL, MusicCapability.PLAY, httpUrlState))
    }

    @Test
    fun `enabled kg-lite opens core song actions through bootstrap capabilities`() {
        val enabledState = bootstrapState(
            musicSources = BootstrapMusicSources(
                sources = mapOf(
                    "kg-lite" to BootstrapMusicSource(
                        enabled = true,
                        trial = false,
                        capabilities = listOf("search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share"),
                        serviceBaseUrl = "$gatewayBase/kg-lite-service",
                    ),
                ),
                kuwo = null,
            ),
        )
        assertEquals(kgLiteBase, MusicSourceRuntime.kgLiteServiceBaseUrl(enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.SEARCH, enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.PLAY, enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.QUALITY, enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.DOWNLOAD, enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.LYRICS, enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.FAVORITE, enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.PLAYLIST, enabledState))
        assertFalse(MusicSourceRuntime.can(SongType.KGL, MusicCapability.PLAYLIST_TRACKS, enabledState))
        assertTrue(MusicSourceRuntime.can(SongType.KGL, MusicCapability.SHARE, enabledState))
        val hash = "8909E1809908CD8E3BF6CF85D98B93F0"
        assertTrue(MusicSourceRuntime.canShareSong(SongType.KGL, hash, enabledState))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.KGL, hash, enabledState, localMode = true))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.KGL, "invalid-hash", enabledState))
        assertTrue(DownloadQualityChoice.KugouLite("128").canDownload(SongType.KGL))
        assertFalse(DownloadQualityChoice.KugouLite("preview").canDownload(SongType.KGL))
    }

    @Test
    fun `runtime endpoint interceptor rewrites kgl placeholder and rejects unavailable address`() {
        var current = baseEndpoints
        val interceptor = RuntimeEndpointInterceptor(endpointProvider = { current })
        var capturedUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                capturedUrl = chain.request().url.toString()
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody(null))
                    .build()
            }
            .build()

        client.newCall(
            Request.Builder()
                .url("${RuntimeEndpointKind.KGL.placeholderBaseUrl}search?keywords=%E7%A8%BB%E9%A6%99&type=song&page=1&pagesize=20")
                .build(),
        ).execute().close()
        assertEquals(
            "${kgLiteBase}search?keywords=%E7%A8%BB%E9%A6%99&type=song&page=1&pagesize=20",
            capturedUrl,
        )

        current = ConfigManager.createUnavailableEndpoints()
        val failure = runCatching {
            client.newCall(Request.Builder().url("${RuntimeEndpointKind.KGL.placeholderBaseUrl}search").build()).execute().close()
        }.exceptionOrNull()
        assertEquals("酷狗概念版服务地址不可用", failure?.message)
    }

    @Test
    fun `search mapper uses FileHash AlbumID and exact MixSongID never Audioid`() {
        val coverHost = listOf("imge", "kugou", "com").joinToString(".")
        val coverSample = "$httpScheme$coverHost/stdmusic/{size}/20210101.jpg"
        val rawJson = """
            {
              "FileHash": "8909E1809908CD8E3BF6CF85D98B93F0",
              "HQFileHash": "21AC928E1D68EC3632EF2CAE68718201",
              "SQFileHash": "36AB2C542AF54578EFD376A4E2C57C1F",
              "SongName": "稻香",
              "SingerName": "周杰伦",
              "AlbumID": "960399",
              "AlbumName": "魔杰座",
              "MixSongID": "32042828",
              "Audioid": 332453,
              "Duration": 223,
              "Image": "$coverSample"
            }
        """.trimIndent()
        val parsed = gson.fromJson(rawJson, SearchSongInfo::class.java)
        val row = requireNotNull(parsed.toKgLiteSearchTrackRow())
        assertEquals(SongType.KGL, row.source)
        assertEquals("8909E1809908CD8E3BF6CF85D98B93F0", row.playRef)
        assertEquals(223, row.durationSec)
        assertEquals(223_000L, row.durationMs)
        assertEquals(mapOf("album_id" to "960399", "album_audio_id" to "32042828"), row.musicServiceExtra)

        val emptyAlbumJson = """
            {
              "FileHash": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
              "SongName": "Live",
              "SingerName": "Singer",
              "AlbumID": "",
              "MixSongID": "99887766",
              "Audioid": 112233,
              "Duration": 198
            }
        """.trimIndent()
        val emptyAlbumRow = requireNotNull(gson.fromJson(emptyAlbumJson, SearchSongInfo::class.java).toKgLiteSearchTrackRow())
        assertEquals(mapOf("album_audio_id" to "99887766"), emptyAlbumRow.musicServiceExtra)
        assertFalse(emptyAlbumRow.musicServiceExtra.orEmpty().containsKey("album_id"))
    }

    @Test
    fun `kg-lite search rejects overflow http 502 error_code 152 and non-zero error_code`() = runBlocking {
        val enabledState = bootstrapState(
            musicSources = BootstrapMusicSources(
                sources = mapOf(
                    "kg-lite" to BootstrapMusicSource(
                        enabled = true,
                        trial = false,
                        capabilities = listOf("search", "play", "quality"),
                        serviceBaseUrl = kgLiteBase,
                    ),
                ),
                kuwo = null,
            ),
        )
        MusicSourceRuntime.bind({ enabledState }, { false })
        try {
            val overflowApi = object : KgLiteApiService {
                override suspend fun searchSong(
                    runtime: ConfigManager.RuntimeBootstrapState,
                    keyword: String,
                    type: String,
                    page: Int,
                    pagesize: Int,
                ): Response<KgLiteSearchEnvelope> {
                    if (page == 9999) {
                        val raw = """{"status":1,"error_code":152,"error_msg":"Parameter Error","data":{"total":0,"lists":[]}}"""
                        return Response.error(502, raw.toResponseBody("application/json".toMediaType()))
                    }
                    if (page == 2) {
                        return Response.success(
                            KgLiteSearchEnvelope(
                                status = 1,
                                errorCode = 152,
                                errorMsg = "Parameter Error",
                                data = SearchSongResponse(total = 0, lists = emptyList()),
                            ),
                        )
                    }
                    return Response.success(
                        KgLiteSearchEnvelope(
                            status = 1,
                            errorCode = 0,
                            data = SearchSongResponse(
                                page = 1,
                                pagesize = pagesize,
                                total = 1,
                                lists = listOf(
                                    SearchSongInfo(
                                        fileHash = "8909E1809908CD8E3BF6CF85D98B93F0",
                                        songName = "稻香",
                                        singerName = "周杰伦",
                                        albumId = "960399",
                                        mixSongId = "32042828",
                                        duration = 223,
                                    ),
                                ),
                            ),
                        ),
                    )
                }

                override suspend fun getUserInfo(
                    runtime: ConfigManager.RuntimeBootstrapState,
                    cookie: String,
                    timestamp: Long,
                    nonce: String,
                ): Response<ResponseBody> = error("unused in search overflow test")

                override suspend fun getVipDetail(
                    runtime: ConfigManager.RuntimeBootstrapState,
                    cookie: String,
                    timestamp: Long,
                    nonce: String,
                ): Response<ResponseBody> = error("unused in search overflow test")
            }
            val fakeConfig = createFakeConfigManager(enabledState)
            val repo = KgLiteRepository(
                api = overflowApi,
                systemApi = dummySystemApi(),
                configManager = fakeConfig,
            )
            assertTrue(repo.searchSong("周杰伦 稻香", page = 1, pagesize = 20).isSuccess)
            assertTrue(repo.searchSong("周杰伦 稻香", page = 9999, pagesize = 20).isFailure)
            assertTrue(repo.searchSong("周杰伦 稻香", page = 2, pagesize = 20).isFailure)
        } finally {
            MusicSourceRuntime.bind({ bootstrapState() }, { false })
        }
    }

    @Test
    fun `single post playback link omits quality on auto and rebinds server fallback without retry loop`() = runBlocking {
        val song = SongInfo(
            id = "8909E1809908CD8E3BF6CF85D98B93F0",
            type = SongType.KGL,
            name = "稻香",
            artist = "周杰伦",
            coverUrl = "",
            duration = 198,
            musicServiceExtra = mapOf("album_id" to "960399", "album_audio_id" to "32042828"),
        )
        val mediaHost = listOf("fs", "youthandroid", "kugou", "com").joinToString(".")
        val mediaUrl = "$httpScheme$mediaHost/free-128.mp3"
        val capturedRequests = mutableListOf<KgLitePlayLinkRequest>()

        val autoResult = KgLiteSinglePostResolver.execute(
            songInfo = song,
            requestedChoice = null,
            allowFallback = false,
            accountGeneration = 7L,
            isChoiceAllowed = { true },
            callApi = { req ->
                capturedRequests += req
                val body = gson.fromJson("""{"status":1,"url":["$mediaUrl"]}""", JsonObject::class.java)
                Response.success(body, Headers.headersOf("x-pm-playback-quality", "kg-lite:128"))
            },
        )
        assertEquals(1, capturedRequests.size)
        assertNull(capturedRequests[0].quality)
        assertTrue(capturedRequests[0].allowFallback)
        assertEquals(198_000L, capturedRequests[0].durationMs)
        assertEquals(mapOf("album_id" to "960399", "album_audio_id" to "32042828"), capturedRequests[0].extra)
        assertEquals(mediaUrl, autoResult.url)
        assertEquals("kg-lite:128", autoResult.effectiveQualityKey)

        capturedRequests.clear()
        val downgraded = runCatching {
            KgLiteSinglePostResolver.execute(
                songInfo = song,
                requestedChoice = DownloadQualityChoice.KugouLite("flac"),
                allowFallback = true,
                accountGeneration = 7L,
                isChoiceAllowed = { true },
                callApi = { req ->
                    capturedRequests += req
                    val body = gson.fromJson("""{"status":1,"data":{"url":["$mediaUrl"]}}""", JsonObject::class.java)
                    Response.success(body, Headers.headersOf("x-pm-playback-quality", "kg-lite:128"))
                },
            )
        }.exceptionOrNull()
        assertEquals(1, capturedRequests.size)
        assertEquals("flac", capturedRequests[0].quality)
        assertTrue(capturedRequests[0].allowFallback)
        assertTrue(downgraded is PlaybackQualityChangedException)
        val changed = downgraded as PlaybackQualityChangedException
        assertEquals("kg-lite:128", changed.effectiveKey)
        assertEquals(mediaUrl, changed.resolvedUrl)
        assertFalse(changed.shouldRefreshPolicy)

        val rejectedBody = gson.fromJson("""{"status":2,"fail_process":["pkg","buy"],"url":["$mediaUrl"]}""", JsonObject::class.java)
        assertNull(KgLiteSinglePostResolver.extractMediaUrl(rejectedBody))
    }

    @Test
    fun `quality panel mapper renders four states and falls back to unknown on failure`() {
        val tiers = listOf(
            BootstrapMusicQuality("kg-lite:128", "128", "128 kbps MP3", 0, false),
            BootstrapMusicQuality("kg-lite:320", "320", "320 kbps MP3", 1, false),
            BootstrapMusicQuality("kg-lite:flac", "flac", "FLAC", 2, false),
            BootstrapMusicQuality("kg-lite:high", "high", "无损 (high)", 3, false),
        )
        val base = qualityOptionsForSongType(SongType.KGL, forDownload = false, configured = tiers)
        assertEquals(4, base.size)
        assertTrue(qualityOptionsForSongType(SongType.KGL, forDownload = true, configured = tiers).isEmpty())
        assertEquals(base, qualityOptionsForSongType(SongType.KGL, forDownload = true, configured = tiers.map { it.copy(downloadable = true) }))

        val payload = KgLiteSongQualitiesPayload(
            songId = "8909E1809908CD8E3BF6CF85D98B93F0",
            qualities = listOf(
                KgLiteQualityItemDto(key = "kg-lite:128", value = "128", state = "available", exists = true, obtainable = true, rawStatus = 1, failProcess = 0),
                KgLiteQualityItemDto(key = "kg-lite:320", value = "320", state = "locked", exists = true, obtainable = true, needVip = true, rawStatus = 0, failProcess = 12),
                KgLiteQualityItemDto(key = "kg-lite:flac", value = "flac", state = "missing", exists = false),
                KgLiteQualityItemDto(key = "kg-lite:high", value = "high", state = "unknown", exists = true),
            ),
        )
        val mapped = KgLiteQualityPanelMapper.build(base, payload, queryFailed = false)
        assertFalse(mapped.fallbackUnknown)
        assertEquals(KgLiteQualityState.AVAILABLE, mapped.rows[0].state)
        assertTrue(mapped.rows[0].option.enabled)
        assertNull(mapped.rows[0].option.badgeRes)

        assertEquals(KgLiteQualityState.LOCKED, mapped.rows[1].state)
        assertFalse(mapped.rows[1].option.enabled)
        assertEquals(R.string.kgl_quality_state_locked, mapped.rows[1].option.badgeRes)

        assertEquals(KgLiteQualityState.MISSING, mapped.rows[2].state)
        assertFalse(mapped.rows[2].option.enabled)
        assertEquals(R.string.kgl_quality_state_missing, mapped.rows[2].option.badgeRes)

        assertEquals(KgLiteQualityState.UNKNOWN, mapped.rows[3].state)
        assertTrue(mapped.rows[3].option.enabled)
        assertEquals(R.string.kgl_quality_state_unknown, mapped.rows[3].option.badgeRes)

        val fallback = KgLiteQualityPanelMapper.build(base, null, queryFailed = true)
        assertTrue(fallback.fallbackUnknown)
        assertTrue(fallback.rows.all { it.state == KgLiteQualityState.UNKNOWN && it.option.badgeRes == R.string.kgl_quality_state_unknown })
    }

    @Test
    fun `cache identity and queue persistence isolate kg-lite from kg sharing same file hash`() {
        val hash = "8909E1809908CD8E3BF6CF85D98B93F0"
        val kgCache = CacheIdentity.create(SongType.KG.toCanonicalSource(), hash, "kg:128")
        val kglCache = CacheIdentity.create(SongType.KGL.toCanonicalSource(), hash, "kg-lite:128")
        assertNotEquals(kgCache.cacheKey, kglCache.cacheKey)
        assertEquals("kg-lite", kglCache.source)

        val song = SongInfo(
            id = hash,
            type = SongType.KGL,
            name = "稻香",
            artist = "周杰伦",
            coverUrl = "$gatewayBase/stdmusic/{size}/demo.jpg",
            duration = 223,
            durationMs = 223_000L,
            musicServiceExtra = mapOf("album_id" to "960399", "album_audio_id" to "32042828", "ignored" to "x"),
        )
        val canonical = song.toCanonicalSong()
        assertEquals("kg-lite", canonical.source)
        assertEquals(mapOf("album_id" to "960399", "album_audio_id" to "32042828"), canonical.musicServiceExtra)
        val share = gson.toJsonTree(canonical.copy(durationMs = null).toShareCreateRequest().rawJson).asJsonObject
        assertEquals("kg-lite", share.get("source").asString)
        assertEquals(223_000L, share.get("durationMs").asLong)
        assertEquals("32042828", share.getAsJsonObject("musicServiceExtra").get("album_audio_id").asString)
        val restoredCanonical = canonical.toSongInfo()
        assertEquals(SongType.KGL, restoredCanonical.type)
        assertEquals(mapOf("album_id" to "960399", "album_audio_id" to "32042828"), restoredCanonical.musicServiceExtra)

        val persisted = song.toPersistedSong()
        val restoredPersisted = persisted.toSongInfo()
        assertEquals(SongType.KGL, restoredPersisted.type)
        assertEquals(mapOf("album_id" to "960399", "album_audio_id" to "32042828"), restoredPersisted.musicServiceExtra)

        val wirePersisted = PersistedSong(id = hash, type = "kg-lite", name = "稻香", artist = "周杰伦", musicServiceExtra = mapOf("album_audio_id" to "32042828"))
        assertEquals(SongType.KGL, wirePersisted.toSongInfo().type)

        val history = song.toHistorySong()
        assertEquals(mapOf("album_id" to "960399", "album_audio_id" to "32042828"), history.musicServiceExtra)

        val parsedSync = SyncPayloads.parseSong(SyncPayloads.songPayload(song))
        assertNotNull(parsedSync)
        assertEquals("kg-lite", parsedSync?.source)
        assertEquals(mapOf("album_id" to "960399", "album_audio_id" to "32042828"), parsedSync?.musicServiceExtra)
        assertNull(SyncPayloads.parseSong("""{"id":"abc","source":"unknown-new-source","name":"x"}"""))

        assertTrue(song.supportsListenTogether())
        assertEquals("kg-lite", NfcUiLauncher.songAction(song)?.source)
        assertEquals(DownloadQualityChoice.KugouLite("flac"), playbackQualityChoiceFromKey("kg-lite:flac"))
    }

    @Test
    fun `qualities response unwraps both envelope and root payloads`() {
        val wrapped = gson.fromJson(
            """{"success":true,"code":0,"data":{"songId":"abc","qualities":[{"key":"kg-lite:128","value":"128","state":"available","exists":true}]}}""",
            KgLiteSongQualitiesResponse::class.java,
        )
        assertEquals("abc", wrapped.resolvePayload()?.songId)
        assertEquals(1, wrapped.resolvePayload()?.qualities?.size)

        val failed = gson.fromJson("""{"success":false,"code":403,"msg":"denied"}""", KgLiteSongQualitiesResponse::class.java)
        assertNull(failed.resolvePayload())
    }

    private fun createFakeConfigManager(state: ConfigManager.RuntimeBootstrapState): ConfigManager {
        val manager = ConfigManager(
            systemApiService = dummySystemApi(),
            serviceDiscoveryManager = cn.partialy.pm.network.discovery.ServiceDiscoveryManager(
                embeddedBaseUrl = "$gatewayBase/",
                cache = object : cn.partialy.pm.network.discovery.ServiceDiscoveryCache {
                    override fun read(): cn.partialy.pm.network.discovery.CachedDiscoveryDocument? = null
                    override fun saveIfNotOlder(rawJson: String, configVersion: Int): Boolean = true
                },
                fetchDocument = { null },
                healthCheck = { true },
            ),
        )
        val field = ConfigManager::class.java.getDeclaredField("runtimeBootstrapState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(manager) as kotlinx.coroutines.flow.MutableStateFlow<ConfigManager.RuntimeBootstrapState>
        flow.value = state
        return manager
    }

    private fun dummySystemApi(): SystemApiService =
        Proxy.newProxyInstance(
            SystemApiService::class.java.classLoader,
            arrayOf(SystemApiService::class.java),
        ) { _, _, _ -> throw UnsupportedOperationException("not used") } as SystemApiService
}
