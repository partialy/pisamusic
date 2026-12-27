package cn.partialy.pm.network.cache

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.NoRouteToHostException
import retrofit2.HttpException
import java.util.LinkedHashMap
import javax.inject.Inject
import javax.inject.Provider
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.model.ClientRequestCachePolicy
import javax.inject.Singleton

enum class PublicCacheOperation(val policyKey: String, val ttl: Long, val maxAge: Long) {
    SONG_SEARCH("songSearch", 86400000, 604800000),
    PLAYLIST_SEARCH("playlistSearch", 86400000, 604800000),
    CATEGORIES("categories", 604800000, 2592000000),
    CATEGORY_LIST("categoryList", 43200000, 604800000),
    DAILY("daily", 86400000, 172800000),
    HOT_SEARCH("hotSearch", 1800000, 86400000),
    NEW_SONGS("newSongs", 7200000, 86400000),
    SUGGEST("suggest", 7200000, 86400000),
    RECOMMENDED("recommended", 21600000, 259200000),
    LYRICS("lyrics", 2592000000, 7776000000),
    COMMENTS("comments", 300000, 300000),
    COMMENT_REPLIES("commentReplies", 120000, 120000),
    METADATA("metadata", 604800000, 2592000000),
    PLAYLIST_DETAIL("playlistDetail", 86400000, 604800000),
    PLAYLIST_TRACKS("playlistTracks", 43200000, 604800000),
    FM_CATALOG("fmCatalog", 86400000, 604800000),
    RANKING_FAST("rankingFast", 300000, 86400000),        // 5m / maxAge 24h
    RANKING_MEDIUM("rankingMedium", 1200000, 86400000),   // 20m / maxAge 24h
    RANKING_SLOW("rankingSlow", 3600000, 604800000)       // 60m / maxAge 7d
}

