package cn.partialy.pm.player.cache

import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheWriter
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.api.PlaybackQualityChangedException
import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import cn.partialy.pm.player.source.NoAvailableSourceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 后台整首全速缓存调度器：
 * - 歌曲起播后，跳过已有分片并将剩余字节全速写入 SimpleCache；
 * - 播放器暂停、失去音频焦点或切到后台时继续完成当前歌曲写入；
 * - 切歌、切换音质、清空列表或销毁播放器时立即取消旧任务并中断底层读取。
 */
@UnstableApi
internal class PlaybackFullCacheCoordinator(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val snapshotOf: (cacheKey: String) -> Media3CacheResourceSnapshot,
    private val executeCache: suspend (
        cacheKey: String,
        onRegisterCancel: (() -> Unit) -> Unit,
        onProgress: (contentLength: Long, bytesCached: Long, newBytesCached: Long) -> Unit,
    ) -> Unit,
    private val onSyncCatalog: (song: SongInfo, qualityKey: String) -> Unit,
    private val retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS,
) {
    constructor(
        cacheStore: Media3CacheStore,
        registry: OriginUrlRegistry,
        onSyncCatalog: (song: SongInfo, qualityKey: String) -> Unit,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS,
    ) : this(
        scope = scope,
        snapshotOf = cacheStore::snapshot,
        executeCache = { cacheKey, onRegisterCancel, onProgress ->
            val writer = cacheStore.createFullCacheWriter(
                cacheKey = cacheKey,
                registry = registry,
                progressListener = CacheWriter.ProgressListener { contentLength, bytesCached, newBytesCached ->
                    onProgress(contentLength, bytesCached, newBytesCached)
                },
            )
            onRegisterCancel { writer.cancel() }
            withContext(Dispatchers.IO) {
                writer.cache()
            }
        },
        onSyncCatalog = onSyncCatalog,
        retryDelaysMs = retryDelaysMs,
    )

    private val lock = Any()
    private var activeCacheKey: String? = null
    private var activeJob: Job? = null
    private var activeCancelHook: (() -> Unit)? = null
    private var generation: Long = 0L

    fun schedule(
        cacheKey: String,
        song: SongInfo,
        qualityKey: String,
        startDelayMs: Long = DEFAULT_START_DELAY_MS,
    ) {
        if (cacheKey.isBlank()) return
        val token: Long
        synchronized(lock) {
            if (activeCacheKey == cacheKey && activeJob?.isActive == true) {
                return
            }
            cancelLocked()
            generation += 1L
            token = generation
            activeCacheKey = cacheKey
            activeJob = scope.launch {
                runFullCache(
                    token = token,
                    cacheKey = cacheKey,
                    song = song,
                    qualityKey = qualityKey,
                    startDelayMs = startDelayMs.coerceAtLeast(0L),
                )
            }
        }
    }

    fun cancel(cacheKey: String? = null) {
        synchronized(lock) {
            if (cacheKey == null || activeCacheKey == cacheKey) {
                cancelLocked()
            }
        }
    }

    fun shutdown() {
        cancel(null)
        scope.cancel()
    }

    private fun cancelLocked() {
        generation += 1L
        val hook = activeCancelHook
        activeCancelHook = null
        activeCacheKey = null
        val job = activeJob
        activeJob = null
        runCatching { hook?.invoke() }
        job?.cancel()
    }

    private fun isTokenActive(token: Long, cacheKey: String): Boolean = synchronized(lock) {
        generation == token && activeCacheKey == cacheKey
    }

    private suspend fun runFullCache(
        token: Long,
        cacheKey: String,
        song: SongInfo,
        qualityKey: String,
        startDelayMs: Long,
    ) {
        try {
            if (startDelayMs > 0L) {
                delay(startDelayMs)
            }
            if (!isTokenActive(token, cacheKey)) return

            if (snapshotOf(cacheKey).status == PlaybackCacheStatus.READY) {
                runCatching { onSyncCatalog(song, qualityKey) }
                return
            }

            var lastSyncedBytes = 0L
            val maxAttempts = retryDelaysMs.size + 1
            for (attempt in 0 until maxAttempts) {
                if (!isTokenActive(token, cacheKey)) return
                try {
                    executeCache(
                        cacheKey,
                        { cancelFn ->
                            val shouldCancelNow = synchronized(lock) {
                                if (generation == token && activeCacheKey == cacheKey) {
                                    activeCancelHook = cancelFn
                                    false
                                } else {
                                    true
                                }
                            }
                            if (shouldCancelNow) {
                                runCatching { cancelFn() }
                            }
                        },
                        { _, bytesCached, _ ->
                            if (bytesCached - lastSyncedBytes >= PROGRESS_SYNC_INTERVAL_BYTES) {
                                lastSyncedBytes = bytesCached
                                runCatching { onSyncCatalog(song, qualityKey) }
                            }
                        },
                    )
                    if (isTokenActive(token, cacheKey)) {
                        runCatching { onSyncCatalog(song, qualityKey) }
                    }
                    return
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (!isTokenActive(token, cacheKey) || !scope.isActive) return
                    runCatching { onSyncCatalog(song, qualityKey) }
                    if (isTerminalCacheError(error)) {
                        Log.w(TAG, "Full cache aborted due to terminal error for $cacheKey", error)
                        return
                    }
                    if (attempt >= retryDelaysMs.size) {
                        Log.w(TAG, "Full cache exhausted retries for $cacheKey", error)
                        return
                    }
                    delay(retryDelaysMs[attempt])
                } finally {
                    synchronized(lock) {
                        if (generation == token) {
                            activeCancelHook = null
                        }
                    }
                }
            }
        } finally {
            synchronized(lock) {
                if (generation == token && activeCacheKey == cacheKey) {
                    activeCacheKey = null
                    activeJob = null
                    activeCancelHook = null
                }
            }
        }
    }

    private fun isTerminalCacheError(error: Throwable): Boolean =
        GuestPlaybackQuotaException.find(error) != null ||
            PlaybackQualityChangedException.find(error) != null ||
            NoAvailableSourceException.find(error) != null

    companion object {
        private const val TAG = "FullCacheCoordinator"
        const val DEFAULT_START_DELAY_MS = 350L
        private const val PROGRESS_SYNC_INTERVAL_BYTES = 1024L * 1024L
        private val DEFAULT_RETRY_DELAYS_MS = listOf(500L, 1_500L, 3_000L)
    }
}
