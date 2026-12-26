package cn.partialy.pm.network.fm

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.CookieSessionHttp
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.MusicSessionSnapshot
import cn.partialy.pm.network.cookie.QqMusicSessionStore
import cn.partialy.pm.network.cookie.ThirdPartyCookiePolicy
import cn.partialy.pm.network.kg.DfidHolder
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.qq.QqTrackMapper
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val FM_REQUEST_FAILED_MESSAGE: String = "请求失败，请登录对应三方账号。"

internal class FmRequestException(
    userMessage: String = FM_REQUEST_FAILED_MESSAGE,
    val debugDetail: String? = null,
    cause: Throwable? = null,
) : IllegalStateException(userMessage, cause)

/** 取歌接口读取账号已设置的风格，先设置并校验响应标签再返回播放队列。 */
internal fun requestWyDailyStylePage(
    tag: WyDailyStyleTag,
    request: (path: String, params: Map<String, String?>) -> JsonObject,
): FmSongPage? {
    request("recommend/category/set", mapOf("category" to tag.categoryId.toString(), "tags" to tag.tagId.toString()))
    val json = request("recommend/category/songs", emptyMap())
    if (!matchesWyDailyStyleTag(json, tag)) return null
    return FmSongPage(songs = parseWyFmSongs(json), hasMore = false)
}

/** FM 公共目录缓存契约：生产走统一 [RequestCacheManager]（24h），单测可注入假实现。 */
internal interface FmCatalogCache {
    suspend fun loadKgCatalog(
        namespace: String,
        forceRefresh: Boolean,
        loader: suspend () -> KgFmCatalog,
    ): KgFmCatalog

    suspend fun loadWyStyleDimensions(
        namespace: String,
        forceRefresh: Boolean,
        loader: suspend () -> List<WyDailyStyleDimension>,
    ): List<WyDailyStyleDimension>
}

private class RequestCacheManagerFmCatalogCache(
    private val requestCacheManager: RequestCacheManager,
) : FmCatalogCache {
    override suspend fun loadKgCatalog(
        namespace: String,
        forceRefresh: Boolean,
        loader: suspend () -> KgFmCatalog,
    ): KgFmCatalog = requestCacheManager.load(
        operation = PublicCacheOperation.FM_CATALOG,
        namespace = namespace,
        params = listOf("kg_fm_catalog_v2"),
        valid = { it.scenes.isNotEmpty() && (it.recommended.isNotEmpty() || it.categories.isNotEmpty()) },
        forceRefresh = forceRefresh,
        loader = loader,
    )

    override suspend fun loadWyStyleDimensions(
        namespace: String,
        forceRefresh: Boolean,
        loader: suspend () -> List<WyDailyStyleDimension>,
    ): List<WyDailyStyleDimension> = requestCacheManager.load(
        operation = PublicCacheOperation.FM_CATALOG,
        namespace = namespace,
        params = listOf("wy_daily_style_configs_v1"),
        valid = { it.isNotEmpty() },
        forceRefresh = forceRefresh,
        loader = loader,
    )
}

internal interface FmFeedDataSource {
    fun isLocalMode(): Boolean
    fun canUseSource(source: FmSource): Boolean
    fun kgBaseUrl(): String = ""
    fun wyBaseUrl(): String = ""
    suspend fun fetchKgCatalog(): Result<KgFmCatalog>
    suspend fun fetchKgSceneSongs(scene: KgConceptScene, pageSize: Int): Result<FmSongPage>
    suspend fun fetchKgStationSongs(station: KgFmStation, offset: Int, size: Int): Result<FmSongPage>
    suspend fun fetchWyMoodSongs(mood: WyFmMood): Result<FmSongPage>
    suspend fun fetchWySceneSongs(scene: WyFmScene): Result<FmSongPage>
    suspend fun fetchWySportBpmSongs(bpm: Int): Result<FmSongPage>
    suspend fun fetchWyDailyStyleConfigs(): Result<List<WyDailyStyleDimension>>
    suspend fun fetchWyDailyStyleSongs(tag: WyDailyStyleTag): Result<FmSongPage>
    suspend fun fetchQqGuessSeeds(): Result<List<SongInfo>>
    suspend fun fetchQqSimilarBundle(seedSong: SongInfo): Result<QqSimilarBundle>
}