@Singleton
class RequestCacheManager internal constructor(
    private val context: Context,
    private val policyProvider: () -> ClientRequestCachePolicy,
    private val databaseName: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject constructor(@ApplicationContext context: Context, config: Provider<ConfigManager>) :
        this(context, { config.get().getRuntimeBootstrapState().clientRequestCache ?: ClientRequestCachePolicy() }, "request_cache.db")
    internal fun closeForTest() { scope.cancel(); db.close() }
    private data class Entry(val payload: String, val created: Long, val expires: Long, val stale: Long, var lastTouched: Long = created)
    private val db = object : SQLiteOpenHelper(context, databaseName, null, 1) {
        init {
            setWriteAheadLoggingEnabled(true)
        }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE entries (k TEXT PRIMARY KEY, payload TEXT NOT NULL, created INTEGER NOT NULL, expires INTEGER NOT NULL, stale INTEGER NOT NULL, accessed INTEGER NOT NULL, bytes INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX entries_accessed ON entries(accessed)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            db.execSQL("DROP TABLE entries")
            onCreate(db)
        }
    }
    private var lastMaintenance = 0L
    private var writesSincePrune = 0
    private fun diskBytes(): Long {
        val file = context.getDatabasePath(databaseName)
        return listOf("", "-wal", "-shm").sumOf { java.io.File(file.path + it).length() }
    }
    private fun maintain(sql: SQLiteDatabase, force: Boolean = false) {
        val now = clock()
        if (!force && now - lastMaintenance < 60_000) return
        lastMaintenance = now
        val budget = policy().pmDiskMb.coerceIn(10, 500).toLong() * 1024 * 1024
        sql.rawQuery("PRAGMA wal_checkpoint(PASSIVE)", null).use { it.moveToFirst() }
        val free = sql.rawQuery("PRAGMA freelist_count", null).use { it.moveToFirst(); it.getLong(0) }
        val page = sql.pageSize
        if (force || free * page >= 4L * 1024 * 1024 || diskBytes() > budget) {
            sql.execSQL("VACUUM")
            sql.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
        while (diskBytes() > budget) {
            val rows = sql.delete("entries", "k IN (SELECT k FROM entries ORDER BY accessed LIMIT 100)", null)
            if (rows == 0) break
            sql.execSQL("VACUUM")
            sql.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
    }
    private val gson = Gson()
    private val memory = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var memoryBytes = 0L
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flights = mutableMapOf<String, Deferred<Any>>()
    private var generation = 0L
    private var flightSequence = 0L
    private val latestWrite = mutableMapOf<String, Long>()
    private val prefs = context.getSharedPreferences(if (databaseName == "request_cache.db") "request_cache_settings" else databaseName + "_settings", Context.MODE_PRIVATE)
    private var hits = prefs.getLong("hits", 0)
    private var misses = prefs.getLong("misses", 0)
    private var coalesced = prefs.getLong("coalesced", 0)
    private var staleHits = prefs.getLong("staleHits", 0)
    private fun persistCounters() {
        prefs.edit().putLong("hits", hits).putLong("misses", misses)
            .putLong("coalesced", coalesced).putLong("staleHits", staleHits).apply()
    }
    data class Status(val enabled: Boolean, val localEnabled: Boolean, val bytes: Long, val entries: Long, val hits: Long, val misses: Long, val coalesced: Long, val staleHits: Long)
    suspend fun status(): Status = withContext(Dispatchers.IO) {
        mutex.withLock {
            val p = policy()
            val counts = runCatching {
                db.readableDatabase.rawQuery("SELECT COALESCE(SUM(bytes),0), COUNT(*) FROM entries", null).use {
                    it.moveToFirst()
                    it.getLong(0) to it.getLong(1)
                }
            }.getOrDefault(0L to 0L)
            val local = prefs.getBoolean("enabled", true)
            Status(p.enabled && p.pmEnabled && local, local, diskBytes(), counts.second, hits, misses, coalesced, staleHits)
        }
    }
    suspend fun setEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            prefs.edit().putBoolean("enabled", enabled).apply()
            generation++
        }
    }
    private fun policy() = policyProvider()
    private fun source(namespace: String): String {
        val parts = namespace.split('|', limit = 3)
        return if (parts.first() in setOf("true", "false", "ms", "music-service", "local", "online")) parts.getOrNull(1).orEmpty() else parts.first()
    }
    private fun ttl(op: PublicCacheOperation, policy: ClientRequestCachePolicy, namespace: String): Long =
        if (op == PublicCacheOperation.DAILY) op.ttl else
            ((policy.sourceTtlSec?.get(source(namespace) + "." + op.policyKey) ?: policy.ttlSec?.get(op.policyKey))
                ?.takeIf { it in 0..7776000 }?.times(1000) ?: op.ttl)
    private fun allowed(op: PublicCacheOperation, p: ClientRequestCachePolicy, namespace: String) = p.enabled && p.pmEnabled && prefs.getBoolean("enabled", true) &&
        (if (op == PublicCacheOperation.DAILY) p.dailyEnabled && p.sourceTtlSec?.get(source(namespace) + ".daily") != 0L else ttl(op, p, namespace) > 0)
    fun canCache(operation: PublicCacheOperation, namespace: String): Boolean = allowed(operation, policy(), namespace)
    private fun expiry(op: PublicCacheOperation, created: Long, p: ClientRequestCachePolicy, namespace: String): Long =
        if (op == PublicCacheOperation.DAILY) ((created + offset) / day + 1) * day - offset else created + ttl(op, p, namespace)
    private val day = 86400000L
    private val offset = 8 * 3600000L

    private fun staleAllowed(operation: PublicCacheOperation, p: ClientRequestCachePolicy) =
        p.staleOnError && operation !in setOf(PublicCacheOperation.DAILY, PublicCacheOperation.PLAYLIST_DETAIL, PublicCacheOperation.PLAYLIST_TRACKS, PublicCacheOperation.COMMENTS, PublicCacheOperation.COMMENT_REPLIES)
    private fun isTransient(error: Throwable): Boolean =
        error is ConnectException || error is SocketTimeoutException || error is UnknownHostException ||
            error is NoRouteToHostException || (error is HttpException && error.code() in setOf(502, 503, 504)) ||
            (error is CacheHttpStatusException && error.status in setOf(502, 503, 504))

    private fun key(operation: PublicCacheOperation, namespace: String, params: List<Any?>, epoch: Int): String =
        operation.policyKey + "|" + MessageDigest.getInstance("SHA-256").digest(gson.toJson(listOf(3, epoch, operation.name, namespace, params)).toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun remember(key: String, entry: Entry) {
        memoryBytes -= memory.remove(key)?.payload?.toByteArray()?.size ?: 0
        memory[key] = entry
        memoryBytes += entry.payload.toByteArray().size
        while ((memoryBytes > 8L * 1024 * 1024 || memory.size > 5000) && memory.isNotEmpty()) {
            val oldest = memory.entries.iterator().next()
            memoryBytes -= oldest.value.payload.toByteArray().size
            memory.remove(oldest.key)
        }
    }

    private fun read(key: String): Entry? {
        memory[key]?.let { entry ->
            val now = clock()
            if (now - entry.lastTouched >= 60_000L) {
                entry.lastTouched = now
                runCatching { db.writableDatabase.execSQL("UPDATE entries SET accessed=? WHERE k=?", arrayOf<Any>(now, key)) }
            }
            return entry
        }
        return runCatching {
            val now = clock()
            val entry = db.readableDatabase.rawQuery("SELECT payload, created, expires, stale FROM entries WHERE k=?", arrayOf(key)).use {
                if (!it.moveToFirst()) null else Entry(it.getString(0), it.getLong(1), it.getLong(2), it.getLong(3))
            }
            if (entry != null) {
                db.writableDatabase.execSQL("UPDATE entries SET accessed=? WHERE k=?", arrayOf<Any>(now, key))
                entry.lastTouched = now
                remember(key, entry)
            }
            entry
        }.getOrNull()
    }

    private fun write(key: String, operation: PublicCacheOperation, payload: String, now: Long, policy: ClientRequestCachePolicy, namespace: String, negative: Boolean = false) {
        val size = payload.toByteArray().size
        if (size > 2 * 1024 * 1024) return
        val expires = if (negative) now + minOf(120000L, ttl(operation, policy, namespace)) else expiry(operation, now, policy, namespace)
        val entry = Entry(payload, now, expires, if (negative) expires else now + maxOf(operation.maxAge, ttl(operation, policy, namespace)))
        remember(key, entry)
        runCatching {
            val sql = db.writableDatabase
            sql.execSQL("INSERT OR REPLACE INTO entries VALUES(?,?,?,?,?,?,?)", arrayOf<Any>(key, payload, now, expires, entry.stale, now, size))
            writesSincePrune++
            if (writesSincePrune >= 25) {
                writesSincePrune = 0
                sql.execSQL("DELETE FROM entries WHERE stale<=?", arrayOf(now))
                sql.execSQL("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed DESC LIMIT -1 OFFSET 5000)")
                val budgetBytes = policy.pmDiskMb.coerceIn(10, 500).toLong() * 1024 * 1024
                var total = sql.rawQuery("SELECT COALESCE(SUM(bytes),0) FROM entries", null).use { it.moveToFirst(); it.getLong(0) }
                while (total > budgetBytes) {
                    sql.execSQL("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed LIMIT 100)")
                    total = sql.rawQuery("SELECT COALESCE(SUM(bytes),0) FROM entries", null).use { it.moveToFirst(); it.getLong(0) }
                }
                maintain(sql, diskBytes() > budgetBytes)
            }
        }
    }

    suspend fun <T : Any> getOrLoad(
        operation: PublicCacheOperation, namespace: String, params: List<Any?>,
        type: java.lang.reflect.Type, valid: (T) -> Boolean, loader: suspend () -> T, coalesce: Boolean = true, forceRefresh: Boolean = false, negative: (T) -> Boolean = { false }
    ): T = withContext(Dispatchers.IO) {
        val policy = policy()
        if (!allowed(operation, policy, namespace)) return@withContext loader()
        val key = key(operation, namespace, params, policy.epoch)
        val now = clock()
        val deferred = mutex.withLock {
            val flightKey = key + "|" + generation + (if (forceRefresh && operation != PublicCacheOperation.DAILY) "|refresh" else "") + (if (operation == PublicCacheOperation.DAILY) "|" + ((now + offset) / day) else "") + (if (coalesce) "" else "|private-probe|" + (++flightSequence))
            val entry = read(key)
            if ((!forceRefresh || operation == PublicCacheOperation.DAILY) && entry != null && now >= entry.created && now < expiry(operation, entry.created, policy, namespace)) {
                val decoded = runCatching { gson.fromJson<T>(entry.payload, type) }.getOrNull()
                if (decoded != null && runCatching { valid(decoded) || (negative(decoded) && now < minOf(entry.expires, entry.created + 120000L)) }.getOrDefault(false)) { hits++; persistCounters(); return@withContext decoded }
            }
            misses++; persistCounters()
            flights[flightKey]?.let { coalesced++; persistCounters(); return@withLock it }
            val refreshPrefix = key + "|" + generation + "|refresh"
            val refreshInProgress = operation != PublicCacheOperation.DAILY && !forceRefresh &&
                flights.keys.any { it == refreshPrefix || it.startsWith(refreshPrefix + "|") }
            if (refreshInProgress && coalesce) {
                flights[refreshPrefix]?.let { coalesced++; persistCounters(); return@withLock it }
            }
            val startedGeneration = generation
            val writeId = ++flightSequence
            if (!refreshInProgress) latestWrite[key] = writeId
            scope.async(context = kotlin.coroutines.coroutineContext[cn.partialy.pm.logging.trace.RequestTraceContext] ?: kotlin.coroutines.EmptyCoroutineContext, start = CoroutineStart.LAZY) {
                try {
                    val result = loader()
                    val positive = runCatching { valid(result) }.getOrDefault(false)
                    val empty = !positive && runCatching { negative(result) }.getOrDefault(false)
                    val serializedPayload = if (positive || empty) runCatching { gson.toJson(result, type) }.getOrNull() else null
                    if (positive || empty || forceRefresh) mutex.withLock {
                        // A response that crosses midnight must not populate the next day's cache.
                        val completed = clock()
                        val currentPolicy = policy()
                        if (generation == startedGeneration && latestWrite[key] == writeId && currentPolicy.epoch == policy.epoch && allowed(operation, currentPolicy, namespace) &&
                            (operation != PublicCacheOperation.DAILY || (now + offset) / day == (completed + offset) / day)) {
                            if ((positive || empty) && serializedPayload != null) runCatching { write(key, operation, serializedPayload, completed, currentPolicy, namespace, empty) }
                            else if (forceRefresh && operation in setOf(PublicCacheOperation.PLAYLIST_DETAIL, PublicCacheOperation.PLAYLIST_TRACKS)) {
                                memoryBytes -= memory.remove(key)?.payload?.toByteArray()?.size ?: 0
                                runCatching { db.writableDatabase.delete("entries", "k=?", arrayOf(key)) }
                            }
                        }
                    }
                    result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val fallback = mutex.withLock {
                        val currentPolicy = policy()
                        val time = clock()
                        if (generation != startedGeneration || currentPolicy.epoch != policy.epoch ||
                            !allowed(operation, currentPolicy, namespace) || !staleAllowed(operation, currentPolicy) ||
                            !isTransient(e) || entry == null || time < entry.created ||
                            time >= minOf(entry.stale, entry.created + maxOf(operation.maxAge, ttl(operation, currentPolicy, namespace))) ||
                            forceRefresh) null
                        else runCatching { gson.fromJson<T>(entry.payload, type) }.getOrNull()
                            ?.takeIf { runCatching { valid(it) }.getOrDefault(false) }
                            ?.also {
                                staleHits++; persistCounters()
                                if (operation != PublicCacheOperation.LYRICS && operation != PublicCacheOperation.METADATA)
                                    cn.partialy.pm.ui.message.PmMessageHost.notifyStaleRequestCache()
                            }
                    }
                    fallback ?: throw e
                } finally {
                    mutex.withLock {
                        flights.remove(flightKey)
                        if (flights.keys.none { it.startsWith(key + "|") }) latestWrite.remove(key)
                    }
                }
            }.also { flights[flightKey] = it; it.start() }
        }
        @Suppress("UNCHECKED_CAST")
        (deferred.await() as T)
    }

    suspend fun clear(operation: PublicCacheOperation? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            generation++
            if (operation == null) {
                memory.clear()
                memoryBytes = 0
                db.writableDatabase.execSQL("DELETE FROM entries")
            } else {
                val prefix = operation.policyKey + "|"
                val keys = memory.keys.filter { it.startsWith(prefix) }
                keys.forEach { memoryBytes -= memory.remove(it)?.payload?.toByteArray()?.size ?: 0 }
                db.writableDatabase.execSQL("DELETE FROM entries WHERE k LIKE ?", arrayOf(prefix + "%"))
            }
            flights.clear()
            latestWrite.clear()
            runCatching { maintain(db.writableDatabase, true) }
        }
    }

    suspend fun clearAll() = clear()

    suspend inline fun <reified T : Any> load(
        operation: PublicCacheOperation, namespace: String, params: List<Any?>,
        noinline valid: (T) -> Boolean, coalesce: Boolean = true, forceRefresh: Boolean = false, noinline negative: (T) -> Boolean = { false }, noinline loader: suspend () -> T
    ): T = getOrLoad(operation, namespace, params, object : TypeToken<T>() {}.type, valid, loader, coalesce, forceRefresh, negative)
}
