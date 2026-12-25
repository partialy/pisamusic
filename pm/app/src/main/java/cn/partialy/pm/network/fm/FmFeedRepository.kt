package cn.partialy.pm.network.fm

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.api.KgApiService
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.network.wy.WyApiService
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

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
        params = listOf("kg_fm_catalog_v1"),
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
    suspend fun fetchWyDailyStyleSongs(tagId: Int): Result<FmSongPage>
    suspend fun fetchQqGuessSeeds(): Result<List<SongInfo>>
    suspend fun fetchQqSimilarBundle(seedSong: SongInfo): Result<QqSimilarBundle>
}

private class DefaultFmFeedDataSource(
    private val kgApiService: KgApiService,
    private val wyApiService: WyApiService,
    private val qqApiService: QqApiService,
    private val configManager: ConfigManager,
) : FmFeedDataSource {
    override fun isLocalMode(): Boolean = configManager.isLocalMode()

    override fun canUseSource(source: FmSource): Boolean =
        !configManager.isLocalMode() && MusicSourceRuntime.can(source.songType, MusicCapability.PLAY)

    override fun kgBaseUrl(): String = configManager.getRuntimeBootstrapState().endpoints.kgBaseUrl

    override fun wyBaseUrl(): String = configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl

    override suspend fun fetchKgCatalog(): Result<KgFmCatalog> = runSuspendCatching {
        coroutineScope {
            val scenesDeferred = async {
                runCatching { parseKgConceptScenes(kgApiService.getConceptScenes()) }
                    .getOrDefault(KgConceptScene.FALLBACK_SCENES)
            }
            val recDeferred = async {
                runCatching { parseKgFmRecommend(kgApiService.getFmRecommend()) }
                    .getOrDefault(emptyList())
            }
            val classesDeferred = async {
                runCatching { parseKgFmClasses(kgApiService.getFmClasses()) }
                    .getOrDefault(emptyList())
            }
            KgFmCatalog(
                scenes = scenesDeferred.await().ifEmpty { KgConceptScene.FALLBACK_SCENES },
                recommended = recDeferred.await(),
                categories = classesDeferred.await(),
            )
        }
    }

    override suspend fun fetchKgSceneSongs(scene: KgConceptScene, pageSize: Int): Result<FmSongPage> = runSuspendCatching {
        val now = System.currentTimeMillis()
        val songs = when (scene.tagId) {
            -1 -> parseKgPersonalFmSongs(kgApiService.getPersonalFm(mode = "normal", ts = now))
            -2 -> parseKgPersonalFmSongs(kgApiService.getPersonalFm(mode = "small", ts = now))
            else -> parseKgConceptSceneSongs(kgApiService.getConceptSceneSongs(tagId = scene.tagId, pageSize = pageSize, ts = now))
        }
        FmSongPage(songs = songs, nextOffset = null, hasMore = songs.isNotEmpty())
    }

    override suspend fun fetchKgStationSongs(station: KgFmStation, offset: Int, size: Int): Result<FmSongPage> = runSuspendCatching {
        val rawBatch = parseKgFmStationSongsRaw(
            kgApiService.getFmStationSongs(
                fmId = station.fmId,
                fmType = station.fmType,
                offset = offset,
                size = size,
            ),
        )
        val ids = rawBatch.songs.mapNotNull { it.albumAudioId.takeIf(String::isNotBlank) }.distinct()
        val krmItems = if (ids.isNotEmpty()) {
            runCatching {
                kgApiService.getKrmAudio(
                    albumAudioId = ids.joinToString(","),
                    fields = KRM_FM_FIELDS,
                ).data.orEmpty()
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

    override suspend fun fetchWyMoodSongs(mood: WyFmMood): Result<FmSongPage> = runSuspendCatching {
        val json = wyApiService.getPersonalFmMode(
            mode = mood.wireMode,
            submode = null,
            limit = 10,
            ts = System.currentTimeMillis(),
        )
        val songs = parseWyFmSongs(json)
        FmSongPage(songs = songs, hasMore = songs.isNotEmpty())
    }

    override suspend fun fetchWySceneSongs(scene: WyFmScene): Result<FmSongPage> = runSuspendCatching {
        val json = wyApiService.getPersonalFmMode(
            mode = WY_SCENE_MODE,
            submode = scene.submode,
            limit = 10,
            ts = System.currentTimeMillis(),
        )
        val songs = parseWyFmSongs(json)
        FmSongPage(songs = songs, hasMore = songs.isNotEmpty())
    }

    override suspend fun fetchWySportBpmSongs(bpm: Int): Result<FmSongPage> = runSuspendCatching {
        val safeBpm = bpm.coerceIn(100, 180)
        val json = wyApiService.getSportBpmRadio(bpm = safeBpm, ts = System.currentTimeMillis())
        val songs = parseWyFmSongs(json)
        FmSongPage(songs = songs, hasMore = songs.isNotEmpty())
    }

    override suspend fun fetchWyDailyStyleConfigs(): Result<List<WyDailyStyleDimension>> = runSuspendCatching {
        parseWyDailyStyleConfigs(wyApiService.getDailyStyleConfigs())
    }

    override suspend fun fetchWyDailyStyleSongs(tagId: Int): Result<FmSongPage> = runSuspendCatching {
        val json = wyApiService.getDailyStyleSongs(tagId = tagId, ts = System.currentTimeMillis())
        val songs = parseWyFmSongs(json)
        FmSongPage(songs = songs, hasMore = false)
    }

    override suspend fun fetchQqGuessSeeds(): Result<List<SongInfo>> = runSuspendCatching {
        val runtime = configManager.getRuntimeBootstrapState()
        val data = qqApiService.getGuessRecommend(runtime).checkedData("QQ 猜你喜欢响应无效")
        data.songs.orEmpty().mapNotNull { QqTrackMapper.toSearchTrackRow(it)?.toSongInfo() }
    }

    override suspend fun fetchQqSimilarBundle(seedSong: SongInfo): Result<QqSimilarBundle> = runSuspendCatching {
        val runtime = configManager.getRuntimeBootstrapState()
        val songId = seedSong.musicServiceExtra?.get("song_id")?.takeIf(String::isNotBlank)
            ?: seedSong.id
        val data = qqApiService.getSimilarSongs(runtime, songId = songId).checkedData("QQ 相似歌曲响应无效")
        parseQqSimilarBundle(seedSong, data)
    }

    private suspend fun <T> runSuspendCatching(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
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
        kgApiService: KgApiService,
        wyApiService: WyApiService,
        qqApiService: QqApiService,
        configManager: ConfigManager,
        requestCacheManager: RequestCacheManager,
    ) : this(
        dataSource = DefaultFmFeedDataSource(
            kgApiService = kgApiService,
            wyApiService = wyApiService,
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
            is FmFetchSpec.WyDailyStyle -> dataSource.fetchWyDailyStyleSongs(spec.tag.tagId)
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