private class DefaultFmFeedDataSource(
    private val cookieManager: MusicCookieManager,
    private val dfidHolder: DfidHolder,
    private val qqSessionStore: QqMusicSessionStore,
    private val qqApiService: QqApiService,
    private val configManager: ConfigManager,
) : FmFeedDataSource {
    private val kgHttp = CookieSessionHttp(MusicCookieManager.SOURCE_KG, cookieManager, dfidHolder)
    private val wyHttp = CookieSessionHttp(MusicCookieManager.SOURCE_WY, cookieManager)
    private val wyDailyStyleMutex = Mutex()
    private val gson = Gson()

    override fun isLocalMode(): Boolean = configManager.isLocalMode()

    override fun canUseSource(source: FmSource): Boolean =
        !configManager.isLocalMode() && MusicSourceRuntime.can(source.songType, MusicCapability.PLAY)

    override fun kgBaseUrl(): String = configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl

    override fun wyBaseUrl(): String = configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl

    override suspend fun fetchKgCatalog(): Result<KgFmCatalog> = runFmRequest(FmSource.K, "fm/catalog") {
        coroutineScope {
            val scenesDeferred = async {
                runCatching { parseKgConceptScenes(requestKgJson("ai/free/scene", noCache = false)) }
                    .getOrDefault(KgConceptScene.FALLBACK_SCENES)
            }
            val recDeferred = async {
                runCatching { parseKgFmRecommend(requestKgJson("fm/recommend", noCache = false)) }
                    .getOrDefault(emptyList())
            }
            val classesDeferred = async {
                runCatching { parseKgFmClasses(requestKgJson("fm/class", noCache = false)) }
                    .getOrDefault(emptyList())
            }
            KgFmCatalog(
                scenes = scenesDeferred.await().ifEmpty { KgConceptScene.FALLBACK_SCENES },
                recommended = recDeferred.await(),
                categories = classesDeferred.await(),
            )
        }
    }

    override suspend fun fetchKgSceneSongs(scene: KgConceptScene, pageSize: Int): Result<FmSongPage> {
        val now = System.currentTimeMillis()
        val path = if (scene.tagId < 0) "personal/fm" else "ai/free/scene/song"
        return runFmRequest(FmSource.K, path) {
            val songs = when (scene.tagId) {
                -1 -> parseKgPersonalFmSongs(
                    requestKgJson(
                        path = "personal/fm",
                        params = mapOf(
                            "action" to "login",
                            "platform" to "android",
                            "mode" to "normal",
                            "remain_songcnt" to "0",
                            "timestamp" to now.toString(),
                        ),
                        noCache = true,
                    ),
                )
                -2 -> parseKgPersonalFmSongs(
                    requestKgJson(
                        path = "personal/fm",
                        params = mapOf(
                            "action" to "login",
                            "platform" to "android",
                            "mode" to "small",
                            "remain_songcnt" to "0",
                            "timestamp" to now.toString(),
                        ),
                        noCache = true,
                    ),
                )
                else -> parseKgConceptSceneSongs(
                    requestKgJson(
                        path = "ai/free/scene/song",
                        params = mapOf(
                            "tagid" to scene.tagId.toString(),
                            "pagesize" to pageSize.toString(),
                            "timestamp" to now.toString(),
                        ),
                        noCache = true,
                    ),
                )
            }
            FmSongPage(songs = songs, nextOffset = null, hasMore = songs.isNotEmpty())
        }
    }

    override suspend fun fetchKgStationSongs(station: KgFmStation, offset: Int, size: Int): Result<FmSongPage> =
        runFmRequest(FmSource.K, "fm/songs") {
            val rawBatch = parseKgFmStationSongsRaw(
                requestKgJson(
                    path = "fm/songs",
                    params = mapOf(
                        "fmid" to station.fmId,
                        "fmtype" to station.fmType.toString(),
                        "fmoffset" to offset.toString(),
                        "fmsize" to size.toString(),
                    ),
                    noCache = true,
                ),
            )
            val ids = rawBatch.songs.mapNotNull { it.albumAudioId.takeIf(String::isNotBlank) }.distinct()
            val krmItems = if (ids.isNotEmpty()) {
                runCatching {
                    val json = requestKgJson(
                        path = "krm/audio",
                        params = mapOf(
                            "album_audio_id" to ids.joinToString(","),
                            "fields" to KRM_FM_FIELDS,
                        ),
                        noCache = false,
                    )
                    gson.fromJson(json, KgKrmAudioResponse::class.java)?.data.orEmpty()
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val merged = mergeKgFmStationSongsWithKrm(rawBatch.songs, krmItems)
            FmSongPage(
                songs = merged,
                nextOffset = rawBatch.nextOffset,
                hasMore = rawBatch.songs.isNotEmpty() && rawBatch.nextOffset != null && rawBatch.nextOffset > offset,
            )
        }

    override suspend fun fetchWyMoodSongs(mood: WyFmMood): Result<FmSongPage> =
        runFmRequest(FmSource.Y, "personal/fm/mode") {
            val json = requestWyJson(
                path = "personal/fm/mode",
                params = mapOf(
                    "mode" to mood.wireMode,
                    "limit" to "10",
                    "timestamp" to System.currentTimeMillis().toString(),
                ),
                noCache = true,
            )
            val songs = parseWyFmSongs(json)
            FmSongPage(songs = songs, hasMore = songs.isNotEmpty())
        }

    override suspend fun fetchWySceneSongs(scene: WyFmScene): Result<FmSongPage> =
        runFmRequest(FmSource.Y, "personal/fm/mode") {
            val json = requestWyJson(
                path = "personal/fm/mode",
                params = mapOf(
                    "mode" to WY_SCENE_MODE,
                    "submode" to scene.submode,
                    "limit" to "10",
                    "timestamp" to System.currentTimeMillis().toString(),
                ),
                noCache = true,
            )
            val songs = parseWyFmSongs(json)
            FmSongPage(songs = songs, hasMore = songs.isNotEmpty())
        }

    override suspend fun fetchWySportBpmSongs(bpm: Int): Result<FmSongPage> =
        runFmRequest(FmSource.Y, "radio/sport/get") {
            val safeBpm = bpm.coerceIn(100, 180)
            val json = requestWyJson(
                path = "radio/sport/get",
                params = mapOf(
                    "bpm" to safeBpm.toString(),
                    "timestamp" to System.currentTimeMillis().toString(),
                ),
                noCache = true,
            )
            val songs = parseWyFmSongs(json)
            FmSongPage(songs = songs, hasMore = songs.isNotEmpty())
        }

    override suspend fun fetchWyDailyStyleConfigs(): Result<List<WyDailyStyleDimension>> =
        runFmRequest(FmSource.Y, "recommend/category/configs") {
            val json = requestWyJson(path = "recommend/category/configs", noCache = true)
            parseWyDailyStyleConfigs(json)
        }

    override suspend fun fetchWyDailyStyleSongs(tag: WyDailyStyleTag): Result<FmSongPage> {
        val session = cookieManager.snapshot(MusicCookieManager.SOURCE_WY)
        return runFmRequest(FmSource.Y, "recommend/category/songs") {
            if (!ThirdPartyCookiePolicy.hasValidSessionCredentials(session.source, session.cookie)) {
                throw FmRequestException(FM_REQUEST_FAILED_MESSAGE, "WY daily style requires login")
            }
            // 先更新网易账号的每日风格偏好，再使用同一登录会话取歌，避免连续点击串风格。
            wyDailyStyleMutex.withLock {
                requestWyDailyStylePage(tag) { path, params ->
                    requestWyJson(
                        path = path,
                        params = ThirdPartyCookiePolicy.withTimestamp(params),
                        noCache = true,
                        session = session,
                    )
                } ?: run {
                    val detail = "WY daily style mismatch category=${tag.categoryId} tag=${tag.tagId}"
                    logFmRequestError(FmSource.Y, "recommend/category/songs", true, null, null, detail)
                    throw FmRequestException("每日风格尚未生效，请重试。", detail)
                }
            }
        }
    }

    override suspend fun fetchQqGuessSeeds(): Result<List<SongInfo>> =
        runFmRequest(FmSource.Q, "qq/recommend/get_guess_recommend") {
            val runtime = configManager.getRuntimeBootstrapState()
            val credential = currentQqCredential()
            val data = qqApiService.getGuessRecommend(runtime, credential = credential)
                .checkedData("QQ 猜你喜欢响应无效")
            data.songs.orEmpty().mapNotNull { QqTrackMapper.toSearchTrackRow(it)?.toSongInfo() }
        }

    override suspend fun fetchQqSimilarBundle(seedSong: SongInfo): Result<QqSimilarBundle> =
        runFmRequest(FmSource.Q, "qq/song/similar") {
            val runtime = configManager.getRuntimeBootstrapState()
            val credential = currentQqCredential()
            val songId = seedSong.musicServiceExtra?.get("song_id")?.takeIf(String::isNotBlank)
                ?: seedSong.id
            val data = qqApiService.getSimilarSongs(runtime, songId = songId, credential = credential)
                .checkedData("QQ 相似歌曲响应无效")
            parseQqSimilarBundle(seedSong, data)
        }

    private fun currentQqCredential(): String? =
        qqSessionStore.read()?.cookie?.trim()?.takeIf { it.isNotEmpty() }

    private fun hasCookieFor(source: FmSource): Boolean = when (source) {
        FmSource.K -> ThirdPartyCookiePolicy.extractValidKgCredentials(
            cookieManager.getCookie(MusicCookieManager.SOURCE_KG).cookie,
        ) != null
        FmSource.Y -> ThirdPartyCookiePolicy.extractValidWyMusicU(
            cookieManager.getCookie(MusicCookieManager.SOURCE_WY).cookie,
        ) != null
        FmSource.Q -> currentQqCredential() != null
    }

    private fun requestKgJson(
        path: String,
        params: Map<String, String?> = emptyMap(),
        noCache: Boolean = false,
    ): JsonObject {
        val hasCookie = hasCookieFor(FmSource.K)
        val target = configManager.kgApiTarget(path)
        val extraHeaders = if (noCache || hasCookie) ThirdPartyCookiePolicy.NO_CACHE_HEADERS else emptyMap()
        val result = kgHttp.getBlocking(
            target = target,
            params = params,
            extraHeaders = extraHeaders,
        )
        if (!result.isSuccessful) {
            logFmRequestError(
                source = FmSource.K,
                path = path,
                hasCookie = hasCookie,
                httpCode = result.code,
                bizCode = null,
                detail = "HTTP ${result.code}",
            )
            throw FmRequestException(FM_REQUEST_FAILED_MESSAGE, "KG $path HTTP ${result.code}")
        }
        val json = parseJsonObjectOrThrow(FmSource.K, path, hasCookie, result.code, result.body)
        val status = json.optIntValue("status")
        val errorCode = json.optIntValue("error_code") ?: json.optIntValue("errcode")
        if ((status != null && status != 1) || (errorCode != null && errorCode != 0)) {
            val detail = "status=$status error_code=$errorCode"
            logFmRequestError(
                source = FmSource.K,
                path = path,
                hasCookie = hasCookie,
                httpCode = result.code,
                bizCode = errorCode ?: status,
                detail = detail,
            )
            throw FmRequestException(FM_REQUEST_FAILED_MESSAGE, "KG $path $detail")
        }
        return json
    }

    private fun requestWyJson(
        path: String,
        params: Map<String, String?> = emptyMap(),
        noCache: Boolean = true,
        session: MusicSessionSnapshot? = null,
    ): JsonObject {
        val hasCookie = session?.let { ThirdPartyCookiePolicy.hasValidSessionCredentials(it.source, it.cookie) }
            ?: hasCookieFor(FmSource.Y)
        val target = configManager.wyApiTarget(path)
        val extraHeaders = if (noCache || hasCookie) ThirdPartyCookiePolicy.NO_CACHE_HEADERS else emptyMap()
        val result = wyHttp.getBlocking(
            target = target,
            params = params,
            session = session,
            extraHeaders = extraHeaders,
        )
        if (!result.isSuccessful) {
            logFmRequestError(
                source = FmSource.Y,
                path = path,
                hasCookie = hasCookie,
                httpCode = result.code,
                bizCode = null,
                detail = "HTTP ${result.code}",
            )
            throw FmRequestException(FM_REQUEST_FAILED_MESSAGE, "WY $path HTTP ${result.code}")
        }
        val json = parseJsonObjectOrThrow(FmSource.Y, path, hasCookie, result.code, result.body)
        val code = json.optIntValue("code")
        if (code != null && code != 200) {
            val msg = json.get("msg")?.takeIf { it.isJsonPrimitive }?.asString
                ?: json.get("message")?.takeIf { it.isJsonPrimitive }?.asString
                ?: ""
            val detail = "code=$code ${msg.take(120)}".trim()
            logFmRequestError(
                source = FmSource.Y,
                path = path,
                hasCookie = hasCookie,
                httpCode = result.code,
                bizCode = code,
                detail = detail,
            )
            throw FmRequestException(FM_REQUEST_FAILED_MESSAGE, "WY $path $detail")
        }
        return json
    }

    private fun parseJsonObjectOrThrow(
        source: FmSource,
        path: String,
        hasCookie: Boolean,
        httpCode: Int,
        body: String,
    ): JsonObject {
        val parsed = runCatching { JsonParser.parseString(body) }.getOrNull()
        if (parsed != null && parsed.isJsonObject) {
            return parsed.asJsonObject
        }
        logFmRequestError(
            source = source,
            path = path,
            hasCookie = hasCookie,
            httpCode = httpCode,
            bizCode = null,
            detail = "invalid_json",
        )
        throw FmRequestException(FM_REQUEST_FAILED_MESSAGE, "${source.badge} $path invalid json")
    }

    private suspend fun <T> runFmRequest(
        source: FmSource,
        path: String,
        block: suspend () -> T,
    ): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: FmRequestException) {
        Result.failure(error)
    } catch (error: Throwable) {
        logFmRequestError(
            source = source,
            path = path,
            hasCookie = hasCookieFor(source),
            httpCode = null,
            bizCode = null,
            detail = error.message?.take(160) ?: error.javaClass.simpleName,
            throwable = error,
        )
        Result.failure(
            FmRequestException(
                userMessage = FM_REQUEST_FAILED_MESSAGE,
                debugDetail = error.message,
                cause = error,
            ),
        )
    }

    private fun logFmRequestError(
        source: FmSource,
        path: String,
        hasCookie: Boolean,
        httpCode: Int?,
        bizCode: Int?,
        detail: String,
        throwable: Throwable? = null,
    ) {
        val outcome = when {
            bizCode != null -> "biz_$bizCode"
            httpCode != null -> "http_$httpCode"
            else -> "fm_failed"
        }
        val errorCode = when {
            bizCode != null -> "FM_BIZ_$bizCode"
            httpCode != null -> "HTTP_$httpCode"
            else -> throwable?.javaClass?.simpleName ?: "FM_REQUEST_FAILED"
        }
        runCatching {
            PmLoggerRuntime.getOrNull()?.log(
                category = LogCategory.NETWORK,
                level = LogLevel.ERROR,
                eventName = "http_request",
                message = "FM ${source.badge} $path · $outcome",
                outcome = outcome,
                source = source.songType.name,
                errorCode = errorCode,
                accountScope = PmLoggerRuntime.currentAccountScopeOrGuest(),
                throwable = throwable,
                fields = buildMap {
                    put("module", "fm")
                    put("path", path)
                    put("has_cookie", hasCookie)
                    if (httpCode != null) put("status", httpCode)
                    if (bizCode != null) put("biz_code", bizCode)
                    put("detail", detail)
                },
            )
        }
    }

    private fun JsonObject.optIntValue(key: String): Int? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        val p = el.asJsonPrimitive
        return runCatching {
            when {
                p.isNumber -> p.asInt
                p.isString -> p.asString.trim().toIntOrNull()
                else -> null
            }
        }.getOrNull()
    }

    private companion object {
        const val WY_SCENE_MODE = "SCENE_RCMD"
        const val KRM_FM_FIELDS = "base,album_info,authors.base,audio_info"
    }
}

