package cn.partialy.pm.network.roam

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.qq.QqApiService
import cn.partialy.pm.network.qq.QqTrackMapper
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyApiService
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.player.source.PlaybackSourceNormalizer
import cn.partialy.pm.utils.LocalSongStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class RoamSourcePage(
    val songs: List<SongInfo>,
    val rawCount: Int,
    val hasMore: Boolean,
)

data class RoamBatchEmission(
    val batchId: Long,
    val songs: List<SongInfo>,
    val appendedSongs: List<SongInfo>,
    val isFilling: Boolean,
    val isOfflineLocalMode: Boolean,
    val failure: Throwable? = null,
)

internal interface RoamFeedDataSource {
    fun isLocalMode(): Boolean
    fun canUseSource(type: SongType): Boolean
    suspend fun fetchKgTopCard(): Result<RoamSourcePage>
    suspend fun fetchWyStyleSongs(tagId: Int, cursor: Int, size: Int): Result<RoamSourcePage>
    suspend fun fetchQqRadarRecommend(page: Int): Result<RoamSourcePage>
    suspend fun loadLocalSongs(): List<SongInfo>
}

private class DefaultRoamFeedDataSource(
    private val kgRepository: KgRepository,
    private val wyApiService: WyApiService,
    private val qqApiService: QqApiService,
    private val configManager: ConfigManager,
    private val localSongStore: LocalSongStore,
) : RoamFeedDataSource {
    override fun isLocalMode(): Boolean = configManager.isLocalMode()

    override fun canUseSource(type: SongType): Boolean =
        !configManager.isLocalMode() && MusicSourceRuntime.can(type, MusicCapability.PLAY)

    override suspend fun fetchKgTopCard(): Result<RoamSourcePage> =
        kgRepository.getTopCardSongs(cardId = KG_TOP_CARD_ID, bypassCache = true).map { data ->
            val rawList = data.songList
            RoamSourcePage(
                songs = rawList.map { it.convertToSongInfo() },
                rawCount = rawList.size,
                hasMore = rawList.isNotEmpty(),
            )
        }

    override suspend fun fetchWyStyleSongs(tagId: Int, cursor: Int, size: Int): Result<RoamSourcePage> = try {
        val resp = wyApiService.styleSongs(
            tagId = tagId,
            cursor = cursor,
            size = size,
            timestamp = System.currentTimeMillis(),
        )
        check(resp.code == null || resp.code == 200) { "WY style/song 业务失败: code=${resp.code}" }
        val rawSongs = resp.data?.songs.orEmpty()
        // 严禁复用响应回显的 data.page.cursor，调用方按 rawCount 累加偏移。
        val rawCount = rawSongs.size
        RoamSourcePage(
            songs = rawSongs.mapNotNull { it.toRoamSongInfoOrNull() },
            rawCount = rawCount,
            hasMore = resp.data?.page?.more == true && rawCount > 0,
        ).let(Result.Companion::success)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    override suspend fun fetchQqRadarRecommend(page: Int): Result<RoamSourcePage> = try {
        val runtime = configManager.getRuntimeBootstrapState()
        val data = qqApiService.getRadarRecommend(runtime, page = page).checkedData("QQ 雷达推荐响应无效")
        val rawSongs = data.songs.orEmpty()
        val rawCount = rawSongs.size
        RoamSourcePage(
            songs = rawSongs.mapNotNull { QqTrackMapper.toSearchTrackRow(it)?.toSongInfo() },
            rawCount = rawCount,
            hasMore = data.hasMore == true && rawCount > 0,
        ).let(Result.Companion::success)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    override suspend fun loadLocalSongs(): List<SongInfo> =
        localSongStore.querySongs().filter(SongInfo::availableForPlayback)

    private companion object {
        const val KG_TOP_CARD_ID = 1
    }
}

/**
 * 随听三源混搭推荐仓库（策略 A：首屏 ~60 首秒出 + 后台静默补满 100 首 + 跨源去重 + 本地兜底）。
 */
@Singleton
class RoamFeedRepository internal constructor(
    private val dataSource: RoamFeedDataSource,
    private val normalizer: PlaybackSourceNormalizer,
    private val ioDispatcher: CoroutineDispatcher,
    private val random: Random,
) {
    @Inject
    constructor(
        kgRepository: KgRepository,
        wyApiService: WyApiService,
        qqApiService: QqApiService,
        configManager: ConfigManager,
        localSongStore: LocalSongStore,
    ) : this(
        dataSource = DefaultRoamFeedDataSource(
            kgRepository = kgRepository,
            wyApiService = wyApiService,
            qqApiService = qqApiService,
            configManager = configManager,
            localSongStore = localSongStore,
        ),
        normalizer = PlaybackSourceNormalizer(),
        ioDispatcher = Dispatchers.IO,
        random = Random.Default,
    )

    private val cursorMutex = Mutex()
    private val historyPool = RoamRecentHistoryPool(RECENT_HISTORY_LIMIT)
    private val deduplicator = RoamBatchDeduplicator(normalizer, historyPool)

    private var wyTagIndex: Int = 0
    private var wyCursor: Int = 0
    private var qqPage: Int = 1

    fun loadBatchFlow(batchId: Long): Flow<RoamBatchEmission> = flow {
        if (dataSource.isLocalMode()) {
            emit(loadLocalFallback(batchId, fallbackError = null))
            return@flow
        }

        val kgAvailable = dataSource.canUseSource(SongType.KG)
        val wyAvailable = dataSource.canUseSource(SongType.WY)
        val qqAvailable = dataSource.canUseSource(SongType.QQ)
        if (!kgAvailable && !wyAvailable && !qqAvailable) {
            emit(loadLocalFallback(batchId, IllegalStateException("暂无可用推荐音源")))
            return@flow
        }

        val accumulated = ArrayList<SongInfo>(TARGET_BATCH_SIZE)
        val existingKeys = HashSet<String>(TARGET_BATCH_SIZE * 2)
        val existingSignatures = HashSet<String>(TARGET_BATCH_SIZE * 2)

        // Round 1：并行首屏快速产出约 60 首
        val round1 = fetchRound(kgAvailable, wyAvailable, qqAvailable)
        val round1Candidates = RoamBatchDeduplicator.interleaveSources(round1.buckets)
        var initialSongs = deduplicator.filterBatch(
            candidates = round1Candidates,
            existingKeys = existingKeys,
            existingSignatures = existingSignatures,
            ignoreHistory = false,
            limit = TARGET_BATCH_SIZE,
        )
        // 若接口确实返回了歌曲但全部被历史池过滤为空，重置历史池并重新取用
        if (initialSongs.isEmpty() && round1Candidates.isNotEmpty()) {
            historyPool.clear()
            existingKeys.clear()
            existingSignatures.clear()
            initialSongs = deduplicator.filterBatch(
                candidates = round1Candidates,
                existingKeys = existingKeys,
                existingSignatures = existingSignatures,
                ignoreHistory = true,
                limit = TARGET_BATCH_SIZE,
            )
        }
        if (initialSongs.isEmpty()) {
            emit(loadLocalFallback(batchId, round1.firstError ?: IllegalStateException("推荐数据为空")))
            return@flow
        }

        accumulated.addAll(initialSongs)
        val shouldFill = accumulated.size < TARGET_BATCH_SIZE && (round1.kgHasMore || round1.wyHasMore || round1.qqHasMore)
        if (!shouldFill) {
            historyPool.recordAll(accumulated.map(::songIdentityKey))
            emit(
                RoamBatchEmission(
                    batchId = batchId,
                    songs = accumulated.toList(),
                    appendedSongs = accumulated.toList(),
                    isFilling = false,
                    isOfflineLocalMode = false,
                ),
            )
            return@flow
        }

        emit(
            RoamBatchEmission(
                batchId = batchId,
                songs = accumulated.toList(),
                appendedSongs = accumulated.toList(),
                isFilling = true,
                isOfflineLocalMode = false,
            ),
        )

        // Round 2+：后台静默补满 100 首
        var canKg = kgAvailable && round1.kgHasMore
        var canWy = wyAvailable && round1.wyHasMore
        var canQq = qqAvailable && round1.qqHasMore
        var fillRounds = 0
        var consecutiveEmptyRounds = 0

        while (accumulated.size < TARGET_BATCH_SIZE &&
            fillRounds < MAX_FILL_ROUNDS &&
            consecutiveEmptyRounds < MAX_CONSECUTIVE_EMPTY_ROUNDS &&
            (canKg || canWy || canQq)
        ) {
            fillRounds++
            val round = fetchRound(canKg, canWy, canQq)
            canKg = canKg && round.kgHasMore
            canWy = canWy && round.wyHasMore
            canQq = canQq && round.qqHasMore

            val interleaved = RoamBatchDeduplicator.interleaveSources(round.buckets)
            val remaining = TARGET_BATCH_SIZE - accumulated.size
            val added = deduplicator.filterBatch(
                candidates = interleaved,
                existingKeys = existingKeys,
                existingSignatures = existingSignatures,
                ignoreHistory = false,
                limit = remaining,
            )
            if (added.isEmpty()) {
                consecutiveEmptyRounds++
                continue
            }
            consecutiveEmptyRounds = 0
            accumulated.addAll(added)
            val done = accumulated.size >= TARGET_BATCH_SIZE
            if (done) {
                historyPool.recordAll(accumulated.map(::songIdentityKey))
                emit(
                    RoamBatchEmission(
                        batchId = batchId,
                        songs = accumulated.toList(),
                        appendedSongs = added,
                        isFilling = false,
                        isOfflineLocalMode = false,
                    ),
                )
                return@flow
            }
            emit(
                RoamBatchEmission(
                    batchId = batchId,
                    songs = accumulated.toList(),
                    appendedSongs = added,
                    isFilling = true,
                    isOfflineLocalMode = false,
                ),
            )
        }

        historyPool.recordAll(accumulated.map(::songIdentityKey))
        emit(
            RoamBatchEmission(
                batchId = batchId,
                songs = accumulated.toList(),
                appendedSongs = emptyList(),
                isFilling = false,
                isOfflineLocalMode = false,
            ),
        )
    }.flowOn(ioDispatcher)

    private suspend fun loadLocalFallback(batchId: Long, fallbackError: Throwable?): RoamBatchEmission {
        val localSongs = runCatching {
            withContext(ioDispatcher) { dataSource.loadLocalSongs() }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            emptyList()
        }.filter(SongInfo::availableForPlayback)
            .shuffled(random)
            .take(TARGET_BATCH_SIZE)

        return if (localSongs.isNotEmpty()) {
            RoamBatchEmission(
                batchId = batchId,
                songs = localSongs,
                appendedSongs = localSongs,
                isFilling = false,
                isOfflineLocalMode = true,
            )
        } else {
            RoamBatchEmission(
                batchId = batchId,
                songs = emptyList(),
                appendedSongs = emptyList(),
                isFilling = false,
                isOfflineLocalMode = dataSource.isLocalMode(),
                failure = fallbackError ?: IllegalStateException("暂无可播放歌曲"),
            )
        }
    }

    private data class RoundResult(
        val buckets: List<List<SongInfo>>,
        val kgHasMore: Boolean,
        val wyHasMore: Boolean,
        val qqHasMore: Boolean,
        val firstError: Throwable?,
    )

    private suspend fun fetchRound(
        fetchKg: Boolean,
        fetchWy: Boolean,
        fetchQq: Boolean,
    ): RoundResult = coroutineScope {
        val (wyTagIdSnapshot, wyCursorSnapshot, qqPageSnapshot) = cursorMutex.withLock {
            Triple(WY_STYLE_TAG_IDS[wyTagIndex], wyCursor, qqPage)
        }

        val kgDeferred = if (fetchKg) {
            async {
                runCatchingSource { dataSource.fetchKgTopCard() }
            }
        } else null
        val wyDeferred = if (fetchWy) {
            async {
                runCatchingSource {
                    dataSource.fetchWyStyleSongs(
                        tagId = wyTagIdSnapshot,
                        cursor = wyCursorSnapshot,
                        size = WY_PAGE_SIZE,
                    )
                }
            }
        } else null
        val qqDeferred = if (fetchQq) {
            async {
                runCatchingSource { dataSource.fetchQqRadarRecommend(qqPageSnapshot) }
            }
        } else null

        val kgResult = kgDeferred?.await()
        val wyResult = wyDeferred?.await()
        val qqResult = qqDeferred?.await()

        val kgPage = kgResult?.getOrNull()
        val wyPage = wyResult?.getOrNull()
        val qqPageResult = qqResult?.getOrNull()

        cursorMutex.withLock {
            if (wyPage != null) {
                // 按本次实际返回条数推进偏移，绝不复用响应回显的 cursor。
                wyCursor += wyPage.rawCount
                if (!wyPage.hasMore || wyPage.rawCount <= 0) {
                    wyTagIndex = (wyTagIndex + 1) % WY_STYLE_TAG_IDS.size
                    wyCursor = 0
                }
            }
            if (qqPageResult != null) {
                qqPage = if (qqPageResult.hasMore) qqPage + 1 else 1
            }
        }

        val firstError = kgResult?.exceptionOrNull()
            ?: wyResult?.exceptionOrNull()
            ?: qqResult?.exceptionOrNull()

        val buckets = buildList {
            if (kgPage != null && kgPage.songs.isNotEmpty()) add(kgPage.songs)
            if (wyPage != null && wyPage.songs.isNotEmpty()) add(wyPage.songs)
            if (qqPageResult != null && qqPageResult.songs.isNotEmpty()) add(qqPageResult.songs)
        }

        RoundResult(
            buckets = buckets,
            kgHasMore = kgPage?.hasMore == true,
            // 网易云到达当前曲风末尾后已自动切换下一曲风，若成功返回过数据则允许继续补货。
            wyHasMore = wyPage != null && wyPage.rawCount > 0,
            qqHasMore = qqPageResult?.hasMore == true,
            firstError = firstError,
        )
    }

    private suspend fun runCatchingSource(
        block: suspend () -> Result<RoamSourcePage>,
    ): Result<RoamSourcePage> = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    companion object {
        const val TARGET_BATCH_SIZE = 100
        const val RECENT_HISTORY_LIMIT = 300
        const val WY_PAGE_SIZE = 20
        val WY_STYLE_TAG_IDS = listOf(1000, 1008, 1003, 1017)
        const val MAX_FILL_ROUNDS = 4
        const val MAX_CONSECUTIVE_EMPTY_ROUNDS = 2
    }
}
