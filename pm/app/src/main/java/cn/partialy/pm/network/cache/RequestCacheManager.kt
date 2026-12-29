package cn.partialy.pm.network.cache

import android.content.Context
import cn.partialy.pm.logging.trace.RequestTraceContext
import cn.partialy.pm.model.ClientRequestCachePolicy
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.ui.message.PmMessageHost
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.coroutineContext

@Singleton
class RequestCacheManager internal constructor(
    private val context: Context,
    private val policyProvider: () -> ClientRequestCachePolicy,
    private val databaseName: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val staleNotifier: (PublicCacheOperation) -> Unit = { operation ->
        if (operation != PublicCacheOperation.LYRICS && operation != PublicCacheOperation.METADATA) {
            PmMessageHost.notifyStaleRequestCache()
        }
    },
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        config: Provider<ConfigManager>,
    ) : this(
        context = context,
        policyProvider = { config.get().getRuntimeBootstrapState().clientRequestCache ?: ClientRequestCachePolicy() },
        databaseName = DEFAULT_DB_NAME,
    )

    private val gson = Gson()
    private val l1 = MemoryJsonCache()
    private val l2 = SqliteJsonCacheStore(context, databaseName)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 轻量 flight / generation 锁，不与 L1 命中或 SQLite 清理互相阻塞。
    private val flightMutex = Mutex()
    private val maintenanceMutex = Mutex()
    private val flights = mutableMapOf<String, Deferred<Any>>()
    private val latestWrite = mutableMapOf<String, Long>()
    private val generation = AtomicLong(0L)
    private var flightSequence = 0L

    private val prefs = context.getSharedPreferences(
        if (databaseName == DEFAULT_DB_NAME) "request_cache_settings" else "${databaseName}_settings",
        Context.MODE_PRIVATE,
    )
    private val hits = AtomicLong(prefs.getLong(KEY_HITS, 0L))
    private val misses = AtomicLong(prefs.getLong(KEY_MISSES, 0L))
    private val coalesced = AtomicLong(prefs.getLong(KEY_COALESCED, 0L))
    private val staleHits = AtomicLong(prefs.getLong(KEY_STALE_HITS, 0L))
    private val flushScheduled = AtomicBoolean(false)

    data class Status(
        val enabled: Boolean,
        val localEnabled: Boolean,
        val bytes: Long,
        val entries: Long,
        val hits: Long,
        val misses: Long,
        val coalesced: Long,
        val staleHits: Long,
    )

    private fun policy(): ClientRequestCachePolicy = policyProvider()
    private fun localEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun currentCleanupIntervalMinutes(): Int =
        policy().cleanupIntervalMin
            .takeIf { it > 0 }
            ?.coerceIn(
                RequestCachePolicyResolver.MIN_CLEANUP_INTERVAL_MIN,
                RequestCachePolicyResolver.MAX_CLEANUP_INTERVAL_MIN,
            )
            ?: RequestCachePolicyResolver.DEFAULT_CLEANUP_INTERVAL_MIN

    private fun scheduleMetadataFlush() {
        if (!flushScheduled.compareAndSet(false, true)) return
        scope.launch {
            delay(FLUSH_DEBOUNCE_MS)
            flushScheduled.set(false)
            flushPendingMetadata()
        }
    }

    private fun persistCountersNow() {
        prefs.edit()
            .putLong(KEY_HITS, hits.get())
            .putLong(KEY_MISSES, misses.get())
            .putLong(KEY_COALESCED, coalesced.get())
            .putLong(KEY_STALE_HITS, staleHits.get())
            .apply()
    }

    fun flushPendingMetadata() {
        persistCountersNow()
        val updates = l1.snapshotAndResetTouches()
        if (updates.isNotEmpty()) {
            l2.flushTouches(updates)
        }
    }

    suspend fun status(): Status = withContext(Dispatchers.IO) {
        val p = policy()
        val local = localEnabled()
        val counts = l2.counts()
        Status(
            enabled = p.enabled && p.pmEnabled && local,
            localEnabled = local,
            bytes = l2.diskBytes(),
            entries = counts.second,
            hits = hits.get(),
            misses = misses.get(),
            coalesced = coalesced.get(),
            staleHits = staleHits.get(),
        )
    }

    suspend fun setEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        flightMutex.withLock {
            prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
            generation.incrementAndGet()
        }
    }

    fun canCache(operation: PublicCacheOperation, namespace: String, source: String? = null): Boolean =
        RequestCachePolicyResolver.isAllowed(operation, policy(), localEnabled(), namespace, source)

    /**
     * 启动时后台异步加载热点缓存（L2 -> L1），不覆盖运行期已写入的新条目。
     */
    suspend fun warmupHotEntries(): Int = withContext(Dispatchers.IO) {
        val p = policy()
        if (!p.enabled || !p.pmEnabled || !localEnabled()) return@withContext 0
        val hotEntries = l2.loadHotEntries(clock())
        var loaded = 0
        for (entry in hotEntries) {
            if (l1.putIfAbsent(entry)) loaded++
        }
        loaded
    }

    /**
     * 清理 L1 内存与 L2 SQLite 中已过期的数据，并按磁盘配额裁剪。
     * 非强制模式下按服务端/默认 cleanupIntervalMin（默认 120 分钟）节流。
     */
    suspend fun runMaintenance(force: Boolean = false) = withContext(Dispatchers.IO) {
        maintenanceMutex.withLock {
            val now = clock()
            val p = policy()
            val lastCleanup = prefs.getLong(KEY_LAST_CLEANUP_AT, 0L)
            val intervalMs = RequestCachePolicyResolver.cleanupIntervalMs(p)
            if (!force && lastCleanup > 0L && now >= lastCleanup && now - lastCleanup < intervalMs) {
                return@withLock
            }
            flushPendingMetadata()
            val opsByKey = PublicCacheOperation.entries.associateBy { it.policyKey }
            l1.evictExpired(now) { opKey ->
                val op = opsByKey[opKey]
                op != null && RequestCachePolicyResolver.isStaleAllowed(op, p)
            }
            l2.cleanupExpiredAndTrim(
                nowMs = now,
                budgetBytes = RequestCachePolicyResolver.diskBudgetBytes(p),
                forceVacuum = force,
            )
            prefs.edit().putLong(KEY_LAST_CLEANUP_AT, now).apply()
        }
    }

    /**
     * 同步读取 L1/L2 缓存的 JSON payload（仅限轻量配置类如发现页首屏兜底使用）。
     */
    internal fun <T : Any> peekCached(
        operation: PublicCacheOperation,
        namespace: String,
        params: List<Any?>,
        type: java.lang.reflect.Type,
        source: String? = null,
    ): T? {
        val p = policy()
        if (!RequestCachePolicyResolver.isAllowed(operation, p, localEnabled(), namespace, source)) return null
        val key = buildKey(operation, namespace, params, p.epoch)
        val now = clock()
        val entry = readTwoLevel(key, now) ?: return null
        val expiry = RequestCachePolicyResolver.resolveExpiryMs(operation, entry.createdAt, p, namespace, source)
        if (now < entry.createdAt || now >= expiry) return null
        return runCatching { gson.fromJson<T>(entry.payload, type) }.getOrNull()
    }

    internal inline fun <reified T : Any> peek(
        operation: PublicCacheOperation,
        namespace: String,
        params: List<Any?>,
        source: String? = null,
    ): T? = peekCached(operation, namespace, params, object : TypeToken<T>() {}.type, source)

    suspend fun <T : Any> getOrLoad(
        operation: PublicCacheOperation,
        namespace: String,
        params: List<Any?>,
        type: java.lang.reflect.Type,
        valid: (T) -> Boolean,
        loader: suspend () -> T,
        coalesce: Boolean = true,
        forceRefresh: Boolean = false,
        negative: (T) -> Boolean = { false },
        source: String? = null,
    ): T = withContext(Dispatchers.IO) {
        val policy = policy()
        val resolvedSource = RequestCachePolicyResolver.resolveSource(namespace, source)
        if (!RequestCachePolicyResolver.isAllowed(operation, policy, localEnabled(), namespace, resolvedSource)) {
            return@withContext loader()
        }
        val key = buildKey(operation, namespace, params, policy.epoch)
        val now = clock()

        // 1. 先走无阻塞 L1 命中检查；未命中再读 L2 并回填 L1。
        val entry = readTwoLevel(key, now)
        if ((!forceRefresh || operation == PublicCacheOperation.DAILY) && entry != null) {
            val expiry = RequestCachePolicyResolver.resolveExpiryMs(operation, entry.createdAt, policy, namespace, resolvedSource)
            if (now >= entry.createdAt && now < expiry) {
                val decoded = runCatching { gson.fromJson<T>(entry.payload, type) }.getOrNull()
                val ok = decoded != null && runCatching {
                    valid(decoded) ||
                        (negative(decoded) && now < minOf(entry.expiresAt, entry.createdAt + RequestCachePolicyResolver.MAX_NEGATIVE_CACHE_MS))
                }.getOrDefault(false)
                if (ok) {
                    hits.incrementAndGet()
                    scheduleMetadataFlush()
                    return@withContext decoded!!
                }
            }
        }

        // 2. Single-flight 并发合并与防旧响应回写。
        val deferred = flightMutex.withLock {
            val currentGen = generation.get()
            val flightKey = buildFlightKey(key, currentGen, operation, forceRefresh, now, coalesce)
            misses.incrementAndGet()
            scheduleMetadataFlush()

            flights[flightKey]?.let {
                coalesced.incrementAndGet()
                return@withLock it
            }

            val refreshPrefix = "$key|$currentGen|refresh"
            val refreshInProgress = operation != PublicCacheOperation.DAILY && !forceRefresh &&
                flights.keys.any { it == refreshPrefix || it.startsWith("$refreshPrefix|") }
            if (refreshInProgress && coalesce) {
                flights[refreshPrefix]?.let {
                    coalesced.incrementAndGet()
                    return@withLock it
                }
            }

            val writeId = ++flightSequence
            if (!refreshInProgress) latestWrite[key] = writeId

            scope.async(
                context = coroutineContext[RequestTraceContext] ?: EmptyCoroutineContext,
                start = CoroutineStart.LAZY,
            ) {
                try {
                    val result = loader()
                    val positive = runCatching { valid(result) }.getOrDefault(false)
                    val empty = !positive && runCatching { negative(result) }.getOrDefault(false)
                    val payload = if (positive || empty) runCatching { gson.toJson(result, type) }.getOrNull() else null
                    if (positive || empty || forceRefresh) {
                        val completed = clock()
                        val currentPolicy = policy()
                        val stillValid = flightMutex.withLock {
                            generation.get() == currentGen &&
                                latestWrite[key] == writeId &&
                                currentPolicy.epoch == policy.epoch &&
                                RequestCachePolicyResolver.isAllowed(operation, currentPolicy, localEnabled(), namespace, resolvedSource) &&
                                (operation != PublicCacheOperation.DAILY ||
                                    RequestCachePolicyResolver.shanghaiDayIndex(now) == RequestCachePolicyResolver.shanghaiDayIndex(completed))
                        }
                        if (stillValid) {
                            if ((positive || empty) && payload != null) {
                                writeTwoLevel(
                                    key = key,
                                    operation = operation,
                                    source = resolvedSource,
                                    payload = payload,
                                    nowMs = completed,
                                    policy = currentPolicy,
                                    namespace = namespace,
                                    negative = empty,
                                )
                            } else if (forceRefresh && operation in setOf(PublicCacheOperation.PLAYLIST_DETAIL, PublicCacheOperation.PLAYLIST_TRACKS)) {
                                l1.remove(key)
                                l2.delete(key)
                            }
                        }
                    }
                    result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val fallback = resolveStaleFallback<T>(
                        operation = operation,
                        type = type,
                        valid = valid,
                        error = e,
                        entry = entry,
                        startedGen = currentGen,
                        startedEpoch = policy.epoch,
                        namespace = namespace,
                        source = resolvedSource,
                        forceRefresh = forceRefresh,
                    )
                    fallback ?: throw e
                } finally {
                    flightMutex.withLock {
                        flights.remove(flightKey)
                        if (flights.keys.none { it.startsWith("$key|") }) {
                            latestWrite.remove(key)
                        }
                    }
                }
            }.also {
                flights[flightKey] = it
                it.start()
            }
        }

        @Suppress("UNCHECKED_CAST")
        (deferred.await() as T)
    }

    suspend fun clear(operation: PublicCacheOperation? = null) = withContext(Dispatchers.IO) {
        flightMutex.withLock {
            generation.incrementAndGet()
            flights.clear()
            latestWrite.clear()
        }
        val budget = RequestCachePolicyResolver.diskBudgetBytes(policy())
        if (operation == null) {
            l1.clear()
            l2.clear(null, budget)
        } else {
            l1.removeByOperation(operation.policyKey)
            l2.clear(operation.policyKey, budget)
        }
        persistCountersNow()
    }

    suspend fun clearAll() = clear()

    suspend inline fun <reified T : Any> load(
        operation: PublicCacheOperation,
        namespace: String,
        params: List<Any?>,
        noinline valid: (T) -> Boolean,
        coalesce: Boolean = true,
        forceRefresh: Boolean = false,
        noinline negative: (T) -> Boolean = { false },
        source: String? = null,
        noinline loader: suspend () -> T,
    ): T = getOrLoad(
        operation = operation,
        namespace = namespace,
        params = params,
        type = object : TypeToken<T>() {}.type,
        valid = valid,
        loader = loader,
        coalesce = coalesce,
        forceRefresh = forceRefresh,
        negative = negative,
        source = source,
    )

    internal fun closeForTest() {
        flushPendingMetadata()
        scope.cancel()
        l2.close()
    }

    private fun readTwoLevel(key: String, nowMs: Long): CachedJsonEntry? {
        l1.get(key, nowMs)?.let { return it }
        val disk = l2.read(key) ?: return null
        disk.lastAccessedAt = nowMs
        disk.pendingHits = 1
        l1.put(disk)
        return disk
    }

    private fun writeTwoLevel(
        key: String,
        operation: PublicCacheOperation,
        source: String,
        payload: String,
        nowMs: Long,
        policy: ClientRequestCachePolicy,
        namespace: String,
        negative: Boolean,
    ) {
        val bytes = payload.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_ENTRY_BYTES) return
        val ttlMs = RequestCachePolicyResolver.resolveTtlMs(operation, policy, namespace, source)
        val expiresAt = if (negative) {
            nowMs + minOf(RequestCachePolicyResolver.MAX_NEGATIVE_CACHE_MS, ttlMs)
        } else {
            RequestCachePolicyResolver.resolveExpiryMs(operation, nowMs, policy, namespace, source)
        }
        val staleUntil = if (negative) {
            expiresAt
        } else {
            RequestCachePolicyResolver.resolveStaleUntilMs(operation, nowMs, policy, namespace, source)
        }
        val entry = CachedJsonEntry(
            key = key,
            opKey = operation.policyKey,
            source = source,
            payload = payload,
            byteSize = bytes,
            createdAt = nowMs,
            expiresAt = expiresAt,
            staleUntil = staleUntil,
            preloadable = operation.preloadable && !negative,
            lastAccessedAt = nowMs,
        )
        l1.put(entry)
        l2.write(entry)
    }

    private fun <T : Any> resolveStaleFallback(
        operation: PublicCacheOperation,
        type: java.lang.reflect.Type,
        valid: (T) -> Boolean,
        error: Throwable,
        entry: CachedJsonEntry?,
        startedGen: Long,
        startedEpoch: Int,
        namespace: String,
        source: String,
        forceRefresh: Boolean,
    ): T? {
        val currentPolicy = policy()
        val time = clock()
        if (forceRefresh ||
            entry == null ||
            generation.get() != startedGen ||
            currentPolicy.epoch != startedEpoch ||
            !RequestCachePolicyResolver.isAllowed(operation, currentPolicy, localEnabled(), namespace, source) ||
            !RequestCachePolicyResolver.isStaleAllowed(operation, currentPolicy) ||
            !isTransient(error)
        ) {
            return null
        }
        val maxStale = minOf(
            entry.staleUntil,
            RequestCachePolicyResolver.resolveStaleUntilMs(operation, entry.createdAt, currentPolicy, namespace, source),
        )
        if (time < entry.createdAt || time >= maxStale) return null
        return runCatching { gson.fromJson<T>(entry.payload, type) }.getOrNull()
            ?.takeIf { runCatching { valid(it) }.getOrDefault(false) }
            ?.also {
                staleHits.incrementAndGet()
                scheduleMetadataFlush()
                staleNotifier(operation)
            }
    }

    private fun buildFlightKey(
        key: String,
        currentGen: Long,
        operation: PublicCacheOperation,
        forceRefresh: Boolean,
        nowMs: Long,
        coalesce: Boolean,
    ): String = buildString {
        append(key).append('|').append(currentGen)
        if (forceRefresh && operation != PublicCacheOperation.DAILY) append("|refresh")
        if (operation == PublicCacheOperation.DAILY) {
            append('|').append(RequestCachePolicyResolver.shanghaiDayIndex(nowMs))
        }
        if (!coalesce) append("|private-probe|").append(++flightSequence)
    }

    private fun buildKey(
        operation: PublicCacheOperation,
        namespace: String,
        params: List<Any?>,
        epoch: Int,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(gson.toJson(listOf(3, epoch, operation.name, namespace, params)).toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it.toInt() and 255) }
        return "${operation.policyKey}|$hex"
    }

    private fun isTransient(error: Throwable): Boolean =
        error is ConnectException ||
            error is SocketTimeoutException ||
            error is UnknownHostException ||
            error is NoRouteToHostException ||
            (error is HttpException && error.code() in TRANSIENT_HTTP_CODES) ||
            (error is CacheHttpStatusException && error.status in TRANSIENT_HTTP_CODES)

    companion object {
        const val DEFAULT_DB_NAME = "request_cache.db"
        private const val MAX_ENTRY_BYTES = 2 * 1024 * 1024
        private const val FLUSH_DEBOUNCE_MS = 30_000L
        private const val KEY_ENABLED = "enabled"
        private const val KEY_HITS = "hits"
        private const val KEY_MISSES = "misses"
        private const val KEY_COALESCED = "coalesced"
        private const val KEY_STALE_HITS = "staleHits"
        private const val KEY_LAST_CLEANUP_AT = "last_cleanup_at"
        private val TRANSIENT_HTTP_CODES = setOf(502, 503, 504)
    }
}