/**
 * 首页 FM 三源统一数据仓储：
 * - K：频道、精选、14 类电台目录经统一 [RequestCacheManager] 持久化缓存 24 小时；单次拉歌不缓存。
 * - Y：每日风格配置经统一 [RequestCacheManager] 缓存 24 小时，上游返回 301/异常时回退实测静态兜底（不污染缓存）；
 * - Q：猜你喜欢与相似歌曲严格不缓存，每次直连网络。
 */
@Singleton
class FmFeedRepository internal constructor(
    private val dataSource: FmFeedDataSource,
    private val catalogCache: FmCatalogCache,
    private val ioDispatcher: CoroutineDispatcher,
) {
    @Inject
    constructor(
        cookieManager: MusicCookieManager,
        dfidHolder: DfidHolder,
        qqSessionStore: QqMusicSessionStore,
        qqApiService: QqApiService,
        configManager: ConfigManager,
        requestCacheManager: RequestCacheManager,
    ) : this(
        dataSource = DefaultFmFeedDataSource(
            cookieManager = cookieManager,
            dfidHolder = dfidHolder,
            qqSessionStore = qqSessionStore,
            qqApiService = qqApiService,
            configManager = configManager,
        ),
        catalogCache = RequestCacheManagerFmCatalogCache(requestCacheManager),
        ioDispatcher = Dispatchers.IO,
    )

    /** 供不需要缓存行为断言的单元测试使用（直接透传上游）。 */
    internal constructor(
        dataSource: FmFeedDataSource,
        ioDispatcher: CoroutineDispatcher,
    ) : this(
        dataSource = dataSource,
        catalogCache = PassThroughFmCatalogCache,
        ioDispatcher = ioDispatcher,
    )

    fun isLocalMode(): Boolean = dataSource.isLocalMode()

    fun canUseSource(source: FmSource): Boolean = dataSource.canUseSource(source)

    suspend fun getKgCatalog(forceRefresh: Boolean = false): Result<KgFmCatalog> = withContext(ioDispatcher) {
        if (!canUseSource(FmSource.K)) {
            return@withContext Result.failure(IllegalStateException("K 音源当前不可用"))
        }
        val namespace = "kg|fm-catalog|${dataSource.kgBaseUrl()}"
        runSuspendCatching {
            catalogCache.loadKgCatalog(namespace = namespace, forceRefresh = forceRefresh) {
                dataSource.fetchKgCatalog().getOrThrow()
            }
        }
    }

    suspend fun getWyDailyStyleDimensions(forceRefresh: Boolean = false): Result<List<WyDailyStyleDimension>> = withContext(ioDispatcher) {
        if (!canUseSource(FmSource.Y)) {
            return@withContext Result.failure(IllegalStateException("Y 音源当前不可用"))
        }
        val namespace = "wy|fm-daily-style|${dataSource.wyBaseUrl()}"
        val remote = runSuspendCatching {
            catalogCache.loadWyStyleDimensions(namespace = namespace, forceRefresh = forceRefresh) {
                dataSource.fetchWyDailyStyleConfigs().getOrThrow()
            }
        }
        val dims = remote.getOrNull()
        if (!dims.isNullOrEmpty()) {
            Result.success(dims)
        } else {
            // 上游返回 301/空/异常时返回失败，由调用方保留静态兜底并允许后续重试（绝不写入缓存）
            Result.failure(remote.exceptionOrNull() ?: IllegalStateException("每日风格配置为空"))
        }
    }

    /** Q 音源严格不缓存，每次直连网络。 */
    suspend fun getQqGuessSeeds(): Result<List<SongInfo>> = withContext(ioDispatcher) {
        if (!canUseSource(FmSource.Q)) {
            return@withContext Result.failure(IllegalStateException("Q 音源当前不可用"))
        }
        dataSource.fetchQqGuessSeeds()
    }

    /** Q 音源严格不缓存，每次直连网络。 */
    suspend fun getQqSimilarBundle(seedSong: SongInfo): Result<QqSimilarBundle> = withContext(ioDispatcher) {
        if (!canUseSource(FmSource.Q)) {
            return@withContext Result.failure(IllegalStateException("Q 音源当前不可用"))
        }
        dataSource.fetchQqSimilarBundle(seedSong)
    }

    suspend fun fetchPage(
        spec: FmFetchSpec,
        offset: Int = 0,
        pageSize: Int = 20,
    ): Result<FmSongPage> = withContext(ioDispatcher) {
        if (!canUseSource(spec.source)) {
            return@withContext Result.failure(IllegalStateException("${spec.source.badge} 音源当前不可用"))
        }
        when (spec) {
            is FmFetchSpec.WyPersonalMood -> dataSource.fetchWyMoodSongs(spec.mood)
            is FmFetchSpec.WyScene -> dataSource.fetchWySceneSongs(spec.scene)
            is FmFetchSpec.WySportBpm -> dataSource.fetchWySportBpmSongs(spec.bpm)
            is FmFetchSpec.WyDailyStyle -> dataSource.fetchWyDailyStyleSongs(spec.tag)
            is FmFetchSpec.KgScene -> dataSource.fetchKgSceneSongs(spec.scene, pageSize = 6)
            is FmFetchSpec.KgStation -> dataSource.fetchKgStationSongs(spec.station, offset = offset, size = pageSize)
            is FmFetchSpec.QqSimilar -> dataSource.fetchQqSimilarBundle(spec.seedSong).map { bundle ->
                FmSongPage(songs = bundle.songs, hasMore = bundle.songs.isNotEmpty())
            }
        }
    }

    private suspend fun <T> runSuspendCatching(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    private object PassThroughFmCatalogCache : FmCatalogCache {
        override suspend fun loadKgCatalog(
            namespace: String,
            forceRefresh: Boolean,
            loader: suspend () -> KgFmCatalog,
        ): KgFmCatalog = loader()

        override suspend fun loadWyStyleDimensions(
            namespace: String,
            forceRefresh: Boolean,
            loader: suspend () -> List<WyDailyStyleDimension>,
        ): List<WyDailyStyleDimension> = loader()
    }
}
