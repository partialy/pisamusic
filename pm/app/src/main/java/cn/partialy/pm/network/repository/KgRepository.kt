package cn.partialy.pm.network.repository

import cn.partialy.pm.model.HotSearchResponse
import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.KgPlaylistDetailApiResponse
import cn.partialy.pm.model.KgPlaylistDetailItem
import cn.partialy.pm.model.KgPlaylistTrackAllApiResponse
import cn.partialy.pm.model.KgPlaylistTagParent
import cn.partialy.pm.model.NewSongInfo
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.model.RecommendSongResponse
import cn.partialy.pm.model.TopPlaylistSpecialItem
import cn.partialy.pm.model.TopCardData
import cn.partialy.pm.model.SearchPlaylistInfo
import cn.partialy.pm.model.SearchPlaylistResponse
import cn.partialy.pm.model.SearchSongResponse
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricVariants
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.fault.PlaybackDiagnosticRequest
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLogger
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.network.api.KgApiService
import cn.partialy.pm.network.kg.DfidHolder
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.cookie.KugouCookieRepository
import com.google.gson.JsonObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class KgRepository @Inject constructor(
    private val api: KgApiService,
    private val configManager: ConfigManager,
    private val requestCache: RequestCacheManager,
    private val dfidHolder: DfidHolder,
    private val cookieRepository: KugouCookieRepository,
    private val native: cn.partialy.pm.network.nativeapi.NativeMusicClient,
) {
    data class TopPlaylistPageResult(
        val list: List<HomeRecommendPlaylist>,
        val hasNext: Boolean,
        val total: Int,
    )

    private val dfidMutex = Mutex()
    private val startupDfidAttempted = AtomicBoolean(false)

    /**
     * 仅在每次 App 启动时尝试获取一次 `dfid`：
     * - 本地已持久化则直接跳过，永久复用；
     * - 未获取到则仅记录日志，不阻塞业务请求，待下次启动再尝试。
     */
    suspend fun fetchDfidOnStartup() {
        if (cookieRepository.hasCookie() || !dfidHolder.dfid.isNullOrBlank()) return
        if (!startupDfidAttempted.compareAndSet(false, true)) return
        dfidMutex.withLock {
            if (!dfidHolder.dfid.isNullOrBlank()) return
            if (configManager.isLocalMode()) return
            if (!configManager.isRuntimeAvailable()) {
                runCatching { configManager.ensureBootstrapReadyIfNeeded() }
            }
            if (!configManager.isRuntimeAvailable()) return
            val logger = PmLoggerRuntime.getOrNull()
            try {
                val resp = api.registerDev()
                val d = extractDfidFromRegisterDev(resp)
                if (d == null) {
                    logger?.warn(
                        category = LogCategory.SEARCH,
                        eventName = "dfid_state",
                        message = "KG DFID register/dev returned no dfid",
                        fields = mapOf(
                            "state" to "empty",
                            "status" to (resp.get("status")?.toString().orEmpty()),
                            "error_code" to (resp.get("error_code")?.toString().orEmpty()),
                        ),
                        source = "KG",
                    )
                    return
                }
                dfidHolder.dfid = d
                logger?.info(
                    category = LogCategory.SEARCH,
                    eventName = "dfid_state",
                    message = "KG DFID initialized and persisted",
                    fields = mapOf("state" to "ready"),
                    source = "KG",
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                logger?.warn(
                    category = LogCategory.SEARCH,
                    eventName = "dfid_state",
                    message = "KG DFID startup init failed",
                    fields = mapOf("state" to "init_failed"),
                    source = "KG",
                    throwable = error,
                )
            }
        }
    }

    suspend fun getRecommendSongs(): Result<RecommendSongResponse> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY))
            val publicResult = try {
                Result.success(requestCache.load<RecommendSongResponse>(
                    PublicCacheOperation.DAILY, configManager.isLocalMode().toString() + "|kg|public-daily|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl,
                    emptyList(), { it.song_list.isNotEmpty() }
                ) {
                    api.getRecommendSongs().also { check(it.code == 0) }.data
                })
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
            val data = publicResult.getOrNull()
                ?.takeIf { it.song_list.isNotEmpty() || !cookieRepository.hasCookie() }
                ?: if (cookieRepository.hasCookie()) cookieRepository.getRecommendSongs().getOrThrow()
                else publicResult.getOrThrow()
            Result.success(data)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getTopCardSongs(cardId: Int, bypassCache: Boolean = false): Result<TopCardData> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY))
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.HOME)
            val anonymousPublic = cardId in 3..5 && !bypassCache
            val ts = if (bypassCache) System.currentTimeMillis() else null
            val bypassHeader = if (bypassCache) "1" else null
            val response = if (anonymousPublic) {
                logMusicApiRoute(ticket, "kg", MusicApiOperation.HOME, decision.route)
                val result = if (decision.route == MusicApiRoute.DIRECT) native.kgPublicTopCard(cardId)
                    else api.getTopCard(cardId = cardId)
                configManager.requireMusicApiRouteCurrent(ticket)
                result
            } else cookieFirst(
                operationName = "kg top/card",
                cookieCall = { cookieRepository.getTopCard(cardId, timestamp = ts) },
                isValid = { it.errorCode == 0 && it.status == 1 && it.data != null },
                anonymousCall = { api.getTopCard(cardId = cardId, timestamp = ts, bypassCache = bypassHeader) },
            )
            val data = response.data
            if (response.errorCode != 0 || response.status != 1 || data == null) {
                return Result.failure(
                    IllegalStateException("歌曲推荐卡片失败: cardId=$cardId status=${response.status} error=${response.errorCode}"),
                )
            }
            Result.success(data)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 首页推荐歌单：GET top/playlist?category_id=0 */
    suspend fun getRecommendPlaylists(forceRefresh: Boolean): Result<List<HomeRecommendPlaylist>> {
        return getRecommendPlaylists(categoryId = 0, page = 1, pagesize = null, forceRefresh = forceRefresh)
    }

    suspend fun getRecommendPlaylists(
        categoryId: Int = 0,
        page: Int = 1,
        pagesize: Int? = null,
        forceRefresh: Boolean = false,
    ): Result<List<HomeRecommendPlaylist>> {
        return getPublicPlaylistPage(categoryId, page, pagesize, forceRefresh).map { it.list }
    }

    suspend fun getRecommendPlaylistsPage(categoryId: Int = 0, page: Int = 1, pagesize: Int? = null): Result<TopPlaylistPageResult> =
        getPublicPlaylistPage(categoryId, page, pagesize)

    private suspend fun getPublicPlaylistPage(categoryId: Int, page: Int, pagesize: Int?, forceRefresh: Boolean = false): Result<TopPlaylistPageResult> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST) ||
            (categoryId != 0 && !MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORY))) {
            return Result.failure(IllegalStateException("KG playlist capability disabled"))
        }
        return try {
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.PLAYLIST_LIST)
            // 推荐标准 30 条分页已实测；非标准大小的后续页仍保留原路径。
            val migrated = categoryId != 0 || page == 1 || (pagesize ?: 30) == 30
            if (migrated) logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val result = requestCache.load<TopPlaylistPageResult>(
                if (categoryId == 0) PublicCacheOperation.RECOMMENDED else PublicCacheOperation.CATEGORY_LIST,
                configManager.isLocalMode().toString() + "|kg|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + if (migrated) "|" + decision.cacheNamespace else "|legacy",
                listOf(categoryId, page, pagesize), { it.list.isNotEmpty() }, forceRefresh = forceRefresh
            ) {
                val response = if (migrated && decision.route == MusicApiRoute.DIRECT) native.kgPublicPlaylists(categoryId, page, pagesize ?: 30)
                else if (migrated) api.getTopPlaylists(categoryId = categoryId, withsong = 0, page = page, pagesize = pagesize)
                else cookieFirst(
                    operationName = "kg top/playlist",
                    cookieCall = { cookieRepository.getTopPlaylists(categoryId = categoryId, withsong = 0, page = page, pagesize = pagesize) },
                    isValid = { it.errorCode == 0 && it.status == 1 && it.data != null },
                    anonymousCall = { api.getTopPlaylists(categoryId = categoryId, withsong = 0, page = page, pagesize = pagesize) },
                )
                check(response.errorCode == 0 && response.status == 1)
                if (migrated) configManager.requireMusicApiRouteCurrent(ticket)
                val data = requireNotNull(response.data)
                TopPlaylistPageResult(data.specialList.orEmpty().map { it.toHomeRecommendPlaylist() }.filter { it.name.isNotBlank() },
                    data.hasNext == 1, data.total)
            }
            if (migrated) configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(result)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun getPlaylistTags(): Result<List<KgPlaylistTagParent>> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORIES) || !MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORY)) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        return try {
            val ticket = configManager.musicApiRouteTicket()
            val decision = cn.partialy.pm.network.config.MusicApiRoutePolicy.decide(ticket, "kg", cn.partialy.pm.network.config.MusicApiOperation.PLAYLIST_CATEGORIES)
            cn.partialy.pm.network.config.logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val tags = requestCache.load<List<KgPlaylistTagParent>>(
                PublicCacheOperation.CATEGORIES, configManager.isLocalMode().toString() + "|kg|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + "|" + decision.cacheNamespace,
                emptyList(), { it.isNotEmpty() }
            ) {
                val response = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT) native.kgPlaylistCategories() else api.getPlaylistTags()
                check(response.status == 1 && response.errorCode == 0)
                configManager.requireMusicApiRouteCurrent(ticket)
                response.data.sortedBy { it.sort.toIntOrNull() ?: Int.MAX_VALUE }
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(tags)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 歌单详情：/playlist/detail?ids=...（可逗号分隔多个） */
    suspend fun getPlaylistDetail(ids: List<String>, forceRefresh: Boolean = false, publicOnly: Boolean = false): Result<KgPlaylistDetailApiResponse> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST)) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        val normalized = ids.map { it.trim() }.filter { it.isNotEmpty() }
        if (normalized.isEmpty()) {
            return Result.failure(IllegalArgumentException("ids is empty"))
        }
        return try {
            val joinedIds = normalized.joinToString(",")
            val public = publicOnly || !cookieRepository.hasCookie()
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.PLAYLIST_DETAIL)
            val guard = { if (public) configManager.requireMusicApiRouteCurrent(ticket) }
            if (public) logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val resp = requestCache.load<KgPlaylistDetailApiResponse>(
                PublicCacheOperation.PLAYLIST_DETAIL, configManager.isLocalMode().toString() + "|kg|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + if (public) "|" + decision.cacheNamespace else "|legacy",
                listOf(joinedIds), { response -> response.status == 1 && response.errorCode == 0 &&
                    response.data.size == normalized.size && response.data.all { it.isPublic() } &&
                    response.data.map { it.globalCollectionId }.sorted() == normalized.sorted() },
                coalesce = false, forceRefresh = forceRefresh,
            ) {
                (if (public && decision.route == MusicApiRoute.DIRECT) native.kgPlaylistDetail(normalized)
                else if (public) api.getPlaylistDetail(ids = joinedIds, bypassCache = if (forceRefresh) "1" else null)
                else cookieFirst(
                    operationName = "kg playlist/detail",
                    cookieCall = { cookieRepository.getPlaylistDetail(joinedIds, forceRefresh) },
                    isValid = { it.status == 1 && it.errorCode == 0 },
                    anonymousCall = { api.getPlaylistDetail(ids = joinedIds, bypassCache = if (forceRefresh) "1" else null) },
                )).also { guard() }
            }
            guard()
            if (public) check(resp.data.size == normalized.size && resp.data.all { it.isPublic() } && resp.data.map { it.globalCollectionId }.sorted() == normalized.sorted()) { "歌单身份或公开性未确认" }
            if (resp.status != 1 || resp.errorCode != 0) {
                Result.failure(IllegalStateException("playlist/detail failed: status=${resp.status} error=${resp.errorCode}"))
            } else {
                Result.success(resp)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 分享链接解码后仍需校验服务端返回的精确身份，不能误开原作者的另一份歌单。 */
    suspend fun getPlaylistMetadata(id: String): Result<KgPlaylistDetailItem> = try {
        val response = getPlaylistDetail(listOf(id), forceRefresh = true).getOrThrow()
        val item = response.data.firstOrNull { it.globalCollectionId == id && it.name.isNotBlank() }
        if (item == null) Result.failure(IllegalStateException("歌单不存在或当前无法访问"))
        else Result.success(item)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    fun supportsPlaylistOffsetPaging(publicOnly: Boolean = false): Boolean {
        val public = publicOnly || !cookieRepository.hasCookie()
        if (!public) return false
        val ticket = configManager.musicApiRouteTicket()
        return MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.PLAYLIST_TRACKS).route == MusicApiRoute.DIRECT
    }

    /** 歌单全部歌曲：/playlist/track/all?id=... */
    suspend fun getPlaylistTrackAll(
        id: String,
        page: Int = 1,
        pagesize: Int = 30,
        forceRefresh: Boolean = false,
        publicOnly: Boolean = false,
        offsetOverride: Long? = null,
    ): Result<KgPlaylistTrackAllApiResponse> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST)) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        val pid = id.trim()
        if (pid.isEmpty()) return Result.failure(IllegalArgumentException("id is empty"))
        if (page <= 0 || pagesize <= 0) return Result.failure(IllegalArgumentException("Invalid playlist page"))
        val actualOffset = offsetOverride ?: (page - 1L) * pagesize
        if (actualOffset < 0L) return Result.failure(IllegalArgumentException("Invalid playlist offset"))
        fun isValid(response: KgPlaylistTrackAllApiResponse): Boolean =
            response.status == 1 && response.errorCode == 0 && response.data?.matchesOffset(actualOffset, pagesize) == true
        return try {
            val public = publicOnly || !cookieRepository.hasCookie()
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.PLAYLIST_TRACKS)
            val guard = { if (public) configManager.requireMusicApiRouteCurrent(ticket) }
            if (public) logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val directRoute = public && decision.route == MusicApiRoute.DIRECT
            if (directRoute) {
                val proofResp = getPlaylistDetail(
                    ids = listOf(pid),
                    forceRefresh = forceRefresh && actualOffset == 0L,
                    publicOnly = true,
                ).getOrThrow()
                val proofItem = proofResp.data.singleOrNull { it.globalCollectionId == pid && it.isPublic() }
                check(proofItem != null) { "歌单身份或公开性未确认" }
            }
            val resp = requestCache.load<KgPlaylistTrackAllApiResponse>(
                PublicCacheOperation.PLAYLIST_TRACKS, configManager.isLocalMode().toString() + "|kg|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + if (public) "|" + decision.cacheNamespace else "|legacy",
                listOf(pid, actualOffset, pagesize), { response ->
                    isValid(response) &&
                        !response.data?.tracks.isNullOrEmpty() &&
                        (actualOffset > 0L || response.data?.listInfo?.let { it.isPublic() && it.globalCollectionId == pid } == true)
                },
                coalesce = public, forceRefresh = forceRefresh,
            ) {
                (if (directRoute) native.kgPlaylistTracks(pid, page, pagesize, offsetOverride = actualOffset, skipProof = true)
                else if (public) api.getPlaylistTrackAll(id = pid, page = page, pagesize = pagesize, bypassCache = if (forceRefresh) "1" else null)
                else cookieFirst(
                    operationName = "kg playlist/track/all",
                    cookieCall = { cookieRepository.getPlaylistTrackAll(id = pid, page = page, pagesize = pagesize, forceRefresh = forceRefresh) },
                    isValid = ::isValid,
                    anonymousCall = { api.getPlaylistTrackAll(id = pid, page = page, pagesize = pagesize, bypassCache = if (forceRefresh) "1" else null) },
                )).also { guard() }
            }
            guard()
            if (!isValid(resp)) {
                Result.failure(IllegalStateException("playlist/track/all failed: status=${resp.status} error=${resp.errorCode}"))
            } else {
                Result.success(resp)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun TopPlaylistSpecialItem.toHomeRecommendPlaylist(): HomeRecommendPlaylist {
        val coverRaw = flexibleCover.ifBlank { imgUrl }.ifBlank { pic }
        val count = playCount.takeIf { it > 0 } ?: collectCount
        val title = specialName.ifBlank { show }
        val stableId = globalCollectionId.ifBlank {
            "pl_${title.hashCode()}_${count}_${flexibleCover.hashCode()}"
        }
        return HomeRecommendPlaylist(
            id = stableId,
            name = title,
            coverUrl = coverRaw,
            playCountLabel = formatKgPlayCount(count),
        )
    }

    private fun formatKgPlayCount(n: Long): String {
        if (n <= 0) return "—"
        return when {
            n >= 100_000_000 -> String.format(Locale.CHINA, "%.1f亿播放", n / 100_000_000.0)
            n >= 10_000 -> String.format(Locale.CHINA, "%.1f万播放", n / 10_000.0)
            else -> String.format(Locale.CHINA, "%d播放", n)
        }
    }

    suspend fun searchSong(
        keyword: String,
        page: Int = 1,
        pagesize: Int = 20,
        routeCacheSuffix: String = "legacy",
    ): Result<SearchSongResponse> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH))
            val data = requestCache.load<SearchSongResponse>(
                PublicCacheOperation.SONG_SEARCH, configManager.isLocalMode().toString() + "|kg|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + "|" + routeCacheSuffix,
                listOf(keyword, page, pagesize), { it.lists.isNotEmpty() }
            ) {
                cookieFirst(
                    operationName = "kg search",
                    cookieCall = { cookieRepository.searchSong(keyword, page, pagesize) },
                    anonymousCall = {
                        api.searchSong(keyword, page, pagesize).also { check(it.code == 0) }.data
                    },
                )
            }
            Result.success(data)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getKrmAudio(albumAudioId: String): Result<KgKrmAudioResponse> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH))
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.METADATA_AUX)
            logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val response = requestCache.load<KgKrmAudioResponse>(
                PublicCacheOperation.METADATA, configManager.isLocalMode().toString() + "|kg|krm|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + "|" + decision.cacheNamespace,
                listOf(albumAudioId), { it.status == 1 && it.errorCode == 0 && it.data?.any { row -> row.itemStatus == 1 && row.base?.albumAudioId == albumAudioId } == true }
            ) {
                (if (decision.route == MusicApiRoute.DIRECT) native.kgMixMetadata(albumAudioId) else api.getKrmAudio(albumAudioId = albumAudioId))
                    .also { configManager.requireMusicApiRouteCurrent(ticket) }
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(response)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getArtistDetail(authorId: String): Result<KgArtistDetailResponse> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH))
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.METADATA_AUX)
            logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val response = requestCache.load<KgArtistDetailResponse>(
                PublicCacheOperation.METADATA, configManager.isLocalMode().toString() + "|kg|artist|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + "|" + decision.cacheNamespace,
                listOf(authorId), { it.status == 1 && it.errorCode == 0 && it.data?.authorId == authorId }
            ) {
                (if (decision.route == MusicApiRoute.DIRECT) native.kgArtistMetadata(authorId) else api.getArtistDetail(id = authorId))
                    .also { configManager.requireMusicApiRouteCurrent(ticket) }
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(response)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchRawSongsForMetadata(
        keyword: String,
        pagesize: Int = 10,
    ): Result<SearchSongResponse> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH))
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.METADATA_AUX)
            logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val data = if (decision.route == MusicApiRoute.DIRECT) native.searchKg(keyword, 1, pagesize, decision.cacheNamespace)
                else api.searchSong(keyword = keyword, page = 1, pagesize = pagesize, type = "song").data
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(data)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchPlaylist(
        keyword: String,
        page: Int = 1,
        pagesize: Int = 20,
    ): Result<SearchPlaylistResponse> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST)) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        return try {
            val ticket = configManager.musicApiRouteTicket()
            val decision = cn.partialy.pm.network.config.MusicApiRoutePolicy.decide(ticket, "kg", cn.partialy.pm.network.config.MusicApiOperation.PLAYLIST_SEARCH)
            cn.partialy.pm.network.config.logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val result = requestCache.load<SearchPlaylistResponse>(
                PublicCacheOperation.PLAYLIST_SEARCH, configManager.isLocalMode().toString() + "|kg|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + "|" + decision.cacheNamespace,
                listOf(keyword, page, pagesize), { it.lists.isNotEmpty() }
            ) {
                val data = if (decision.route == cn.partialy.pm.network.config.MusicApiRoute.DIRECT) native.searchKgPlaylists(keyword, page, pagesize) else api.searchPlaylist(
                    keyword = keyword, page = page, pagesize = pagesize, type = "special",
                ).also { check(it.code == 0) }.data
                configManager.requireMusicApiRouteCurrent(ticket)
                val mapped = data.lists.map { item ->
                    val cover = item.img
                    val includeName = item.contain.substringBefore("、")
                        .substringBefore("/")
                        .trim()
                    val id = when {
                        item.gid.isNotBlank() -> item.gid
                        item.specialId > 0 -> "collection_${item.specialId}"
                        else -> ""
                    }
                    SearchPlaylistInfo(
                        id = id,
                        name = item.specialName,
                        coverUrl = cover,
                        songCount = item.songCount,
                        includeSongName = includeName,
                        playCount = parsePlayCount(item.totalPlayCount, item.playCount),
                        source = SongType.KG,
                    )
                }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
                SearchPlaylistResponse(
                        lists = mapped,
                        page = data.page,
                        pagesize = data.pagesize,
                        total = data.total,
                )
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parsePlayCount(primary: String, fallback: String): Long {
        val p = primary.trim().toLongOrNull()
        if (p != null && p > 0L) return p
        val f = fallback.trim().toLongOrNull()
        return if (f != null && f > 0L) f else 0L
    }

    suspend fun getBestLyric(hash: String): Result<RawLyric> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.LYRICS))
            Result.success(requestCache.load<RawLyric>(
                PublicCacheOperation.LYRICS, "kg|hash|getBestLyric" + "|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl,
                listOf(hash), { it.text.isNotBlank() }
            ) {
                val response = cookieFirst(
                    operationName = "kg search/lyric",
                    cookieCall = { cookieRepository.searchLyric(hash) },
                    isValid = { it.candidates.isNotEmpty() },
                    anonymousCall = { api.searchLyric(hash) },
                )
                val candidate = response.candidates.firstOrNull()
                    ?: throw IllegalStateException("search/lyric: no candidates")
                requestBestLyric(candidate.id, candidate.accesskey).getOrThrow()
            })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getLyricVariants(hash: String): Result<LyricVariants> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.LYRICS))
            Result.success(requestCache.load<LyricVariants>(
                PublicCacheOperation.LYRICS, "kg|hash|getLyricVariants" + "|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl,
                listOf(hash), { it.word != null || it.line != null }
            ) {
                val response = cookieFirst(
                    operationName = "kg search/lyric",
                    cookieCall = { cookieRepository.searchLyric(hash) },
                    isValid = { it.candidates.isNotEmpty() },
                    anonymousCall = { api.searchLyric(hash) },
                )
                val c = response.candidates.firstOrNull()
                    ?: throw IllegalStateException("search/lyric: no candidates")
                requestLyricVariants(c.id, c.accesskey).getOrThrow()
            })
        }catch (e:Exception){
            Result.failure(e)
        }
    }

    suspend fun getLyric(hash: String):Result<String> =
        getBestLyric(hash).map { it.text }

    private suspend fun requestBestLyric(id: String, accesskey: String): Result<RawLyric> {
        val krc = requestLyric(id, accesskey, LyricFormat.KRC, "krc", "network_kg_krc")
        if (krc != null && LyricParser.parseContent(krc).hasWordTiming) return Result.success(krc)

        val lrc = requestLyric(id, accesskey, LyricFormat.LRC, "lrc", "network_kg_lrc")
        if (lrc != null && LyricParser.parseContent(lrc).hasLyrics) {
            // 若 KRC 含 [language:...] 翻译/音译但无逐字时间轴，保留副歌词供 LRC 对齐
            val krcParsed = krc?.let(LyricParser::parseContent)
            if (krcParsed != null && krcParsed.hasSecondaryLyric) {
                return Result.success(
                    lrc.copy(
                        translatedText = krcParsed.lines.joinToString("\n") { line ->
                            "[%02d:%02d.%03d]%s".format(
                                line.startTime / 60_000L,
                                (line.startTime % 60_000L) / 1000L,
                                line.startTime % 1000L,
                                line.translatedText.orEmpty(),
                            )
                        }.takeIf { krcParsed.hasTranslation },
                        romanText = krcParsed.lines.joinToString("\n") { line ->
                            "[%02d:%02d.%03d]%s".format(
                                line.startTime / 60_000L,
                                (line.startTime % 60_000L) / 1000L,
                                line.startTime % 1000L,
                                line.romanText.orEmpty(),
                            )
                        }.takeIf { krcParsed.hasRomanization },
                    ),
                )
            }
            return Result.success(lrc)
        }
        return Result.success(RawLyric("", LyricFormat.NONE, "network_kg_empty"))
    }

    private suspend fun requestLyricVariants(id: String, accesskey: String): Result<LyricVariants> {
        val krc = requestLyric(id, accesskey, LyricFormat.KRC, "krc", "network_kg_krc")
        val lrc = requestLyric(id, accesskey, LyricFormat.LRC, "lrc", "network_kg_lrc")
        return Result.success(
            LyricVariants(
                word = krc?.takeIf { LyricParser.parseContent(it).hasWordTiming },
                line = lrc?.takeIf { LyricParser.parseContent(it).hasLyrics },
            ),
        )
    }

    private suspend fun requestLyric(
        id: String,
        accesskey: String,
        format: LyricFormat,
        fmt: String,
        source: String,
    ): RawLyric? {
        return runCatching {
            val lyric = cookieFirst(
                operationName = "kg lyric",
                cookieCall = { cookieRepository.getLyric(id = id, accesskey = accesskey, fmt = fmt, decode = true) },
                anonymousCall = {
                    api.getLyric(
                        id = id,
                        accesskey = accesskey,
                        fmt = fmt,
                        decode = true,
                    )
                },
            )
            lyric.decodeContent.orEmpty().trim()
                .takeIf { it.isNotBlank() }
                ?.let { RawLyric(it, format, source) }
        }.getOrNull()
    }

    suspend fun getHotSongs(): Result<HotSearchResponse> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH))
            val ticket = configManager.musicApiRouteTicket()
            val operation = cn.partialy.pm.network.config.MusicApiOperation.HOT_SEARCH
            val route = cn.partialy.pm.network.config.MusicApiRoutePolicy.route(ticket, "kg", operation)
            cn.partialy.pm.network.config.logMusicApiRoute(ticket, "kg", operation, route)
            val proxy = route == cn.partialy.pm.network.config.MusicApiRoute.PROXY
            val namespace = if (proxy) "kg|proxy-v2|hot-search|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl
                else "kg|native-v1|hot-search"
            val data = requestCache.load<HotSearchResponse>(
                PublicCacheOperation.HOT_SEARCH, namespace + "|" + ticket.cacheSuffix,
                emptyList(), { it.list.any { group -> group.keywords.isNotEmpty() } }
            ) {
                val result = if (proxy) cookieFirst(operationName = "kg search/hot", cookieCall = { cookieRepository.getHotSongs() },
                    anonymousCall = { api.getHotSongs().also { check(it.code == 0) }.data })
                    else native.hotSearchKg()
                configManager.requireMusicApiRouteCurrent(ticket)
                result
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getNewSongs(): Result<List<NewSongInfo>> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY))
            val ticket = configManager.musicApiRouteTicket()
            val decision = MusicApiRoutePolicy.decide(ticket, "kg", MusicApiOperation.HOME)
            logMusicApiRoute(ticket, "kg", decision.operation, decision.route)
            val data = requestCache.load<List<NewSongInfo>>(
                PublicCacheOperation.NEW_SONGS, configManager.isLocalMode().toString() + "|kg|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl + "|" + decision.cacheNamespace,
                emptyList(), { it.isNotEmpty() }
            ) {
                (if (decision.route == MusicApiRoute.DIRECT) native.kgPublicNewSongs() else api.getNewSongs().also { check(it.code == 0) }.data)
                    .also { configManager.requireMusicApiRouteCurrent(ticket) }
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(data)

        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getLinkKeyword(keywords: String): Result<List<String>> {
        return try {
            check(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH))
            val keyword = keywords.trim()
            if (keyword.isEmpty()) return Result.success(emptyList())
            val ticket = configManager.musicApiRouteTicket()
            val route = cn.partialy.pm.network.config.MusicApiRoutePolicy.route(ticket, "kg", cn.partialy.pm.network.config.MusicApiOperation.SUGGEST)
            cn.partialy.pm.network.config.logMusicApiRoute(ticket, "kg", cn.partialy.pm.network.config.MusicApiOperation.SUGGEST, route)
            val proxy = route == cn.partialy.pm.network.config.MusicApiRoute.PROXY
            val namespace = if (proxy) "kg|proxy-v2|suggest|" + configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl
                else "kg|native-v1|suggest"
            val labels = requestCache.load<List<String>>(
                PublicCacheOperation.SUGGEST, namespace + "|" + ticket.cacheSuffix,
                listOf(keyword), { it.isNotEmpty() }
            ) {
                val result = if (proxy) api.getLinkKeyword(keyword).keywords() else native.suggestKg(keyword)
                configManager.requireMusicApiRouteCurrent(ticket)
                result
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            Result.success(labels)
        } catch (e: CancellationException) {
            throw e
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

internal fun extractDfidFromRegisterDev(resp: JsonObject?): String? {
    val data = resp?.get("data") ?: return null
    if (!data.isJsonObject) return null
    val dfidElement = data.asJsonObject.get("dfid") ?: return null
    if (!dfidElement.isJsonPrimitive) return null
    return dfidElement.asString?.trim()?.takeIf { it.isNotEmpty() }
}
