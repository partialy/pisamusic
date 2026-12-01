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
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.api.MusicLinkPlayRequest
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.api.checkPlaybackHttp
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.utils.SongCoverUrl
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val MUSIC_SERVICE_MAX_SEARCH_PAGE = 10_000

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
    private val systemApi: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
    private val configManager: ConfigManager,
) {
    private val coverRequests = Semaphore(3)

    internal fun currentRuntime(): ConfigManager.RuntimeBootstrapState = configManager.getRuntimeBootstrapState()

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
    ): List<SearchTrackRow> {
        require(keyword.isNotBlank() && page in 1..MUSIC_SERVICE_MAX_SEARCH_PAGE && limit in 1..200)
        require(!configManager.isLocalMode() && source.platform in runtime.musicServiceSources)
        val songs = api.search(runtime, source.platform, keyword.trim(), page, limit).checkedData().orEmpty()
        val rows = (if (preview) songs.take(limit) else songs).mapNotNull { it.toSearchTrackRow(source) }
        if (songs.isNotEmpty() && rows.isEmpty()) {
            throw MusicServiceException("music-service 歌曲数据格式无效")
        }
        return if (!preview && source == MusicServiceSource.FIVESING) resolveFivesingCovers(rows, runtime) else rows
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
                    MusicServiceSource.QQ -> mapOf("songmid" to id)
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
        if (source == MusicServiceSource.QQ) {
            try {
                val response = api.getQQLyrics(runtime, request)
                if (response.code !in listOf(404, 501)) {
                    val tracks = response.checkedData() ?: return null
                    return QQLyricParser.structured(tracks.format, tracks.original, tracks.romanization, tracks.translation)
                }
            } catch (error: HttpException) {
                if (error.code() !in listOf(404, 501)) throw error
            }
            return QQLyricParser.legacy(api.getLyrics(runtime, request).checkedData().orEmpty())
        }
        val text = api.getLyrics(runtime, request).checkedData()?.trim().orEmpty()
        if (text.isEmpty() || text.length > 2 * 1024 * 1024) return null
        val parsed = LyricParser.parseBest(text, "network_music_service")
        return if (parsed.hasLyrics) RawLyric(text, parsed.format, parsed.source) else null
    }

    // Online playlist capabilities are separate from local playlist membership.
    private fun playlistRuntime(source: MusicServiceSource, capability: MusicCapability) =
        runtimeFor(source, capability) ?: throw MusicServiceException("在线歌单能力未启用")

    suspend fun searchPlaylists(source: MusicServiceSource, keyword: String, limit: Int = 20): List<MusicServicePlaylist> {
        require(keyword.isNotBlank() && limit in 1..200)
        return api.searchPlaylists(playlistRuntime(source, MusicCapability.PLAYLIST_SEARCH),
            source.platform, keyword.trim(), 1, limit).checkedData().orEmpty()
            .filter { it.source == source.wireSource && !it.id.isNullOrBlank() }
    }

    suspend fun playlistTracks(source: MusicServiceSource, id: String): List<SearchTrackRow> {
        require(id.isNotBlank())
        val songs = api.playlistTracks(playlistRuntime(source, MusicCapability.PLAYLIST_TRACKS),
            source.platform, id).checkedData() ?: throw MusicServiceException("歌单曲目响应无效")
        return mapPlaylistTracks(source, songs)
    }

    suspend fun parsePlaylist(source: MusicServiceSource, link: String): Pair<MusicServicePlaylist, List<SearchTrackRow>> {
        require(link.isNotBlank())
        val result = api.parsePlaylist(playlistRuntime(source, MusicCapability.PLAYLIST_PARSE),
            source.platform, link.trim()).checkedData() ?: throw MusicServiceException("歌单解析响应无效")
        val playlist = result.playlist?.takeIf { it.source == source.wireSource && !it.id.isNullOrBlank() }
            ?: throw MusicServiceException("歌单解析标识无效")
        return playlist to mapPlaylistTracks(source, result.songs ?: throw MusicServiceException("歌单曲目响应无效"))
    }

    suspend fun recommendedPlaylists(source: MusicServiceSource): List<MusicServicePlaylist> =
        api.recommendedPlaylists(playlistRuntime(source, MusicCapability.PLAYLIST_RECOMMENDED),
            source.platform).checkedData().orEmpty().filter { it.source == source.wireSource && !it.id.isNullOrBlank() }

    suspend fun playlistCategories(source: MusicServiceSource): List<MusicServicePlaylistCategory> =
        api.playlistCategories(playlistRuntime(source, MusicCapability.PLAYLIST_CATEGORIES),
            source.platform).checkedData().orEmpty().filter { it.source == source.wireSource && !it.id.isNullOrBlank() }

    suspend fun categoryPlaylists(source: MusicServiceSource, categoryId: String, limit: Int = 20, page: Int = 1): List<MusicServicePlaylist> {
        require(categoryId.isNotBlank() && limit in 1..200 && page in 1..10000)
        return api.categoryPlaylists(playlistRuntime(source, MusicCapability.PLAYLIST_CATEGORY),
            source.platform, categoryId, page, limit).checkedData().orEmpty()
            .filter { it.source == source.wireSource && !it.id.isNullOrBlank() }
    }

    private fun mapPlaylistTracks(source: MusicServiceSource, songs: List<MusicServiceSong>): List<SearchTrackRow> {
        // Preserve valid rows and their original ordering, including repeated songs.
        val rows = songs.mapNotNull { it.toSearchTrackRow(source) }
        if (songs.isNotEmpty() && rows.isEmpty()) throw MusicServiceException("歌单曲目格式无效")
        return rows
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
