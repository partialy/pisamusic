package cn.partialy.pm.network.musicservice

import cn.partialy.pm.fault.PlaybackDiagnosticRequest
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.lyric.QQLyricParser
import retrofit2.HttpException
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.miguPlaybackFields
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.api.MusicLinkPlayRequest
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.api.checkPlaybackHttp
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.cookie.QqMusicSessionStore
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.network.qq.isValidQqMediaMid
import cn.partialy.pm.network.qq.isValidQqSongId
import cn.partialy.pm.network.qq.isValidQqSongMid
import cn.partialy.pm.network.qq.qqPlaybackFields
import cn.partialy.pm.utils.playlistUtil.MusicServicePlaylistLinkParser
import cn.partialy.pm.utils.SongCoverUrl
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val MUSIC_SERVICE_MAX_SEARCH_PAGE = 10_000
private const val QQ_PLAYLIST_BATCH_SIZE = 100

enum class MusicServiceSource(
    val platform: String,
    val wireSource: String,
    val songType: SongType,
) {
    KUWO("kw", "kuwo", SongType.KW),
    QQ("qq", "qq", SongType.QQ),
    SODA("soda", "soda", SongType.SODA),
    MIGU("migu", "migu", SongType.MIGU),
    QIANQIAN("qianqian", "qianqian", SongType.QIANQIAN),
    FIVESING("fivesing", "fivesing", SongType.FIVESING),
    BILIBILI("bilibili", "bilibili", SongType.BILIBILI),
    APPLE("apple", "apple", SongType.APPLE),
    JAMENDO("jamendo", "jamendo", SongType.JAMENDO),
    JOOX("joox", "joox", SongType.JOOX);

    companion object {
        fun forSongType(type: SongType): MusicServiceSource? = entries.firstOrNull { it.songType == type }
    }
}

