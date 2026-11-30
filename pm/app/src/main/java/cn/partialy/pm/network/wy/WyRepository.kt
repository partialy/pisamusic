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
import cn.partialy.pm.network.cache.Cache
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
    private val cookieRepository: WyCookieRepository,
) {
    private val cache = Cache(timeout = 2 * 60 * 1000)

    suspend fun cloudSearch(
        keywords: String,
        limit: Int? = null,
        offset: Int? = null,
    ): Result<List<WySongDto>> {
        return try {
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl}|wy_cloud_${keywords}_${limit}_$offset"
            cache.get<List<WySongDto>>(cacheKey)?.let { return Result.success(it) }
            val body = cookieFirst(
                operationName = "wy cloudSearch",
                cookieCall = { cookieRepository.cloudSearch(keywords, limit, offset, type = null) },
                isValid = { it.code == null || it.code == 200 },
                anonymousCall = { api.cloudSearch(keywords, limit, offset, type = null) },
            )
            val songs = body.result?.songs.orEmpty()
            cache.set(cacheKey, songs)
            Result.success(songs)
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
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl}|wy_cloud_playlist_${keywords}_${limit}_$offset"
            cache.get<SearchPlaylistResponse>(cacheKey)?.let { return Result.success(it) }
            val body = cookieFirst(
                operationName = "wy cloudSearch playlist",
                cookieCall = { cookieRepository.cloudSearch(keywords, limit, offset, type = 1000) },
                isValid = { it.code == null || it.code == 200 },
                anonymousCall = { api.cloudSearch(keywords, limit, offset, type = 1000) },
            )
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
            cache.set(cacheKey, mapped)
            Result.success(mapped)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPlaylistCategories(): List<WyPlaylistCategoryDto> {
        check(MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST_CATEGORIES))
        val response = api.playlistCategories()
        check(response.code == 200) { "歌单分类加载失败" }
        return response.sub.orEmpty().filter { it.name.isNotBlank() }.distinctBy { it.name }
    }

    suspend fun getCategoryPlaylists(category: String, page: Int, limit: Int): Pair<List<HomeRecommendPlaylist>, Boolean> {
        check(MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST_CATEGORY))
        require(category.isNotBlank() && page in 1..10000 && limit in 1..100)
        val response = api.categoryPlaylists(category, limit, (page - 1) * limit)
        check(response.code == 200 && response.playlists != null) { "歌单分类加载失败" }
        val rows = response.playlists.filter { it.id > 0 && it.name.isNotBlank() }.map {
            HomeRecommendPlaylist(it.id.toString(), it.name, it.coverImgUrl, "", it.trackCount, CollectedPlaylistType.WY)
        }
        return rows to (response.more && response.playlists.size >= limit)
    }

    suspend fun getRecommendPlaylists(limit: Int = 30): Result<List<HomeRecommendPlaylist>> {
        return try {
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl}|wy_personalized_playlists_$limit"
            cache.get<List<HomeRecommendPlaylist>>(cacheKey)?.let { return Result.success(it) }
            val body = cookieFirst(
                operationName = "wy personalized",
                cookieCall = { cookieRepository.personalizedPlaylists(limit = limit) },
                isValid = { it.code == 200 },
                anonymousCall = { api.personalizedPlaylists(limit = limit) },
            )
            if (body.code != 200) {
                return Result.failure(IllegalStateException("wy personalized failed: code=${body.code}"))
            }
            val playlists = body.result.mapNotNull { it.toHomeRecommendPlaylistOrNull() }
            cache.set(cacheKey, playlists)
            Result.success(playlists)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getRecommendNewSongs(limit: Int = 30): Result<List<RecommendSongInfo>> {
        return try {
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl}|wy_personalized_newsongs_$limit"
            cache.get<List<RecommendSongInfo>>(cacheKey)?.let { return Result.success(it) }
            val body = cookieFirst(
                operationName = "wy personalized/newsong",
                cookieCall = { cookieRepository.personalizedNewSongs(limit = limit) },
                isValid = { it.code == 200 },
                anonymousCall = { api.personalizedNewSongs(limit = limit) },
            )
            if (body.code != 200) {
                return Result.failure(IllegalStateException("wy personalized/newsong failed: code=${body.code}"))
            }
            val songs = body.result.mapNotNull { it.toRecommendSongInfoOrNull() }
            cache.set(cacheKey, songs)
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
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl}|wy_lyric_variants_v2_$id"
            cache.get<LyricVariants>(cacheKey)?.let { return Result.success(it) }
            val body = cookieFirst(
                operationName = "wy lyric",
                cookieCall = { cookieRepository.lyric(id) },
                isValid = { it.code == null || it.code == 200 },
                anonymousCall = { api.lyric(id) },
            )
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
            if (result.word != null || result.line != null) cache.set(cacheKey, result)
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
