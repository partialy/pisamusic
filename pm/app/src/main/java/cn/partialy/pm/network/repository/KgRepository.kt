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
import cn.partialy.pm.network.cache.Cache
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.ConfigManager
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
    private val dfidHolder: DfidHolder,
    private val cookieRepository: KugouCookieRepository,
) {
    data class TopPlaylistPageResult(
        val list: List<HomeRecommendPlaylist>,
        val hasNext: Boolean,
        val total: Int,
    )

    private val cache = Cache(timeout = 60 * 2000) // 2分钟缓存
    private val dfidMutex = Mutex()
    private val startupDfidAttempted = AtomicBoolean(false)

    /**
     * 仅在每次 App 启动时尝试获取一次 `dfid`：
     * - 本地已持久化则直接跳过，永久复用；
     * - 未获取到则仅记录日志，不阻塞业务请求，待下次启动再尝试。
     */
    suspend fun fetchDfidOnStartup() {
        if (!dfidHolder.dfid.isNullOrBlank()) return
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
            val data = cookieFirst(
                operationName = "kg everyday/recommend",
                cookieCall = { cookieRepository.getRecommendSongs() },
                anonymousCall = { api.getRecommendSongs().data },
            )
            Result.success(data)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getTopCardSongs(cardId: Int): Result<TopCardData> {
        return try {
            val response = cookieFirst(
                operationName = "kg top/card",
                cookieCall = { cookieRepository.getTopCard(cardId) },
                isValid = { it.errorCode == 0 && it.status == 1 && it.data != null },
                anonymousCall = { api.getTopCard(cardId = cardId) },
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
    suspend fun getRecommendPlaylists(): Result<List<HomeRecommendPlaylist>> {
        return getRecommendPlaylists(categoryId = 0, page = 1, pagesize = null)
    }

    suspend fun getRecommendPlaylists(
        categoryId: Int = 0,
        page: Int = 1,
        pagesize: Int? = null,
    ): Result<List<HomeRecommendPlaylist>> {
        return try {
            val response = cookieFirst(
                operationName = "kg top/playlist",
                cookieCall = {
                    cookieRepository.getTopPlaylists(
                        categoryId = categoryId,
                        withsong = 0,
                        page = page,
                        pagesize = pagesize,
                    )
                },
                isValid = { it.errorCode == 0 && it.status == 1 && it.data != null },
                anonymousCall = {
                    api.getTopPlaylists(
                        categoryId = categoryId,
                        withsong = 0,
                        page = page,
                        pagesize = pagesize,
                    )
                },
            )
            if (response.errorCode != 0 || response.status != 1 || response.data == null) {
                return Result.failure(
                    IllegalStateException("歌单推荐失败: status=${response.status} error=${response.errorCode}"),
                )
            }
            val raw = response.data.specialList.orEmpty()
                .map { it.toHomeRecommendPlaylist() }
                .filter { it.name.isNotBlank() }
            Result.success(raw)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getRecommendPlaylistsPage(
        categoryId: Int = 0,
        page: Int = 1,
    ): Result<TopPlaylistPageResult> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST) || (categoryId != 0 && !MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORY))) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        return try {
            val response = cookieFirst(
                operationName = "kg top/playlist page",
                cookieCall = {
                    cookieRepository.getTopPlaylists(
                        categoryId = categoryId,
                        withsong = 0,
                        page = page,
                        pagesize = null,
                    )
                },
                isValid = { it.errorCode == 0 && it.status == 1 && it.data != null },
                anonymousCall = {
                    api.getTopPlaylists(
                        categoryId = categoryId,
                        withsong = 0,
                        page = page,
                        pagesize = null,
                    )
                },
            )
            val data = response.data
            if (response.errorCode != 0 || response.status != 1 || data == null) {
                return Result.failure(
                    IllegalStateException("歌单推荐失败: status=${response.status} error=${response.errorCode}"),
                )
            }
            val list = data.specialList.orEmpty()
                .map { it.toHomeRecommendPlaylist() }
                .filter { it.name.isNotBlank() }
            Result.success(
                TopPlaylistPageResult(
                    list = list,
                    hasNext = data.hasNext == 1,
                    total = data.total,
                ),
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPlaylistTags(): Result<List<KgPlaylistTagParent>> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORIES) || !MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORY)) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        return try {
            val response = cookieFirst(
                operationName = "kg playlist/tags",
                cookieCall = { cookieRepository.getPlaylistTags() },
                isValid = { it.status == 1 && it.errorCode == 0 },
                anonymousCall = { api.getPlaylistTags() },
            )
            if (response.status != 1 || response.errorCode != 0) {
                Result.failure(
                    IllegalStateException("歌单分类失败: status=${response.status} error=${response.errorCode}"),
                )
            } else {
                Result.success(
                    response.data.sortedBy { it.sort.toIntOrNull() ?: Int.MAX_VALUE },
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 歌单详情：/playlist/detail?ids=...（可逗号分隔多个） */
    suspend fun getPlaylistDetail(ids: List<String>): Result<KgPlaylistDetailApiResponse> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST)) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        val normalized = ids.map { it.trim() }.filter { it.isNotEmpty() }
        if (normalized.isEmpty()) {
            return Result.failure(IllegalArgumentException("ids is empty"))
        }
        return try {
            val joinedIds = normalized.joinToString(",")
            val resp = cookieFirst(
                operationName = "kg playlist/detail",
                cookieCall = { cookieRepository.getPlaylistDetail(joinedIds) },
                isValid = { it.status == 1 && it.errorCode == 0 },
                anonymousCall = { api.getPlaylistDetail(ids = joinedIds) },
            )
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
        val response = getPlaylistDetail(listOf(id)).getOrThrow()
        val item = response.data.firstOrNull { it.globalCollectionId == id && it.name.isNotBlank() }
        if (item == null) Result.failure(IllegalStateException("歌单不存在或当前无法访问"))
        else Result.success(item)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    /** 歌单全部歌曲：/playlist/track/all?id=... */
    suspend fun getPlaylistTrackAll(
        id: String,
        page: Int = 1,
        pagesize: Int = 30,
    ): Result<KgPlaylistTrackAllApiResponse> {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST)) {
            return Result.failure(IllegalStateException("酷狗歌单已停用"))
        }
        val pid = id.trim()
        if (pid.isEmpty()) return Result.failure(IllegalArgumentException("id is empty"))
        if (page <= 0 || pagesize <= 0) return Result.failure(IllegalArgumentException("Invalid playlist page"))
        fun isValid(response: KgPlaylistTrackAllApiResponse): Boolean =
            response.status == 1 && response.errorCode == 0 && response.data?.matchesPage(page, pagesize) == true
        return try {
            val resp = cookieFirst(
                operationName = "kg playlist/track/all",
                cookieCall = { cookieRepository.getPlaylistTrackAll(id = pid, page = page, pagesize = pagesize) },
                isValid = ::isValid,
                anonymousCall = { api.getPlaylistTrackAll(id = pid, page = page, pagesize = pagesize) },
            )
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
        pagesize: Int = 20
    ): Result<SearchSongResponse> {
        return try {
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl}|searchSong_${keyword}_${page}_${pagesize}"
            val logger = PmLoggerRuntime.getOrNull()
            cache.get<SearchSongResponse>(cacheKey)?.let {
                logger?.info(
                    category = LogCategory.SEARCH,
                    eventName = "cache_hit",
                    message = "KG search cache hit",
                    fields = mapOf("page" to page, "pagesize" to pagesize, "result_count" to it.lists.size),
                    source = "KG",
                )
                return Result.success(it)
            }
            logger?.info(
                category = LogCategory.SEARCH,
                eventName = "cache_miss",
                message = "KG search cache miss",
                fields = mapOf("page" to page, "pagesize" to pagesize),
                source = "KG",
            )

            val data = cookieFirst(
                operationName = "kg search",
                cookieCall = { cookieRepository.searchSong(keyword, page, pagesize) },
                anonymousCall = {
                    api.searchSong(keyword, page, pagesize).data
                },
            )
            cache.set(cacheKey, data)
            Result.success(data)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getKrmAudio(albumAudioId: String): Result<KgKrmAudioResponse> {
        return try {
            val response = api.getKrmAudio(albumAudioId = albumAudioId)
            Result.success(response)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getArtistDetail(authorId: String): Result<KgArtistDetailResponse> {
        return try {
            val response = api.getArtistDetail(id = authorId)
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
            val resp = api.searchSong(
                keyword = keyword,
                page = 1,
                pagesize = pagesize,
                type = "song",
            )
            Result.success(resp.data)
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
            val data = cookieFirst(
                operationName = "kg search special",
                cookieCall = { cookieRepository.searchPlaylist(keyword, page, pagesize, type = "special") },
                anonymousCall = {
                    api.searchPlaylist(
                        keyword = keyword,
                        page = page,
                        pagesize = pagesize,
                        type = "special",
                    ).data
                },
            )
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
            Result.success(
                SearchPlaylistResponse(
                    lists = mapped,
                    page = data.page,
                    pagesize = data.pagesize,
                    total = data.total,
                ),
            )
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
            val response = cookieFirst(
                operationName = "kg search/lyric",
                cookieCall = { cookieRepository.searchLyric(hash) },
                isValid = { it.candidates.isNotEmpty() },
                anonymousCall = { api.searchLyric(hash) },
            )
            val candidate = response.candidates.firstOrNull()
                ?: return Result.failure(IllegalStateException("search/lyric: no candidates"))
            requestBestLyric(candidate.id, candidate.accesskey)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getLyricVariants(hash: String): Result<LyricVariants> {
        return try {
            val response = cookieFirst(
                operationName = "kg search/lyric",
                cookieCall = { cookieRepository.searchLyric(hash) },
                isValid = { it.candidates.isNotEmpty() },
                anonymousCall = { api.searchLyric(hash) },
            )
            val c = response.candidates.firstOrNull()
                ?: return Result.failure(IllegalStateException("search/lyric: no candidates"))
            requestLyricVariants(c.id, c.accesskey)
        }catch (e:Exception){
            Result.failure(e)
        }
    }

    suspend fun getLyric(hash: String):Result<String> =
        getBestLyric(hash).map { it.text }

    suspend fun getLyricByKeywords(keywords: String): Result<String> {
        return getBestLyricByKeywords(keywords).map { it.text }
    }

    suspend fun getBestLyricByKeywords(keywords: String): Result<RawLyric> {
        val kw = keywords.trim()
        if (kw.isEmpty()) return Result.success(RawLyric("", LyricFormat.NONE, "network_kg_empty"))
        return try {
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl}|kg_lyric_kw_$kw"
            cache.get<RawLyric>(cacheKey)?.let { return Result.success(it) }
            val response = cookieFirst(
                operationName = "kg search/lyric keywords",
                cookieCall = { cookieRepository.searchLyricByKeywords(kw) },
                anonymousCall = { api.searchLyricByKeywords(kw) },
            )
            val candidate = response.candidates.firstOrNull()
                ?: return Result.success(RawLyric("", LyricFormat.NONE, "network_kg_empty"))
            val result = requestBestLyric(candidate.id, candidate.accesskey).getOrThrow()
            if (result.text.isNotEmpty()) cache.set(cacheKey, result)
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getLyricVariantsByKeywords(keywords: String): Result<LyricVariants> {
        val kw = keywords.trim()
        if (kw.isEmpty()) return Result.success(LyricVariants())
        return try {
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl}|kg_lyric_variants_kw_$kw"
            cache.get<LyricVariants>(cacheKey)?.let { return Result.success(it) }
            val response = cookieFirst(
                operationName = "kg search/lyric keywords",
                cookieCall = { cookieRepository.searchLyricByKeywords(kw) },
                anonymousCall = { api.searchLyricByKeywords(kw) },
            )
            val c = response.candidates.firstOrNull()
                ?: return Result.success(LyricVariants())
            val result = requestLyricVariants(c.id, c.accesskey).getOrThrow()
            if (result.word != null || result.line != null) cache.set(cacheKey, result)
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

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
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl}|hotSongs"
            cache.get<HotSearchResponse>(cacheKey)?.let {
                return Result.success(it)
            }
            val data = cookieFirst(
                operationName = "kg search/hot",
                cookieCall = { cookieRepository.getHotSongs() },
                anonymousCall = { api.getHotSongs().data },
            )
            cache.set(cacheKey, data)
            Result.success(data)

        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getNewSongs(): Result<List<NewSongInfo>> {
        return try {
            val cacheKey = "${configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl}|newSongs"
            cache.get<List<NewSongInfo>>(cacheKey)?.let {
                return Result.success(it)
            }

            val data = cookieFirst(
                operationName = "kg top/song",
                cookieCall = { cookieRepository.getNewSongs() },
                isValid = { it.isNotEmpty() },
                anonymousCall = { api.getNewSongs().data },
            )
            if (data.isNotEmpty()) {
                cache.set(cacheKey, data)
            }
            Result.success(data)

        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getLinkKeyword(keywords: String): Result<List<String>> {
        return try {
            Result.success(api.getLinkKeyword(keywords).keywords())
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