@Singleton
class MusicServiceRepository @Inject constructor(
    private val api: MusicServiceApi,
    private val qqApi: QqApiService,
    private val qqNative: QqNativeClient,
    private val qqSessionStore: QqMusicSessionStore,
    private val systemApi: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
    private val configManager: ConfigManager,
    private val requestCache: RequestCacheManager,
) {
    private val coverRequests = Semaphore(3)

    internal fun currentRuntime(): ConfigManager.RuntimeBootstrapState = configManager.getRuntimeBootstrapState()

    internal fun qqPlaylistSessionKey(): String = qqSessionStore.sessionKey()

    internal suspend fun refreshPlaybackPolicy(token: String?, force: Boolean) = configManager.refreshPlaybackPolicyIfDue(token, force)

    fun runtimeFor(
        source: MusicServiceSource,
        capability: MusicCapability = MusicCapability.PLAY,
        acceptedDownload: Boolean = false,
    ): ConfigManager.RuntimeBootstrapState? {
        return currentRuntime().forMusicService(source, capability, configManager.isLocalMode(), acceptedDownload)
    }

    suspend fun search(
        source: MusicServiceSource,
        keyword: String,
        page: Int,
        limit: Int,
        runtime: ConfigManager.RuntimeBootstrapState,
        preview: Boolean = false,
    ): List<SearchTrackRow> = searchPage(source, keyword, page, limit, runtime, preview).first

    internal suspend fun searchPage(
        source: MusicServiceSource,
        keyword: String,
        page: Int,
        limit: Int,
        runtime: ConfigManager.RuntimeBootstrapState,
        preview: Boolean = false,
    ): Pair<List<SearchTrackRow>, Boolean> {
        require(keyword.isNotBlank() && page in 1..MUSIC_SERVICE_MAX_SEARCH_PAGE && limit in 1..200)
        require(!configManager.isLocalMode() && source.platform in runtime.musicServiceSources)
        return requestCache.load<Pair<List<SearchTrackRow>, Boolean>>(
            PublicCacheOperation.SONG_SEARCH, "ms|" + source.platform + "|" + runtime.endpoints.msBaseUrl,
            listOf(keyword.trim(), page, limit, preview), { it.first.isNotEmpty() }
        ) {
            if (source == MusicServiceSource.QQ) {
                val data = qqApi.searchSongs(
                    runtime = runtime,
                    keyword = keyword.trim(),
                    searchType = 0,
                    page = page,
                    num = limit,
                    highlight = false,
                ).checkedData("QQ 搜索响应无效")
                val songs = data.song.orEmpty()
                val mapped = (if (preview) songs.take(limit) else songs).mapNotNull(QqTrackMapper::toSearchTrackRow)
                if (songs.isNotEmpty() && mapped.isEmpty()) {
                    throw MusicServiceException("QQ 歌曲搜索数据格式无效")
                }
                val nextPage = data.nextpage ?: 0
                val totalNum = data.totalNum ?: 0
                val hasMore = songs.isNotEmpty() && (
                    nextPage > page || (nextPage == 0 && (totalNum <= 0 || page * limit < totalNum))
                )
                return@load mapped to hasMore
            }
            val songs = api.search(runtime, source.platform, keyword.trim(), page, limit).checkedData().orEmpty()
            val rows = (if (preview) songs.take(limit) else songs).mapNotNull { it.toSearchTrackRow(source) }
            if (songs.isNotEmpty() && rows.isEmpty()) {
                throw MusicServiceException("music-service 歌曲数据格式无效")
            }
            val resolved = if (!preview && source == MusicServiceSource.FIVESING) resolveFivesingCovers(rows, runtime) else rows
            resolved to resolved.isNotEmpty()
        }
    }

    private suspend fun resolveFivesingCovers(
        rows: List<SearchTrackRow>,
        runtime: ConfigManager.RuntimeBootstrapState,
    ): List<SearchTrackRow> {
        if (rows.none { it.coverUrl.isBlank() }) return rows
        val resolved = rows.toMutableList()
        // 搜索没有图片字段，详情提供创作者头像。到达预算后保留已解析的图片。
        withTimeoutOrNull(3_500L) {
            coroutineScope {
                rows.forEachIndexed { index, row ->
                    if (row.coverUrl.isNotBlank()) return@forEachIndexed
                    val fields = row.musicServiceExtra ?: return@forEachIndexed
                    val link = "https://5sing.kugou.com/${fields.getValue("songtype")}/${fields.getValue("songid")}.html"
                    launch {
                        coverRequests.withPermit {
                            val detail = try {
                                api.parseSong(runtime, MusicServiceSource.FIVESING.platform, link).checkedData()
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                null
                            }
                            if (detail?.source == MusicServiceSource.FIVESING.wireSource && detail.id == row.playRef) {
                                val cover = remoteCover(detail.cover)
                                if (cover.isNotBlank()) resolved[index] = row.copy(coverUrl = cover)
                            }
                        }
                    }
                }
            }
        }
        return resolved
    }

    suspend fun getUrl(
        source: MusicServiceSource,
        songId: String,
        quality: String?,
        runtime: ConfigManager.RuntimeBootstrapState,
        diagnostic: PlaybackDiagnosticRequest? = null,
        songExtra: Map<String, String>? = null,
    ): String {
        val id = songId.trim()
        require(id.isNotBlank() && !configManager.isLocalMode() && source.platform in runtime.musicServiceSources)
        val request = MusicServiceUrlRequest(
            platform = source.platform,
            song = MusicServiceSongRef(
                id = id,
                source = source.wireSource,
                extra = when (source) {
                    MusicServiceSource.QQ -> buildMap {
                        songExtra?.qqPlaybackFields()?.let(::putAll)
                        if (isValidQqSongMid(id)) putIfAbsent("songmid", id)
                    }.takeIf { it.isNotEmpty() }
                    MusicServiceSource.SODA -> mapOf("track_id" to id)
                    MusicServiceSource.MIGU -> songExtra?.miguPlaybackFields()
                    MusicServiceSource.QIANQIAN -> mapOf("tsid" to id)
                    MusicServiceSource.FIVESING -> requireNotNull(fivesingSongFields(id))
                    MusicServiceSource.BILIBILI -> requireNotNull(bilibiliSongFields(id))
                    MusicServiceSource.JAMENDO -> mapOf("track_id" to id)
                    MusicServiceSource.JOOX -> mapOf("songid" to id)
                    MusicServiceSource.KUWO, MusicServiceSource.APPLE -> null
                },
            ),
            quality = quality,
        )
        val result = deviceRequest.execute { authorization, token ->
            val headers = buildMap {
                put("x-pm-device-token", token)
                if (authorization != null) put("Authorization", authorization)
                if (diagnostic != null) {
                    put("X-PM-Playback-Trace-Id", diagnostic.traceId)
                    put("X-PM-Playback-Method", diagnostic.methodName)
                }
            }
            systemApi.getMusicServicePlaybackLink(source.platform, headers, MusicLinkPlayRequest(id, request.quality, request.song.extra)).checkPlaybackHttp()
        }
        val url = cn.partialy.pm.network.api.requirePlaybackBody(result, quality?.let { "${source.platform}:$it" }) { body ->
            runCatching { body.checkedData() }.getOrNull()?.takeIf { url ->
                val parsed = url.toHttpUrlOrNull()
                parsed != null && !(source == MusicServiceSource.SODA && parsed.fragment?.startsWith("auth=") == true)
            }
        }.checkedData()
        val parsed = url?.toHttpUrlOrNull()
            ?: throw MusicServiceException("music-service 未返回有效播放地址")
        if (source == MusicServiceSource.SODA && parsed.fragment?.startsWith("auth=") == true) {
            throw MusicServiceException("汽水该档位未返回可直接播放的音频")
        }
        return url
    }

    suspend fun getLyrics(song: SongInfo): RawLyric? {
        val source = MusicServiceSource.forSongType(song.type) ?: return null
        val runtime = runtimeFor(source, MusicCapability.LYRICS) ?: return null
        val id = song.id.trim().takeIf { it.isNotEmpty() } ?: return null
        val extra = when (source) {
            MusicServiceSource.KUWO -> mapOf("rid" to id)
            MusicServiceSource.QQ -> mapOf("songmid" to id)
            MusicServiceSource.SODA -> mapOf("track_id" to id)
            MusicServiceSource.MIGU -> song.musicServiceExtra?.miguPlaybackFields()
            MusicServiceSource.QIANQIAN -> mapOf("tsid" to id)
            MusicServiceSource.FIVESING -> fivesingSongFields(id) ?: return null
            MusicServiceSource.JOOX -> mapOf("songid" to id)
            else -> return null
        }
        val request = MusicServiceUrlRequest(source.platform, MusicServiceSongRef(
            id = id, source = source.wireSource, extra = extra,
            name = song.name, artist = song.artist, album = song.album,
            duration = song.durationMs?.div(1000)?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: song.duration,
        ))
        return requestCache.load<CachedLyric>(
            PublicCacheOperation.LYRICS, "ms|" + source.platform + "|" + runtime.endpoints.msBaseUrl,
            listOf(id, extra?.toSortedMap(), song.name, song.artist, song.album, song.durationMs, song.duration,
                song.musicServiceExtra?.get("song_type")), { it.lyric?.text?.isNotBlank() == true }
        ) {
            if (source == MusicServiceSource.QQ) {
                val resolvedId = resolveQqSongMid(runtime, id, song.musicServiceExtra) ?: return@load CachedLyric(null)
                val songTypeInt = song.musicServiceExtra?.get("song_type")?.toIntOrNull()?.takeIf { it in 0..1000 }
                val qrcData = qqApi.getLyric(
                    runtime = runtime,
                    mid = resolvedId,
                    qrc = true,
                    trans = true,
                    roma = true,
                    songType = songTypeInt,
                ).checkedData("QQ 歌词响应无效")
                val primary = QQLyricParser.structured("qrc", qrcData.lyric, qrcData.roma, qrcData.trans)
                if (primary != null) return@load CachedLyric(primary)
                val lrcData = qqApi.getLyric(
                    runtime = runtime,
                    mid = resolvedId,
                    qrc = false,
                    trans = true,
                    roma = true,
                    songType = songTypeInt,
                ).checkedData("QQ 逐行歌词响应无效")
                return@load CachedLyric(QQLyricParser.structured("lrc", lrcData.lyric, lrcData.roma, lrcData.trans)
                    ?: QQLyricParser.legacy(lrcData.lyric.orEmpty()))
            }
            val text = api.getLyrics(runtime, request).checkedData()?.trim().orEmpty()
            if (text.isEmpty() || text.length > 2 * 1024 * 1024) return@load CachedLyric(null)
            val parsed = LyricParser.parseBest(text, "network_music_service")
            CachedLyric(if (parsed.hasLyrics) RawLyric(text, parsed.format, parsed.source) else null)
        }.lyric
    }

    private data class CachedLyric(val lyric: RawLyric?)

    // Online playlist capabilities are separate from local playlist membership.
    private fun playlistRuntime(source: MusicServiceSource, capability: MusicCapability) =
        runtimeFor(source, capability) ?: throw MusicServiceException("在线歌单能力未启用")

    suspend fun searchPlaylists(source: MusicServiceSource, keyword: String, limit: Int = 20): List<MusicServicePlaylist> {
        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, source.platform, MusicApiOperation.PLAYLIST_SEARCH)
        if (source == MusicServiceSource.QQ) {
            check(MusicSourceRuntime.can(SongType.QQ, MusicCapability.PLAYLIST_SEARCH) && !configManager.isLocalMode())
            logMusicApiRoute(ticket, "qq", decision.operation, decision.route)
            if (decision.route == MusicApiRoute.DIRECT) {
                val rows = requestCache.load<List<MusicServicePlaylist>>(PublicCacheOperation.PLAYLIST_SEARCH,
                    "native-v4|" + decision.cacheNamespace, listOf(keyword.trim(), limit), { it.isNotEmpty() }) {
                    qqNative.searchPlaylists(keyword.trim(), 1, limit).mapNotNull(QqTrackMapper::toMusicServicePlaylist)
                        .map { it.copy(extra = null, link = null) }.also { configManager.requireMusicApiRouteCurrent(ticket) }
                }
                configManager.requireMusicApiRouteCurrent(ticket)
                return rows
            }
        }
        val runtime = playlistRuntime(source, MusicCapability.PLAYLIST_SEARCH)
        return requestCache.load<List<MusicServicePlaylist>>(
            PublicCacheOperation.PLAYLIST_SEARCH, "ms|" + source.platform + "|" + runtime.endpoints.msBaseUrl + if (source == MusicServiceSource.QQ) "|" + decision.cacheNamespace else "",
            listOf(keyword.trim(), limit), { it.isNotEmpty() }
        ) {
            require(keyword.isNotBlank() && limit in 1..200)
            if (source == MusicServiceSource.QQ) {
                val data = qqApi.searchPlaylists(
                    runtime = runtime,
                    keyword = keyword.trim(),
                    searchType = 3,
                    page = 1,
                    num = limit,
                    highlight = false,
                ).checkedData("QQ 歌单搜索响应无效")
                configManager.requireMusicApiRouteCurrent(ticket)
                return@load data.songlist.orEmpty().mapNotNull(QqTrackMapper::toMusicServicePlaylist)
                    .filter { it.source == source.wireSource && !it.id.isNullOrBlank() }.map { it.copy(extra = null, link = null) }
            }
            return@load api.searchPlaylists(runtime,
                source.platform, keyword.trim(), 1, limit).checkedData().orEmpty()
                .filter { it.source == source.wireSource && !it.id.isNullOrBlank() }.map { it.copy(extra = null, link = null) }
        }
    }

    suspend fun playlistTracks(source: MusicServiceSource, id: String): List<SearchTrackRow> {
        require(id.isNotBlank())
        if (source == MusicServiceSource.QQ) {
            val (attempt, session) = qqSessionStore.snapshot()
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "qq", MusicApiOperation.PLAYLIST_TRACKS)
            check(MusicSourceRuntime.can(SongType.QQ, MusicCapability.PLAYLIST_TRACKS) && !configManager.isLocalMode())
            logMusicApiRoute(ticket, "qq", decision.operation, decision.route)
            if (decision.route == MusicApiRoute.DIRECT) {
                val collected = ArrayList<SearchTrackRow>()
                val fingerprints = HashSet<List<String>>()
                var expected: Int? = null
                for (page in 1..200) {
                    configManager.requireMusicApiRouteCurrent(ticket)
                    check(qqSessionStore.isCurrent(attempt)) { "QQ 账号已变化" }
                    val detail = qqNative.playlistDetailPage(id.trim(), page, QQ_PLAYLIST_BATCH_SIZE, cookie = session?.cookie.orEmpty())
                    check(qqSessionStore.isCurrent(attempt)) { "QQ 账号已变化" }
                    configManager.requireMusicApiRouteCurrent(ticket)
                    val total = requireNotNull(detail.total)
                    check(expected == null || expected == total) { "QQ 歌单曲目数量变化" }
                    expected = total
                    val raw = requireNotNull(detail.songs)
                    val mapped = raw.map { requireNotNull(QqTrackMapper.toSearchTrackRow(it)) }
                    check(mapped.isEmpty() || fingerprints.add(mapped.map { it.stableId })) { "QQ 歌单分页重复" }
                    collected.addAll(mapped)
                    if (detail.hasmore == 0) {
                        check(collected.size == total) { "QQ 歌单未完整加载" }
                        return collected
                    }
                }
                error("QQ 歌单超过分页安全上限")
            }
            return fetchQqPlaylistAllTracks(playlistRuntime(source, MusicCapability.PLAYLIST_TRACKS), id.trim(), attempt, session?.cookie)
                .also { configManager.requireMusicApiRouteCurrent(ticket) }
        }
        val songs = api.playlistTracks(playlistRuntime(source, MusicCapability.PLAYLIST_TRACKS),
            source.platform, id).checkedData() ?: throw MusicServiceException("歌单曲目响应无效")
        return mapPlaylistTracks(source, songs)
    }

    suspend fun parsePlaylist(source: MusicServiceSource, link: String): Pair<MusicServicePlaylist, List<SearchTrackRow>> {
        require(link.isNotBlank())
        if (source == MusicServiceSource.QQ) {
            val playlistId = MusicServicePlaylistLinkParser.extractQqPlaylistId(link)
                ?: link.trim().takeIf(::isValidQqSongId)
                ?: throw MusicServiceException("QQ 歌单链接或 ID 无效")
            val runtime = playlistRuntime(source, MusicCapability.PLAYLIST_PARSE)
            val (attempt, session) = qqSessionStore.snapshot()
            val firstPage = getQqPlaylistPage(runtime, playlistId, 1, attempt, session?.cookie)
            val returnedId = firstPage.info?.let { it.id ?: it.dissid }
            check(returnedId?.toString() == playlistId) { "QQ 歌单详情标识不匹配" }
            val playlist = QqTrackMapper.toMusicServicePlaylist(firstPage.info, playlistId)
                ?: MusicServicePlaylist(
                    id = playlistId,
                    source = MusicServiceSource.QQ.wireSource,
                    name = playlistId,
                    cover = "",
                    creator = null,
                    description = null,
                    link = "",
                    trackCount = firstPage.total?.toLong(),
                    playCount = null,
                    extra = null,
                )
            val tracks = fetchQqPlaylistAllTracks(runtime, playlistId, attempt, session?.cookie, initialPage = firstPage)
            return playlist to tracks
        }
        val result = api.parsePlaylist(playlistRuntime(source, MusicCapability.PLAYLIST_PARSE),
            source.platform, link.trim()).checkedData() ?: throw MusicServiceException("歌单解析响应无效")
        val playlist = result.playlist?.takeIf { it.source == source.wireSource && !it.id.isNullOrBlank() }
            ?: throw MusicServiceException("歌单解析标识无效")
        return playlist to mapPlaylistTracks(source, result.songs ?: throw MusicServiceException("歌单曲目响应无效"))
    }

    suspend fun recommendedPlaylists(source: MusicServiceSource): List<MusicServicePlaylist> {
        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, source.platform, MusicApiOperation.PLAYLIST_LIST)
        if (source == MusicServiceSource.QQ) {
            check(MusicSourceRuntime.can(SongType.QQ, MusicCapability.PLAYLIST_RECOMMENDED) && !configManager.isLocalMode())
            logMusicApiRoute(ticket, "qq", decision.operation, decision.route)
            if (decision.route == MusicApiRoute.DIRECT) {
                val rows = requestCache.load<List<MusicServicePlaylist>>(PublicCacheOperation.RECOMMENDED,
                    "native-v4|" + decision.cacheNamespace, emptyList(), { it.isNotEmpty() }) {
                    qqNative.recommendedPlaylists().mapNotNull(QqTrackMapper::toMusicServicePlaylist)
                        .map { it.copy(extra = null, link = null) }.also { configManager.requireMusicApiRouteCurrent(ticket) }
                }
                configManager.requireMusicApiRouteCurrent(ticket)
                return rows
            }
        }
        val runtime = playlistRuntime(source, MusicCapability.PLAYLIST_RECOMMENDED)
        return requestCache.load<List<MusicServicePlaylist>>(
            PublicCacheOperation.RECOMMENDED, "ms|" + source.platform + "|" + runtime.endpoints.msBaseUrl + if (source == MusicServiceSource.QQ) "|" + decision.cacheNamespace else "",
            emptyList(), { it.isNotEmpty() }
        ) {
            if (source == MusicServiceSource.QQ) {
                val data = qqApi.getRecommendedPlaylists(
                    runtime = runtime,
                    page = 1,
                    num = 20,
                ).checkedData("QQ 推荐歌单响应无效")
                configManager.requireMusicApiRouteCurrent(ticket)
                return@load data.songlists.orEmpty().mapNotNull(QqTrackMapper::toMusicServicePlaylist)
                    .filter { it.source == source.wireSource && !it.id.isNullOrBlank() }.map { it.copy(extra = null, link = null) }
            }
            return@load api.recommendedPlaylists(runtime,
                source.platform).checkedData().orEmpty().filter { it.source == source.wireSource && !it.id.isNullOrBlank() }.map { it.copy(extra = null, link = null) }
        }
    }

    suspend fun playlistCategories(source: MusicServiceSource): List<MusicServicePlaylistCategory> {
        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, source.platform, MusicApiOperation.PLAYLIST_CATEGORIES)
        if (source == MusicServiceSource.QQ) {
            check(MusicSourceRuntime.can(SongType.QQ, MusicCapability.PLAYLIST_CATEGORIES) && !configManager.isLocalMode())
            logMusicApiRoute(ticket, "qq", decision.operation, decision.route)
            if (decision.route == MusicApiRoute.DIRECT) {
                val rows = requestCache.load<List<MusicServicePlaylistCategory>>(PublicCacheOperation.CATEGORIES,
                    "native-v4|" + decision.cacheNamespace, emptyList(), { it.isNotEmpty() }) {
                    qqNative.playlistCategories().also { configManager.requireMusicApiRouteCurrent(ticket) }
                }
                configManager.requireMusicApiRouteCurrent(ticket)
                return rows
            }
        }
        val runtime = playlistRuntime(source, MusicCapability.PLAYLIST_CATEGORIES)
        return requestCache.load<List<MusicServicePlaylistCategory>>(
            PublicCacheOperation.CATEGORIES, "ms|" + source.platform + "|" + runtime.endpoints.msBaseUrl + if (source == MusicServiceSource.QQ) "|" + decision.cacheNamespace else "",
            emptyList(), { it.isNotEmpty() }
        ) {
            api.playlistCategories(runtime, source.platform).checkedData().orEmpty()
                .filter { it.source == source.wireSource && !it.id.isNullOrBlank() }
                .map { it.copy(extra = null) }
        }
    }

    suspend fun categoryPlaylists(source: MusicServiceSource, categoryId: String, limit: Int = 20, page: Int = 1): List<MusicServicePlaylist> {
        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, source.platform, MusicApiOperation.PLAYLIST_LIST)
        if (source == MusicServiceSource.QQ) {
            check(MusicSourceRuntime.can(SongType.QQ, MusicCapability.PLAYLIST_CATEGORY) && !configManager.isLocalMode())
            logMusicApiRoute(ticket, "qq", decision.operation, decision.route)
            if (decision.route == MusicApiRoute.DIRECT) {
                val rows = requestCache.load<List<MusicServicePlaylist>>(PublicCacheOperation.CATEGORY_LIST,
                    "native-v4|" + decision.cacheNamespace, listOf(categoryId, limit, page), { it.isNotEmpty() }) {
                    qqNative.categoryPlaylists(categoryId, page, limit).mapNotNull(QqTrackMapper::toMusicServicePlaylist)
                        .map { it.copy(extra = null, link = null) }.also { configManager.requireMusicApiRouteCurrent(ticket) }
                }
                configManager.requireMusicApiRouteCurrent(ticket)
                return rows
            }
        }
        val runtime = playlistRuntime(source, MusicCapability.PLAYLIST_CATEGORY)
        return requestCache.load<List<MusicServicePlaylist>>(
            PublicCacheOperation.CATEGORY_LIST, "ms|" + source.platform + "|" + runtime.endpoints.msBaseUrl + if (source == MusicServiceSource.QQ) "|" + decision.cacheNamespace else "",
            listOf(categoryId, limit, page), { it.isNotEmpty() }
        ) {
            require(categoryId.isNotBlank() && limit in 1..200 && page in 1..10000)
            return@load api.categoryPlaylists(runtime,
                source.platform, categoryId, page, limit).checkedData().orEmpty()
                .filter { it.source == source.wireSource && !it.id.isNullOrBlank() }.map { it.copy(extra = null, link = null) }
        }
    }

    private fun mapPlaylistTracks(source: MusicServiceSource, songs: List<MusicServiceSong>): List<SearchTrackRow> {
        // Preserve valid rows and their original ordering, including repeated songs.
        val rows = songs.mapNotNull { it.toSearchTrackRow(source) }
        if (songs.isNotEmpty() && rows.isEmpty()) throw MusicServiceException("歌单曲目格式无效")
        return rows
    }

    private suspend fun resolveQqSongMid(
        runtime: ConfigManager.RuntimeBootstrapState,
        rawId: String,
        extra: Map<String, String>?,
    ): String? {
        extra?.get("songmid")?.trim()?.takeIf(::isValidQqSongMid)?.let { return it }
        if (isValidQqSongMid(rawId)) return rawId
        if (!isValidQqSongId(rawId)) return null
        val songType = extra?.get("song_type")?.toIntOrNull()?.takeIf { it in 0..1000 }
        val tracks = qqApi.querySong(runtime, rawId, songType).checkedData("QQ 单曲查询响应无效").tracks.orEmpty()
        return tracks.firstOrNull { it.id?.toString() == rawId && isValidQqSongMid(it.mid) }?.mid?.trim()
    }

    private suspend fun getQqPlaylistPage(
        runtime: ConfigManager.RuntimeBootstrapState,
        playlistId: String,
        page: Int,
        attempt: QqMusicSessionStore.Attempt,
        cookie: String?,
    ): cn.partialy.pm.network.qq.QqPlaylistDetailData {
        check(qqSessionStore.isCurrent(attempt)) { "QQ 账号已变化" }
        val response = qqApi.getPlaylistDetail(runtime, playlistId, page, QQ_PLAYLIST_BATCH_SIZE, credential = cookie)
        check(qqSessionStore.isCurrent(attempt)) { "QQ 账号已变化" }
        return response.checkedData("QQ 歌单曲目分页响应无效")
    }

    private suspend fun fetchQqPlaylistAllTracks(
        runtime: ConfigManager.RuntimeBootstrapState,
        playlistId: String,
        attempt: QqMusicSessionStore.Attempt,
        cookie: String?,
        initialPage: cn.partialy.pm.network.qq.QqPlaylistDetailData? = null,
    ): List<SearchTrackRow> {
        val collected = ArrayList<SearchTrackRow>()
        var page = 1
        var current = initialPage
        var expectedTotal: Int? = null
        val signatures = HashSet<List<String>>()

        while (page <= MUSIC_SERVICE_MAX_SEARCH_PAGE) {
            coroutineContext.ensureActive()
            val detail = current ?: getQqPlaylistPage(runtime, playlistId, page, attempt, cookie)
            current = null
            val total = detail.total ?: detail.info?.songnum?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
            if (total != null) {
                check(total >= 0 && (expectedTotal == null || expectedTotal == total)) { "QQ 歌单曲目数量变化" }
                expectedTotal = total
            }
            val returnedId = detail.info?.let { it.id ?: it.dissid }
            check(returnedId == null || returnedId.toString() == playlistId) { "QQ 歌单详情标识不匹配" }
            val rawSongs = detail.songs ?: error("QQ 歌单曲目响应无效")
            val mapped = rawSongs.map { song ->
                QqTrackMapper.toSearchTrackRow(song) ?: error("QQ 歌单曲目格式无效")
            }
            check(mapped.isEmpty() || signatures.add(mapped.map { it.stableId })) { "QQ 歌单分页重复" }
            collected.addAll(mapped)
            check(expectedTotal == null || collected.size <= expectedTotal) { "QQ 歌单曲目数量异常" }
            val shortLastPage = expectedTotal == null && detail.hasmore == null && mapped.size < QQ_PLAYLIST_BATCH_SIZE
            if (mapped.isEmpty() || detail.hasmore == 0 || collected.size == expectedTotal || shortLastPage) {
                check(expectedTotal == null || collected.size == expectedTotal) { "QQ 歌单未完整加载" }
                check(mapped.isNotEmpty() || detail.hasmore != 1) { "QQ 歌单未完整加载" }
                return collected
            }
            page++
        }
        error("QQ 歌单超过分页上限")
    }

    suspend fun listQualities(source: MusicServiceSource): List<MusicServiceQuality> {
        val runtime = runtimeFor(source, MusicCapability.QUALITY) ?: return emptyList()
        return api.listQualities(runtime, source.platform).checkedData().orEmpty()
            .filter { !it.value.isNullOrBlank() && !it.label.isNullOrBlank() && !it.format.isNullOrBlank() }
    }
}

