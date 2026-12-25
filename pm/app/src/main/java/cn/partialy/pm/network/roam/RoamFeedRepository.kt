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
 * 随听三源混搭推荐仓库：
 * - 策略 A：未满池前首屏 ~60 首秒出 + 后台静默补满 100 首 + 跨源去重；
 * - 最多缓存 [maxPoolSize] 首（默认 1000 首），满池后不再请求网络，使用洗牌袋全覆盖随机轮换 100 首；
 * - 本地模式或三源全挂且缓存池为空时自动回退本地曲库。
 */
@Singleton
class RoamFeedRepository internal constructor(
    private val dataSource: RoamFeedDataSource,
    private val normalizer: PlaybackSourceNormalizer,
    private val ioDispatcher: CoroutineDispatcher,
    private val random: Random,
    private val maxPoolSize: Int = MAX_POOL_SIZE,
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
        maxPoolSize = MAX_POOL_SIZE,
    )

    private val cursorMutex = Mutex()
    private val poolMutex = Mutex()
    private val historyPool = RoamRecentHistoryPool(RECENT_HISTORY_LIMIT)
    private val deduplicator = RoamBatchDeduplicator(normalizer, historyPool)

    private val poolSongs = ArrayList<SongInfo>(maxPoolSize.coerceAtLeast(1))
    private val poolKeys = HashSet<String>(maxPoolSize.coerceAtLeast(1) * 2)
    private val poolSignatures = HashSet<String>(maxPoolSize.coerceAtLeast(1) * 2)
    private val rotationBag = ArrayDeque<SongInfo>()
    private var lastServedKeys: Set<String> = emptySet()

    private var wyTagIndex: Int = 0
    private var wyCursor: Int = 0
    private var qqPage: Int = 1

    fun loadBatchFlow(batchId: Long): Flow<RoamBatchEmission> = flow {
        if (dataSource.isLocalMode()) {
            emit(loadLocalFallback(batchId, fallbackError = null))
            return@flow
        }

        // 已满 1000 首上限：不再发起任何线上请求，直接从洗牌袋全覆盖随机轮换 100 首
        val poolSnapshotSize = poolMutex.withLock { poolSongs.size }
        if (poolSnapshotSize >= maxPoolSize) {
            val rotated = poolMutex.withLock { drawFromRotationBagLocked(TARGET_BATCH_SIZE) }
            emit(
                RoamBatchEmission(
                    batchId = batchId,
                    songs = rotated,
                    appendedSongs = rotated,
                    isFilling = false,
                    isOfflineLocalMode = false,
                ),
            )
            return@flow
        }

        val kgAvailable = dataSource.canUseSource(SongType.KG)
        val wyAvailable = dataSource.canUseSource(SongType.WY)
        val qqAvailable = dataSource.canUseSource(SongType.QQ)
        if (!kgAvailable && !wyAvailable && !qqAvailable) {
            if (poolSnapshotSize > 0) {
                val rotated = poolMutex.withLock { drawFromRotationBagLocked(TARGET_BATCH_SIZE) }
                emit(
                    RoamBatchEmission(
                        batchId = batchId,
                        songs = rotated,
                        appendedSongs = rotated,
                        isFilling = false,
                        isOfflineLocalMode = false,
                    ),
                )
            } else {
                emit(loadLocalFallback(batchId, IllegalStateException("暂无可用推荐音源")))
            }
            return@flow
        }

        val fetchLimit = (maxPoolSize - poolSnapshotSize).coerceAtMost(TARGET_BATCH_SIZE)
        val accumulated = ArrayList<SongInfo>(TARGET_BATCH_SIZE)
        val existingKeys = HashSet<String>(maxPoolSize * 2)
        val existingSignatures = HashSet<String>(maxPoolSize * 2)
        poolMutex.withLock {
            existingKeys.addAll(poolKeys)
            existingSignatures.addAll(poolSignatures)
        }

        // Round 1：并行首屏快速产出新歌
        val round1 = fetchRound(kgAvailable, wyAvailable, qqAvailable)
        val round1Candidates = RoamBatchDeduplicator.interleaveSources(round1.buckets)
        val initialSongs = deduplicator.filterBatch(
            candidates = round1Candidates,
            existingKeys = existingKeys,
            existingSignatures = existingSignatures,
            ignoreHistory = true,
            limit = fetchLimit,
        )

        if (initialSongs.isEmpty()) {
            val rotated = poolMutex.withLock {
                if (poolSongs.isNotEmpty()) drawFromRotationBagLocked(TARGET_BATCH_SIZE) else emptyList()
            }
            if (rotated.isNotEmpty()) {
                emit(
                    RoamBatchEmission(
                        batchId = batchId,
                        songs = rotated,
                        appendedSongs = rotated,
                        isFilling = false,
                        isOfflineLocalMode = false,
                    ),
                )
            } else {
                emit(loadLocalFallback(batchId, round1.firstError ?: IllegalStateException("推荐数据为空")))
            }
            return@flow
        }

        val addedRound1 = poolMutex.withLock { addSongsToPoolLocked(initialSongs) }
        accumulated.addAll(addedRound1)

        var poolFullNow = poolMutex.withLock { poolSongs.size >= maxPoolSize }
        val shouldFill = !poolFullNow &&
            accumulated.size < TARGET_BATCH_SIZE &&
            (round1.kgHasMore || round1.wyHasMore || round1.qqHasMore)

        if (!shouldFill) {
            val finalBatch = finalizeBatchWithPoolFill(accumulated, poolFullNow)
            emit(
                RoamBatchEmission(
                    batchId = batchId,
                    songs = finalBatch,
                    appendedSongs = finalBatch,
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

        // Round 2+：后台静默补满 100 首（或直到池满 1000 首）
        var canKg = kgAvailable && round1.kgHasMore
        var canWy = wyAvailable && round1.wyHasMore
        var canQq = qqAvailable && round1.qqHasMore
        var fillRounds = 0
        var consecutiveEmptyRounds = 0

        while (!poolFullNow &&
            accumulated.size < TARGET_BATCH_SIZE &&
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
            val remainingPool = poolMutex.withLock { maxPoolSize - poolSongs.size }
            val remaining = minOf(TARGET_BATCH_SIZE - accumulated.size, remainingPool)
            if (remaining <= 0) {
                poolFullNow = true
                break
            }
            val addedCandidates = deduplicator.filterBatch(
                candidates = interleaved,
                existingKeys = existingKeys,
                existingSignatures = existingSignatures,
                ignoreHistory = true,
                limit = remaining,
            )
            if (addedCandidates.isEmpty()) {
                consecutiveEmptyRounds++
                continue
            }
            consecutiveEmptyRounds = 0
            val added = poolMutex.withLock { addSongsToPoolLocked(addedCandidates) }
            poolFullNow = poolMutex.withLock { poolSongs.size >= maxPoolSize }
            accumulated.addAll(added)

            val done = poolFullNow || accumulated.size >= TARGET_BATCH_SIZE
            if (done) {
                val finalBatch = finalizeBatchWithPoolFill(accumulated, poolFullNow)
                val finalAppended = if (finalBatch.size > accumulated.size) {
                    added + finalBatch.subList(accumulated.size, finalBatch.size)
                } else {
                    added
                }
                emit(
                    RoamBatchEmission(
                        batchId = batchId,
                        songs = finalBatch,
                        appendedSongs = finalAppended,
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

        val finalBatch = finalizeBatchWithPoolFill(accumulated, poolFullNow)
        emit(
            RoamBatchEmission(
                batchId = batchId,
                songs = finalBatch,
                appendedSongs = emptyList(),
                isFilling = false,
                isOfflineLocalMode = false,
            ),
        )
    }.flowOn(ioDispatcher)

    private fun addSongsToPoolLocked(songs: List<SongInfo>): List<SongInfo> {
        val added = ArrayList<SongInfo>(songs.size)
        for (song in songs) {
            if (poolSongs.size >= maxPoolSize) break
            val key = songIdentityKey(song)
            val sig = RoamBatchDeduplicator.crossSourceSignature(song, normalizer)
            if (!poolKeys.add(key)) continue
            if (sig != null) poolSignatures.add(sig)
            poolSongs.add(song)
            added.add(song)
        }
        return added
    }

    private suspend fun finalizeBatchWithPoolFill(
        accumulated: List<SongInfo>,
        poolFull: Boolean,
    ): List<SongInfo> = poolMutex.withLock {
        val finalBatch = if (poolFull && accumulated.size < TARGET_BATCH_SIZE) {
            val excludeKeys = accumulated.mapTo(HashSet()) { songIdentityKey(it) }
            val extra = drawFromRotationBagLocked(
                count = TARGET_BATCH_SIZE - accumulated.size,
                excludeKeys = excludeKeys,
                updateLastServed = false,
            )
            accumulated + extra
        } else {
            accumulated.toList()
        }
        val keys = finalBatch.mapTo(HashSet()) { songIdentityKey(it) }
        lastServedKeys = keys
        historyPool.recordAll(keys)
        finalBatch
    }

    /**
     * 洗牌袋全覆盖随机轮换：每次弹出 100 首不重复歌曲，袋空后全池重洗并把上一批曲目移至袋尾，
     * 保证每 10 次刷新完整覆盖全部 1000 首且相邻两批几乎零重叠。
     */
    private fun drawFromRotationBagLocked(
        count: Int,
        excludeKeys: Set<String> = emptySet(),
        updateLastServed: Boolean = true,
    ): List<SongInfo> {
        if (poolSongs.isEmpty() || count <= 0) return emptyList()
        val eligibleCount = if (excludeKeys.isEmpty()) {
            poolSongs.size
        } else {
            poolSongs.count { songIdentityKey(it) !in excludeKeys }
        }
        val targetCount = minOf(count, eligibleCount)
        if (targetCount <= 0) return emptyList()

        val result = ArrayList<SongInfo>(targetCount)
        val pickedKeys = HashSet<String>(targetCount * 2)
        var refills = 0

        while (result.size < targetCount && refills < 3) {
            if (rotationBag.isEmpty()) {
                refillRotationBagLocked(excludeKeys + pickedKeys)
                refills++
            }
            val bagSize = rotationBag.size
            var checked = 0
            while (result.size < targetCount && rotationBag.isNotEmpty() && checked < bagSize) {
                checked++
                val candidate = rotationBag.removeFirst()
                val key = songIdentityKey(candidate)
                if (key in excludeKeys || key in pickedKeys) {
                    continue
                }
                pickedKeys.add(key)
                result.add(candidate)
            }
        }

        if (updateLastServed && result.isNotEmpty()) {
            lastServedKeys = pickedKeys
        }
        return result
    }

    private fun refillRotationBagLocked(avoidFirstKeys: Set<String>) {
        if (poolSongs.isEmpty()) return
        val shuffled = poolSongs.toMutableList().apply { shuffle(random) }
        val avoid = if (avoidFirstKeys.isEmpty()) lastServedKeys else avoidFirstKeys
        if (avoid.isNotEmpty() && shuffled.size > avoid.size) {
            val fresh = ArrayList<SongInfo>(shuffled.size)
            val deferred = ArrayList<SongInfo>(avoid.size)
            for (song in shuffled) {
                if (songIdentityKey(song) in avoid) {
                    deferred.add(song)
                } else {
                    fresh.add(song)
                }
            }
            fresh.addAll(deferred)
            rotationBag.addAll(fresh)
        } else {
            rotationBag.addAll(shuffled)
        }
    }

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
        const val MAX_POOL_SIZE = 1000
        const val RECENT_HISTORY_LIMIT = 300
        const val WY_PAGE_SIZE = 20
        val WY_STYLE_TAG_IDS = listOf(1000, 1008, 1003, 1017)
        const val MAX_FILL_ROUNDS = 4
        const val MAX_CONSECUTIVE_EMPTY_ROUNDS = 2
    }
}
