package cn.partialy.pm.network.wy

import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricVariants
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.model.RecommendSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SearchPlaylistInfo
import cn.partialy.pm.model.SearchPlaylistResponse
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.cookie.WyCookieRepository
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WyRepository @Inject constructor(
    private val api: WyApiService,
    private val configManager: ConfigManager,
    private val requestCache: RequestCacheManager,
    private val cookieRepository: WyCookieRepository,
    private val native: cn.partialy.pm.network.nativeapi.NativeMusicClient,
) {

    suspend fun cloudSearch(
        keywords: String,
        limit: Int? = null,
        offset: Int? = null,
        routeCacheSuffix: String = "legacy",
    ): Result<List<WySongDto>> {
        return try {
            check(MusicSourceRuntime.can(SongType.WY, MusicCapability.SEARCH))
            val body = requestCache.load<WyCloudSearchResponse>(
                PublicCacheOperation.SONG_SEARCH, configManager.isLocalMode().toString() + "|wy|search-v2|" + configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl + "|" + routeCacheSuffix,
                listOf(keywords, limit, offset), { it.code == 200 && it.result?.songs?.isNotEmpty() == true },
                negative = { it.isConfirmedEmptySongSearch() }
            ) {
                val body = cookieFirst(
                    operationName = "wy cloudSearch",
                    cookieCall = { cookieRepository.cloudSearch(keywords, limit, offset, type = null) },
                    isValid = { it.code == null || it.code == 200 },
                    anonymousCall = { api.cloudSearch(keywords, limit, offset, type = null) },
                )
                check(body.code == 200 || body.code == null)
                body
            }
            Result.success(body.result?.songs.orEmpty())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun cloudSearchPlaylist(
        keywords: String,
        limit: Int? = null,
        offset: Int? = null,
    ): Result<SearchPlaylistResponse> {
        if (!MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST)) {
            return Result.failure(IllegalStateException("网易歌单已停用"))
        }
        return try {
            val ticket = configManager.musicApiRouteTicket()
            val decision = cn.partialy.pm.network.config.MusicApiRoutePolicy.decide(ticket, "wy", cn.partialy.pm.network.config.MusicApiOperation.PLAYLIST_SEARCH)
            cn.partialy.pm.network.config.logMusicApiRoute(ticket, "wy", decision.operation, decision.route)
            val body = requestCache.load<WyCloudSearchResponse>(
                PublicCacheOperation.PLAYLIST_SEARCH, configManager.isLocalMode().toString() + "|wy|search-v2|" + configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl + "|" + decision.cacheNamespace,
                listOf(keywords, limit, offset), { it.code == 200 && it.result?.playlists?.isNotEmpty() == true },
                negative = { it.isConfirmedEmptyPlaylistSearch() }
            ) {
                val body = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT) native.searchWyPlaylists(keywords, offset ?: 0, limit ?: 30) else api.cloudSearch(keywords, limit, offset, type = 1000)
                check(body.code == null || body.code == 200)
                configManager.requireMusicApiRouteCurrent(ticket)
                body
            }
                configManager.requireMusicApiRouteCurrent(ticket)
                val result = body.result
                val playlists = result?.playlists.orEmpty().mapNotNull { dto ->
                    val id = dto.id.toString()
                    if (id.isBlank() || dto.name.isBlank()) return@mapNotNull null
                    SearchPlaylistInfo(
                        id = id,
                        name = dto.name,
                        coverUrl = dto.coverImgUrl,
                        songCount = dto.trackCount,
                        includeSongName = dto.creator?.nickname.orEmpty(),
                        playCount = dto.playCount,
                        source = SongType.WY,
                    )
                }
                val mapped = SearchPlaylistResponse(
                    lists = playlists,
                    page = ((offset ?: 0) / (limit ?: 30)) + 1,
                    pagesize = limit ?: 30,
                    total = result?.playlistCount ?: playlists.size,
                )
            Result.success(mapped)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPlaylistCategories(): List<WyPlaylistCategoryDto> {
        check(MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST_CATEGORIES))
        val ticket = configManager.musicApiRouteTicket()
        val decision = cn.partialy.pm.network.config.MusicApiRoutePolicy.decide(ticket, "wy", cn.partialy.pm.network.config.MusicApiOperation.PLAYLIST_CATEGORIES)
        cn.partialy.pm.network.config.logMusicApiRoute(ticket, "wy", decision.operation, decision.route)
        return requestCache.load<List<WyPlaylistCategoryDto>>(
            PublicCacheOperation.CATEGORIES, configManager.isLocalMode().toString() + "|wy|" + configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl + "|" + decision.cacheNamespace,
            emptyList(), { it.isNotEmpty() }
        ) {
            val response = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT) native.wyPlaylistCategories() else api.playlistCategories()
            check(response.code == 200)
            configManager.requireMusicApiRouteCurrent(ticket)
            response.sub.orEmpty().filter { it.name.isNotBlank() }.distinctBy { it.name }
        }.also { configManager.requireMusicApiRouteCurrent(ticket) }
    }

    suspend fun getCategoryPlaylists(category: String, page: Int, limit: Int): Pair<List<HomeRecommendPlaylist>, Boolean> {
        check(MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST_CATEGORY))
        require(category.isNotBlank() && page in 1..10000 && limit in 1..100)
        val ticket = configManager.musicApiRouteTicket()
        val decision = cn.partialy.pm.network.config.MusicApiRoutePolicy.decide(ticket, "wy", cn.partialy.pm.network.config.MusicApiOperation.PLAYLIST_LIST)
        cn.partialy.pm.network.config.logMusicApiRoute(ticket, "wy", decision.operation, decision.route)
        return requestCache.load<Pair<List<HomeRecommendPlaylist>, Boolean>>(
            PublicCacheOperation.CATEGORY_LIST, configManager.isLocalMode().toString() + "|wy|" + configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl + "|" + decision.cacheNamespace,
            listOf(category, page, limit), { it.first.isNotEmpty() }
        ) {
            val response = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT) native.wyPublicPlaylists(category, page, limit) else api.categoryPlaylists(category, limit, (page - 1) * limit)
            configManager.requireMusicApiRouteCurrent(ticket)
            check(response.code == 200 && response.playlists != null) { "歌单分类加载失败" }
            val rows = response.playlists.filter { it.id > 0 && it.name.isNotBlank() }.map {
                HomeRecommendPlaylist(it.id.toString(), it.name, it.coverImgUrl, "", it.trackCount, CollectedPlaylistType.WY)
            }
            rows to (response.more && response.playlists.size >= limit)
        }.also { configManager.requireMusicApiRouteCurrent(ticket) }
    }

    suspend fun getRecommendPlaylists(limit: Int = 30): Result<List<HomeRecommendPlaylist>> {
        return try {
            check(MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST))
            val ticket = configManager.musicApiRouteTicket()
            val public = !cookieRepository.hasCookie()
            val decision = cn.partialy.pm.network.config.MusicApiRoutePolicy.decide(ticket, "wy", cn.partialy.pm.network.config.MusicApiOperation.HOME)
            cn.partialy.pm.network.config.logMusicApiRoute(ticket, "wy", decision.operation, decision.route)
            val body = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT) native.wyPublicRecommendations(limit)
            else if (public) api.personalizedPlaylists(limit = limit)
            else cookieFirst(
                operationName = "wy personalized",
                cookieCall = { cookieRepository.personalizedPlaylists(limit = limit) },
                isValid = { it.code == 200 },
                anonymousCall = { api.personalizedPlaylists(limit = limit) },
            )
            if (body.code != 200) {
                return Result.failure(IllegalStateException("wy personalized failed: code=${body.code}"))
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            val playlists = body.result.mapNotNull { it.toHomeRecommendPlaylistOrNull() }
            Result.success(playlists)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getRecommendNewSongs(limit: Int = 30, daily: Boolean = false): Result<List<RecommendSongInfo>> {
        return try {
            check(MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAY))
            val ticket = configManager.musicApiRouteTicket()
            val decision = cn.partialy.pm.network.config.MusicApiRoutePolicy.decide(ticket, "wy", cn.partialy.pm.network.config.MusicApiOperation.HOME)
            val publicLoader: suspend (Boolean) -> List<RecommendSongInfo> = { anonymous ->
                cn.partialy.pm.network.config.logMusicApiRoute(ticket, "wy", decision.operation, decision.route)
                val body = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT) native.wyPublicNewSongs(limit, anonymous = anonymous)
                    else api.personalizedNewSongs(limit = limit)
                check(body.code == 200)
                configManager.requireMusicApiRouteCurrent(ticket)
                body.result.mapNotNull { it.toRecommendSongInfoOrNull() }
            }
            val loader: suspend () -> List<RecommendSongInfo> = {
                val body = cookieFirst(
                    operationName = "wy personalized/newsong",
                    cookieCall = { cookieRepository.personalizedNewSongs(limit = limit) },
                    isValid = { it.code == 200 },
                    anonymousCall = { api.personalizedNewSongs(limit = limit) },
                )
                if (body.code != 200) {
                    throw IllegalStateException("wy personalized/newsong failed")
                }
                body.result.mapNotNull { it.toRecommendSongInfoOrNull() }
            }
            val songs = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT && (!daily || cookieRepository.hasCookie())) {
                publicLoader(false)
            } else if (daily) {
                // 首页匿名每日缓存无论用户是否登录都遵循路由代次，且不缓存账号结果。
                val publicRows = requestCache.load<List<RecommendSongInfo>>(
                    PublicCacheOperation.DAILY, "wy|public-home-daily|" + configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl + "|" + decision.cacheNamespace,
                    listOf(limit), { it.isNotEmpty() }
                ) { publicLoader(true) }
                configManager.requireMusicApiRouteCurrent(ticket)
                // 仅保留既有的个人推荐分支；匿名查询异常不静默改走代理。
                if (publicRows.isEmpty() && cookieRepository.hasCookie() && decision.route != cn.partialy.pm.network.config.MusicApiRoute.DIRECT) {
                    val personal = cookieRepository.personalizedNewSongs(limit = limit).getOrThrow()
                    check(personal.code == 200)
                    personal.result.mapNotNull { it.toRecommendSongInfoOrNull() }
                } else publicRows
            } else if (!cookieRepository.hasCookie()) publicLoader(true) else loader()
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(songs)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getLyric(id: Long): Result<String> {
        return getBestLyric(id).map { it.text }
    }

    suspend fun getBestLyric(id: Long): Result<RawLyric> {
        return getLyricVariants(id).map { it.bestOrEmpty("network_wy_empty") }
    }

    suspend fun getLyricVariants(id: Long): Result<LyricVariants> {
        return try {
            check(MusicSourceRuntime.can(SongType.WY, MusicCapability.LYRICS))
            val result = requestCache.load<LyricVariants>(
                PublicCacheOperation.LYRICS, "wy|lyric|" + configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl,
                listOf(id), { it.word != null || it.line != null }
            ) {
                val body = cookieFirst(
                    operationName = "wy lyric",
                    cookieCall = { cookieRepository.lyric(id) },
                    isValid = { it.code == null || it.code == 200 },
                    anonymousCall = { api.lyric(id) },
                )
                check(body.code == null || body.code == 200)
                val transLrc = body.tlyric?.lyric.orEmpty().trim().takeIf { it.isNotBlank() }
                val romaLrc = body.romalrc?.lyric.orEmpty().trim().takeIf { it.isNotBlank() }
                val wordTransLrc = body.ytlrc?.lyric.orEmpty().trim().takeIf { it.isNotBlank() } ?: transLrc
                val wordRomaLrc = body.yromalrc?.lyric.orEmpty().trim().takeIf { it.isNotBlank() } ?: romaLrc

                val yrc = body.yrc?.lyric.orEmpty().trim()
                    .takeIf { it.isNotBlank() }
                    ?.let {
                        RawLyric(
                            text = it,
                            format = LyricFormat.YRC,
                            source = "network_wy_yrc",
                            translatedText = wordTransLrc,
                            romanText = wordRomaLrc,
                        )
                    }
                val lrc = body.lrc?.lyric.orEmpty().trim()
                    .takeIf { it.isNotBlank() }
                    ?.let {
                        RawLyric(
                            text = it,
                            format = LyricFormat.LRC,
                            source = "network_wy_lrc",
                            translatedText = transLrc ?: wordTransLrc,
                            romanText = romaLrc ?: wordRomaLrc,
                        )
                    }
                val result = LyricVariants(
                    word = yrc?.takeIf { LyricParser.parseContent(it).hasWordTiming },
                    line = lrc?.takeIf { LyricParser.parseContent(it).hasLyrics },
                )
                result
            }
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun <T> cookieFirst(
        operationName: String,
        cookieCall: suspend () -> Result<T>,
        isValid: (T) -> Boolean = { true },
        anonymousCall: suspend () -> T,
    ): T {
        if (cookieRepository.hasCookie()) {
            val result = runCatching { cookieCall() }
                .getOrElse { Result.failure(it) }
            result.fold(
                onSuccess = { value ->
                    if (isValid(value)) return value
                    println("Cookie 请求业务失败，回退匿名接口：$operationName")
                },
                onFailure = { e ->
                    println("Cookie 请求失败，回退匿名接口：$operationName ${e.message}")
                    e.printStackTrace()
                },
            )
        }
        return anonymousCall()
    }
}

private fun WyPersonalizedPlaylistDto.toHomeRecommendPlaylistOrNull(): HomeRecommendPlaylist? {
    if (id <= 0L || name.isBlank()) return null
    return HomeRecommendPlaylist(
        id = id.toString(),
        name = name,
        coverUrl = picUrl,
        playCountLabel = formatWyPlayCount(playCount),
        trackCount = trackCount,
        sourceType = CollectedPlaylistType.WY,
    )
}

private fun WyPersonalizedNewSongDto.toRecommendSongInfoOrNull(): RecommendSongInfo? {
    val rawSong = song
    val songId = (rawSong?.id ?: id).takeIf { it > 0L } ?: return null
    val title = rawSong?.name.orEmpty().ifBlank { name }
    if (title.isBlank()) return null
    val artists = rawSong?.artists.orEmpty()
        .map { it.name.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("、")
    return RecommendSongInfo(
        songname = title,
        author_name = artists,
        hash = songId.toString(),
        sizable_cover = rawSong?.album?.picUrl.orEmpty().ifBlank { picUrl },
        sourceType = SongType.WY,
        albumName = rawSong?.album?.name?.takeIf { it.isNotBlank() },
        duration = rawSong?.duration?.let { (it / 1000).coerceAtLeast(0) },
    )
}

private fun formatWyPlayCount(n: Long): String {
    if (n <= 0L) return "播放"
    return when {
        n >= 100_000_000L -> String.format(Locale.CHINA, "%.1f亿播放", n / 100_000_000.0)
        n >= 10_000L -> String.format(Locale.CHINA, "%.1f万播放", n / 10_000.0)
        else -> String.format(Locale.CHINA, "%d播放", n)
    }
}