internal fun ConfigManager.RuntimeBootstrapState.forMusicService(
    source: MusicServiceSource,
    capability: MusicCapability,
    localMode: Boolean = false,
    acceptedDownload: Boolean = false,
): ConfigManager.RuntimeBootstrapState? {
    val queuedDownload = acceptedDownload && capability == MusicCapability.DOWNLOAD
    if (localMode || (!queuedDownload && !MusicSourceRuntime.can(source.songType, capability, this))) return null
    val config = musicSources
    if (source != MusicServiceSource.KUWO && config == null) {
        return takeIf { source.platform in it.musicServiceSources }
    }
    if (source == MusicServiceSource.KUWO && capability == MusicCapability.SEARCH) {
        val routes = config?.kuwo
        if (routes != null && !routes.musicServiceSearch &&
            (routes.playbackRoute != "legacy" || !routes.legacySearch)
        ) return null
    }
    val base = MusicSourceRuntime.serviceBaseUrl(config?.sources?.get(source.platform)?.serviceBaseUrl)
        ?: (if (source == MusicServiceSource.KUWO) MusicSourceRuntime.serviceBaseUrl(endpoints.msBaseUrl) else null)
        ?: return null
    return copy(
        endpoints = endpoints.copy(msBaseUrl = base),
        gatewayEndpointPrefixes = gatewayEndpointPrefixes + base,
        musicServiceSources = musicServiceSources + source.platform,
    )
}

