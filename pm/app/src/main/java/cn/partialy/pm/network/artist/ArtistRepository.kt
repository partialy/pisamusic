package cn.partialy.pm.network.artist

import cn.partialy.pm.model.*
import cn.partialy.pm.network.api.KgApiService
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.wy.WyApiService
import cn.partialy.pm.network.artist.ArtistMappers.arr
import cn.partialy.pm.network.artist.ArtistMappers.count
import cn.partialy.pm.network.artist.ArtistMappers.flag
import cn.partialy.pm.network.artist.ArtistMappers.obj
import cn.partialy.pm.network.artist.ArtistMappers.str
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject
import javax.inject.Singleton

/** 公开歌手/专辑读取：已验证子接口优先匿名直连，未验证接口保留原路径。 */
@Singleton
class ArtistRepository @Inject constructor(
    private val kg: KgApiService,
    private val wy: WyApiService,
    private val qq: QqApiService,
    private val config: ConfigManager,
    private val music: MusicServiceRepository,
    private val cache: RequestCacheManager,
    private val native: NativeMusicClient,
    private val qqNative: QqNativeClient,
) {
    fun available(source: SongType): Boolean =
        source.supportsArtistProfile && MusicSourceRuntime.can(source, MusicCapability.SEARCH)

    private fun runtime(source: SongType): ConfigManager.RuntimeBootstrapState {
        check(available(source)) { "当前音源已停用" }
        return if (source == SongType.QQ)
            music.runtimeFor(MusicServiceSource.QQ, MusicCapability.SEARCH) ?: error("QQ 音乐已停用")
        else config.captureRuntimeState()
    }

    private fun namespace(source: SongType, state: ConfigManager.RuntimeBootstrapState): String {
        val endpoint = when (source) {
            SongType.KG -> state.endpoints.kgBaseUrl
            SongType.WY -> state.endpoints.wyBaseUrl
            SongType.QQ -> state.endpoints.msBaseUrl
            else -> error("不支持的音源")
        }
        return "artist-v4|${source.name}|$endpoint|${MusicApiRoutePolicy.ticket(state.musicSources).cacheSuffix}"
    }

    private fun verify(source: SongType, state: ConfigManager.RuntimeBootstrapState) {
        check(available(source) && namespace(source, runtime(source)) == namespace(source, state)) { "音源配置已变化" }
    }

    private fun publicOperation(source: SongType, path: String): MusicApiOperation? = when (source) {
        SongType.KG -> when (path) {
            "search", "artist/detail", "artist/audios/new", "artist/albums", "artist/honour" -> MusicApiOperation.ARTIST
            "album/detail", "album/songs" -> MusicApiOperation.ALBUM
            else -> null
        }
        SongType.WY -> when (path) {
            "cloudSearch", "artist/detail", "artist/songs", "artist/album", "artist/desc", "artist/follow/count" -> MusicApiOperation.ARTIST
            "album" -> MusicApiOperation.ALBUM
            else -> null
        }
        SongType.QQ -> when {
            path == "search/search_by_type" || path.matches(Regex("singer/[a-zA-Z0-9]{5,30}/(similar|info|songs|desc|tabs/(album|wiki|composer|lyricist|arranger|producer|musician))")) -> MusicApiOperation.ARTIST
            path.matches(Regex("album/([1-9][0-9]{0,9}|[a-zA-Z0-9]{5,30})/(detail|songs)")) -> MusicApiOperation.ALBUM
            else -> null
        }
        else -> null
    }

    private suspend fun read(source: SongType, state: ConfigManager.RuntimeBootstrapState,
                             path: String, params: Map<String, String> = emptyMap()): JsonObject {
        verify(source, state)
        val ticket = MusicApiRoutePolicy.ticket(state.musicSources)
        val op = publicOperation(source, path)
        val decision = op?.let { MusicApiRoutePolicy.decide(ticket, source.name.lowercase(), it) }
        if (decision != null) logMusicApiRoute(ticket, decision.source, decision.operation, decision.route)
        val raw = if (decision?.route == MusicApiRoute.DIRECT) {
            if (source == SongType.QQ) qqNative.publicArtistRead(path, params) else native.publicArtistRead(source, path, params)
        } else when (source) {
            SongType.KG -> if (path == "artist/detail") Gson().toJsonTree(kg.getArtistDetail(params.getValue("id"), state)).asJsonObject else kg.artistRead(state, path, params)
            SongType.WY -> wy.artistRead(state, path, params)
            SongType.QQ -> qq.artistRead(state, "qq/$path", params)
            else -> error("不支持的音源")
        }
        verify(source, state)
        return ArtistMappers.checked(source, raw)
    }

    private suspend inline fun <reified T : Any> publicLoad(
        source: SongType, operation: PublicCacheOperation, params: List<Any?>, fresh: Boolean,
        noinline valid: (T) -> Boolean, crossinline loader: suspend (ConfigManager.RuntimeBootstrapState) -> T,
    ): T {
        val state = runtime(source)
        val result = cache.load(
            operation = operation,
            namespace = namespace(source, state),
            params = params,
            valid = valid,
            forceRefresh = fresh,
            source = source.name.lowercase(),
        ) { loader(state).also { verify(source, state) } }
        verify(source, state)
        return result
    }

    suspend fun search(source: SongType, keyword: String, nextKey: String? = null,
                       pageSize: Int = 30, fresh: Boolean = false): ArtistPage<ArtistSummary> {
        require(keyword.isNotBlank())
        val n = pageSize.coerceIn(1, 100)
        val p = cursor(source, nextKey)
        return publicLoad(source, PublicCacheOperation.SONG_SEARCH, listOf("artist-search", keyword.trim(), p, n), fresh,
            { page: ArtistPage<ArtistSummary> -> page.items.all { it.ref.key.source == source } }) { state ->
            val body = when (source) {
                SongType.KG -> read(source, state, "search", mapOf("keywords" to keyword.trim(), "type" to "author", "page" to "$p", "pagesize" to "$n"))
                SongType.WY -> read(source, state, "cloudSearch", mapOf("keywords" to keyword.trim(), "type" to "100", "offset" to "$p", "limit" to "$n"))
                SongType.QQ -> read(source, state, "search/search_by_type", mapOf("keyword" to keyword.trim(), "search_type" to "1", "page" to "$p", "num" to "$n", "highlight" to "false"))
                else -> error("不支持的音源")
            }
            val data = body.obj(if (source == SongType.WY) "result" else "data") ?: error("搜索响应为空")
            val raw = data.arr(when (source) { SongType.KG -> "lists"; SongType.WY -> "artists"; else -> "singer" })
            val total = data.count(when (source) { SongType.KG -> "total"; SongType.WY -> "artistCount"; else -> "total_num" })
            val items = ArtistMappers.mapped(raw) { ArtistMappers.summary(source, it) }.distinctBy { it.ref.key }
            paged(source, p, n, raw.size, total, items, if (source == SongType.QQ) data.count("nextpage")?.takeIf { it > 0 }?.let { it > p } else null)
        }
    }

    suspend fun detail(key: ArtistKey, fresh: Boolean = false): ArtistDetail =
        publicLoad(key.source, PublicCacheOperation.METADATA, listOf("artist-detail", key.artistId), fresh,
            { value: ArtistDetail -> value.summary.ref.key == key }) { state ->
            val source = key.source
            val id = key.artistId
            val body = when (source) {
                SongType.KG -> read(source, state, "artist/detail", mapOf("id" to id))
                SongType.WY -> read(source, state, "artist/detail", mapOf("id" to id))
                SongType.QQ -> read(source, state, "singer/$id/info")
                else -> error("不支持的音源")
            }
            ArtistMappers.detail(source, key, body)
        }

    suspend fun fanCount(key: ArtistKey): Long? {
        if (key.source != SongType.WY) return null
        // follow/count 同时返回账号状态；不写共享缓存。
        val state = runtime(key.source)
        return read(key.source, state, "artist/follow/count", mapOf("id" to key.artistId)).obj("data")?.count("fansCnt")
    }

    suspend fun songs(key: ArtistKey, role: ArtistRole = ArtistRole.SING, sort: ArtistSongSort = ArtistSongSort.HOT,
                      nextKey: String? = null, pageSize: Int = 30, fresh: Boolean = false): ArtistPage<SongInfo> {
        val source = key.source
        require(source == SongType.QQ || role == ArtistRole.SING)
        val p = cursor(source, nextKey)
        val n = pageSize.coerceIn(1, 100)
        val id = key.artistId
        val cacheKey = if (source == SongType.WY) "artist-songs-v2" else "artist-songs"
        return publicLoad(source, PublicCacheOperation.PLAYLIST_TRACKS, listOf(cacheKey, id, role.name, sort.name, p, n), fresh,
            { page: ArtistPage<SongInfo> -> page.items.all { it.type == source } }) { state ->
            val body = when (source) {
                SongType.KG -> read(source, state, "artist/audios/new", mapOf("id" to id, "page" to "$p", "pagesize" to "$n", "sort" to if (sort == ArtistSongSort.HOT) "hot" else "new"))
                SongType.WY -> read(source, state, "artist/songs", mapOf("id" to id, "offset" to "$p", "limit" to "$n", "order" to if (sort == ArtistSongSort.HOT) "hot" else "time"))
                SongType.QQ -> read(source, state, if (role == ArtistRole.SING) "singer/$id/songs" else "singer/$id/tabs/${role.qqPath}",
                    mapOf("page" to "$p", "num" to "$n", "order" to if (sort == ArtistSongSort.HOT) "1" else "0"))
                else -> error("不支持的音源")
            }
            val data = if (source == SongType.WY) body else body.obj("data") ?: error("歌曲响应为空")
            val raw = when {
                source == SongType.QQ && role != ArtistRole.SING -> data.obj("song_tab")?.arr("songs") ?: error("歌曲响应为空")
                source == SongType.QQ -> data.arr("song_list")
                else -> data.arr("songs")
            }
            val total = data.count("total") ?: data.count("total_num")
            val items = ArtistMappers.mapped(raw) { ArtistMappers.song(source, it) }.distinctBy { it.type to it.id }
            paged(source, p, n, raw.size, total, items, data.flag("more") ?: data.flag("has_more"))
        }
    }

    suspend fun availableRoles(key: ArtistKey): Set<ArtistRole> = supervisorScope {
        if (key.source != SongType.QQ) return@supervisorScope setOf(ArtistRole.SING)
        val probes = ArtistRole.entries.filter { it != ArtistRole.SING }.map { role ->
            async { optional { songs(key, role, pageSize = 1).items.isNotEmpty() }?.let { if (it) role else null } }
        }
        setOf(ArtistRole.SING) + probes.mapNotNull { it.await() }
    }

    suspend fun albums(key: ArtistKey, nextKey: String? = null, pageSize: Int = 30, fresh: Boolean = false): ArtistPage<ArtistAlbum> {
        val source = key.source
        val id = key.artistId
        val p = cursor(source, nextKey)
        val n = pageSize.coerceIn(1, 100)
        return publicLoad(source, PublicCacheOperation.PLAYLIST_DETAIL, listOf("artist-albums", id, p, n), fresh,
            { page: ArtistPage<ArtistAlbum> -> page.items.all { it.key.source == source } }) { state ->
            val body = when (source) {
                SongType.KG -> read(source, state, "artist/albums", mapOf("id" to id, "page" to "$p", "pagesize" to "$n"))
                SongType.WY -> read(source, state, "artist/album", mapOf("id" to id, "offset" to "$p", "limit" to "$n"))
                SongType.QQ -> read(source, state, "singer/$id/tabs/album", mapOf("page" to "$p", "num" to "$n"))
                else -> error("不支持的音源")
            }
            val data = if (source == SongType.QQ) body.obj("data") ?: error("专辑响应为空") else body
            val raw = when (source) {
                SongType.KG -> body.arr("data")
                SongType.WY -> body.arr("hotAlbums")
                else -> data.obj("album_tab")?.arr("albums") ?: error("专辑响应为空")
            }
            val items = ArtistMappers.mapped(raw) { ArtistMappers.album(source, it) }.distinctBy { it.key }
            val total = data.count("total") ?: data.obj("artist")?.count("albumSize")
            paged(source, p, n, raw.size, total, items, data.flag("more") ?: data.flag("has_more"))
        }
    }

    suspend fun biography(detail: ArtistDetail, fresh: Boolean = false): ArtistBiography = supervisorScope {
        val key = detail.summary.ref.key
        val source = key.source
        val id = key.artistId
        val state = runtime(source)
        val description = async {
            when (source) {
                SongType.KG -> ArtistBiography(detail.intro,
                    listOfNotNull(detail.birthday?.let { ArtistAttribute("生日", it) }), detail.sections)
                SongType.WY -> {
                    val data = read(source, state, "artist/desc", mapOf("id" to id))
                    ArtistBiography(data.str("briefDesc") ?: detail.intro, sections = data.arr("introduction").mapNotNull {
                        it.str("txt")?.let { text -> ArtistBiographySection(it.str("ti"), text) }
                    })
                }
                SongType.QQ -> {
                    val data = read(source, state, "singer/$id/desc").obj("data") ?: error("歌手简介为空")
                    val row = data.arr("singer_list").firstOrNull { it.obj("basic_info")?.str("mid") == id }
                        ?: error("歌手简介不匹配")
                    val info = row.obj("ex_info")
                    val attributes = listOfNotNull(
                        info?.str("foreign_name")?.let { ArtistAttribute("外文名", it) },
                        info?.str("birthday")?.let { ArtistAttribute("生日", it) },
                        info?.str("area")?.let { ArtistAttribute("地区", it) },
                    )
                    ArtistBiography(ArtistMappers.wikiIntro(row.str("wiki")) ?: info?.str("desc"), attributes)
                }
                else -> error("不支持的音源")
            }
        }
        val honours = async {
            optional {
                when (source) {
                    SongType.KG -> read(source, state, "artist/honour", mapOf("id" to id)).obj("data")
                        ?.arr("info_list").orEmpty().mapNotNull { it.str("media_name") }.distinct()
                    SongType.QQ -> read(source, state, "singer/$id/tabs/wiki").obj("data")
                        ?.arr("introduction_tab").orEmpty().flatMap { it.arr("ArtistAchievementList") }
                        .flatMap { it.arr("Awards") }.mapNotNull { it.str("Title") }.distinct()
                    else -> emptyList()
                }
            }.orEmpty()
        }
        val similar = async {
            optional {
                val raw = when (source) {
                    SongType.WY -> read(source, state, "simi/artist", mapOf("id" to id)).arr("artists")
                    SongType.QQ -> read(source, state, "singer/$id/similar").obj("data")?.arr("singerlist").orEmpty()
                    else -> emptyList()
                }
                ArtistMappers.mapped(raw) { ArtistMappers.summary(source, it) }.distinctBy { it.ref.key }
            }.orEmpty()
        }
        val bio = optional { description.await() } ?: ArtistBiography(detail.intro, sections = detail.sections)
        verify(source, state)
        bio.copy(honours = honours.await(), similarArtists = similar.await())
    }

    suspend fun albumDetail(key: ArtistAlbumKey, fallback: ArtistAlbum? = null): ArtistAlbumDetail {
        val source = key.source
        val state = runtime(source)
        val id = key.albumId
        val body = when (source) {
            SongType.KG -> read(source, state, "album/detail", mapOf("id" to id))
            SongType.WY -> read(source, state, "album", mapOf("id" to id))
            SongType.QQ -> read(source, state, "album/$id/detail")
            else -> error("不支持的音源")
        }
        val data = when (source) {
            SongType.KG -> body.arr("data").firstOrNull() ?: body.obj("data")
            SongType.WY -> body.obj("album")
            SongType.QQ -> body.obj("data")?.let { it.obj("album") ?: it.obj("basic_info") ?: it.obj("album_info") ?: it }
            else -> null
        } ?: error("专辑详情响应为空")
        val mapped = ArtistMappers.album(source, data)?.takeIf { it.key == key } ?: fallback?.takeIf { it.key == key }
            ?: error("专辑详情不匹配")
        return ArtistAlbumDetail(mapped, data.str("intro") ?: data.str("description") ?: data.str("desc"))
    }

    suspend fun albumTracks(key: ArtistAlbumKey, nextKey: String? = null, pageSize: Int = 30,
                            fresh: Boolean = false): ArtistPage<SongInfo> {
        val source = key.source
        val id = key.albumId
        val p = cursor(source, nextKey)
        val n = pageSize.coerceIn(1, 100)
        val cacheKey = if (source == SongType.WY) "album-tracks-v2" else "album-tracks"
        return publicLoad(source, PublicCacheOperation.PLAYLIST_TRACKS, listOf(cacheKey, id, p, n), fresh,
            { page: ArtistPage<SongInfo> -> page.items.all { it.type == source } }) { state ->
            val body = when (source) {
                SongType.KG -> read(source, state, "album/songs", mapOf("id" to id, "page" to "$p", "pagesize" to "$n"))
                SongType.WY -> read(source, state, "album", mapOf("id" to id))
                SongType.QQ -> read(source, state, "album/$id/songs", mapOf("page" to "$p", "num" to "$n"))
                else -> error("不支持的音源")
            }
            val data = body.obj("data") ?: body
            val raw = when (source) {
                SongType.KG -> data.arr("songs").ifEmpty { data.arr("info") }.ifEmpty { body.arr("data") }
                SongType.WY -> body.arr("songs")
                SongType.QQ -> data.arr("song_list")
                else -> emptyList()
            }
            val items = ArtistMappers.mapped(raw) { ArtistMappers.song(source, it) }.distinctBy { it.type to it.id }
            val total = data.count("total_num") ?: data.count("total") ?: body.count("total")
            if (source == SongType.WY) ArtistPage(items, raw.size.toLong(), false, null)
            else paged(source, p, n, raw.size, total, items, data.flag("has_more"))
        }
    }

    private fun cursor(source: SongType, key: String?): Int =
        key?.toIntOrNull()?.takeIf { it >= if (source == SongType.WY) 0 else 1 }
            ?: if (source == SongType.WY) 0 else 1

    private fun <T> paged(source: SongType, page: Int, size: Int, rawCount: Int, total: Long?, items: List<T>, more: Boolean?): ArtistPage<T> {
        val consumed = if (source == SongType.WY) page.toLong() + rawCount else (page - 1L) * size + rawCount
        val next = if (source == SongType.WY) page + rawCount else page + 1
        return ArtistMappers.page(items, rawCount, total, next, consumed,
            more ?: if (total == null) rawCount >= size else null)
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (error: CancellationException) { throw error } catch (_: Exception) { null }
}