internal fun MusicServiceSong.toSearchTrackRow(source: MusicServiceSource): SearchTrackRow? {
    if (this.source != source.wireSource || name.isNullOrBlank()) return null
    val sourceId = when (source) {
        MusicServiceSource.KUWO -> extra?.get("rid")
        MusicServiceSource.QQ -> extra?.get("songmid")
        MusicServiceSource.SODA -> extra?.get("track_id")
        MusicServiceSource.MIGU, MusicServiceSource.FIVESING, MusicServiceSource.BILIBILI, MusicServiceSource.APPLE -> id
        MusicServiceSource.QIANQIAN -> extra?.get("tsid")
        MusicServiceSource.JAMENDO -> extra?.get("track_id")
        MusicServiceSource.JOOX -> extra?.get("songid")
    }
    val playId = sourceId?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        ?: id?.trim()?.takeIf { it.isNotEmpty() && it != "0" && (source != MusicServiceSource.QQ || !it.all(Char::isDigit)) }
        ?: return null
    if (source == MusicServiceSource.BILIBILI && bilibiliSongFields(playId) == null) return null
    val playbackExtra = when (source) {
        MusicServiceSource.MIGU -> buildMap {
            extra?.let(::putAll)
            albumId?.takeIf { it.isNotBlank() }?.let { putIfAbsent("album_id", it) }
        }.miguPlaybackFields()
        MusicServiceSource.FIVESING -> fivesingSongFields(playId) ?: return null
        else -> null
    }
    return SearchTrackRow(
        stableId = "${source.platform}_$playId",
        title = name,
        artist = artist.orEmpty(),
        coverUrl = remoteCover(cover),
        durationSec = duration?.takeIf { it > 0 },
        source = source.songType,
        playRef = playId,
        album = album,
        showKuwoMusicServiceLabel = source == MusicServiceSource.KUWO,
        musicServiceExtra = playbackExtra,
    )
}

private val fivesingSongId = Regex("""([1-9][0-9]*)\|([a-z]+)""")

private fun fivesingSongFields(id: String): Map<String, String>? {
    val match = fivesingSongId.matchEntire(id) ?: return null
    val (songId, songType) = match.destructured
    return mapOf("songid" to songId, "songtype" to songType)
}

private val bilibiliSongId = Regex("""(BV[a-zA-Z0-9]{10})\|([1-9][0-9]*)""")

internal fun bilibiliSongFields(id: String): Map<String, String>? {
    val match = bilibiliSongId.matchEntire(id) ?: return null
    val (bvid, cid) = match.destructured
    return mapOf("bvid" to bvid, "cid" to cid)
}

private fun remoteCover(cover: String?): String {
    val raw = cover?.trim().orEmpty()
    return SongCoverUrl.getRawRemoteCover(if (raw.startsWith("//")) "https:$raw" else raw)
}

internal class MusicServiceException(message: String) : IllegalStateException(message)

private fun <T> MusicServiceResponse<T>.checkedData(): T? {
    if (code != 0 || success != true) throw MusicServiceException("music-service 请求失败（${code ?: "响应格式无效"}）")
    return data
}
