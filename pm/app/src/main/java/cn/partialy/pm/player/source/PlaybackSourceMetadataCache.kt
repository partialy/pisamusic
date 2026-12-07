package cn.partialy.pm.player.source

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.Gson
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class TrackMetadataCacheRecord(
    val cacheKey: String,
    val metadata: TrackMatchMetadata,
    val expiresAt: Long,
    val lastAccessedAt: Long,
)

data class ArtistAliasCacheRecord(
    val cacheKey: String,
    val result: ArtistAliasResult,
    val expiresAt: Long,
    val lastAccessedAt: Long,
)

interface PlaybackSourceMetadataStore {
    fun getTrack(cacheKey: String, nowMillis: Long): TrackMetadataCacheRecord?
    fun putTrack(record: TrackMetadataCacheRecord, maxEntries: Int)
    fun getArtist(cacheKey: String, nowMillis: Long): ArtistAliasCacheRecord?
    fun putArtist(record: ArtistAliasCacheRecord, maxEntries: Int)
    fun clear()
}

class InMemoryPlaybackSourceMetadataStore : PlaybackSourceMetadataStore {
    private val tracks = LinkedHashMap<String, TrackMetadataCacheRecord>(64, 0.75f, true)
    private val artists = LinkedHashMap<String, ArtistAliasCacheRecord>(64, 0.75f, true)

    @Synchronized
    override fun getTrack(cacheKey: String, nowMillis: Long): TrackMetadataCacheRecord? {
        val record = tracks[cacheKey] ?: return null
        if (record.expiresAt <= nowMillis) {
            tracks.remove(cacheKey)
            return null
        }
        val touched = record.copy(lastAccessedAt = nowMillis)
        tracks[cacheKey] = touched
        return touched
    }

    @Synchronized
    override fun putTrack(record: TrackMetadataCacheRecord, maxEntries: Int) {
        tracks[record.cacheKey] = record
        while (tracks.size > maxEntries) {
            val eldest = tracks.entries.firstOrNull()?.key ?: break
            tracks.remove(eldest)
        }
    }

    @Synchronized
    override fun getArtist(cacheKey: String, nowMillis: Long): ArtistAliasCacheRecord? {
        val record = artists[cacheKey] ?: return null
        if (record.expiresAt <= nowMillis) {
            artists.remove(cacheKey)
            return null
        }
        val touched = record.copy(lastAccessedAt = nowMillis)
        artists[cacheKey] = touched
        return touched
    }

    @Synchronized
    override fun putArtist(record: ArtistAliasCacheRecord, maxEntries: Int) {
        artists[record.cacheKey] = record
        while (artists.size > maxEntries) {
            val eldest = artists.entries.firstOrNull()?.key ?: break
            artists.remove(eldest)
        }
    }

    @Synchronized
    override fun clear() {
        tracks.clear()
        artists.clear()
    }
}

private class PlaybackSourceMetadataDbHelper(
    context: Context,
) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_TRACK (
                cache_key TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                expires_at INTEGER NOT NULL,
                last_accessed_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_track_meta_lru ON $TABLE_TRACK (last_accessed_at ASC)",
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_ARTIST (
                cache_key TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                expires_at INTEGER NOT NULL,
                last_accessed_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_artist_alias_lru ON $TABLE_ARTIST (last_accessed_at ASC)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    companion object {
        private const val DB_NAME = "playback_source_metadata.db"
        private const val DB_VERSION = 1
        const val TABLE_TRACK = "track_metadata_cache"
        const val TABLE_ARTIST = "artist_alias_cache"
    }
}

/**
 * 独立轻量 SQLite 元数据缓存；任意 SQLite 异常自动降级到内存 LRU，不阻断播放。
 */
@Singleton
class SqlitePlaybackSourceMetadataStore @Inject constructor(
    @ApplicationContext context: Context,
) : PlaybackSourceMetadataStore {
    private val dbHelper = PlaybackSourceMetadataDbHelper(context)
    private val fallbackMemory = InMemoryPlaybackSourceMetadataStore()
    private val gson = Gson()
    @Volatile
    private var degradedToMemory = false

    @Synchronized
    override fun getTrack(cacheKey: String, nowMillis: Long): TrackMetadataCacheRecord? {
        if (degradedToMemory) return fallbackMemory.getTrack(cacheKey, nowMillis)
        return runCatching {
            val db = dbHelper.writableDatabase
            val record = db.query(
                PlaybackSourceMetadataDbHelper.TABLE_TRACK,
                arrayOf("payload_json", "expires_at", "last_accessed_at"),
                "cache_key = ?",
                arrayOf(cacheKey),
                null,
                null,
                null,
            ).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val json = cursor.getString(0)
                val expiresAt = cursor.getLong(1)
                val lastAccessedAt = cursor.getLong(2)
                if (expiresAt <= nowMillis) {
                    db.delete(PlaybackSourceMetadataDbHelper.TABLE_TRACK, "cache_key = ?", arrayOf(cacheKey))
                    return@use null
                }
                val parsed = runCatching { gson.fromJson(json, TrackMatchMetadata::class.java) }.getOrNull()
                    ?: return@use null
                TrackMetadataCacheRecord(cacheKey, parsed, expiresAt, lastAccessedAt)
            } ?: return@runCatching null

            val cv = ContentValues().apply { put("last_accessed_at", nowMillis) }
            db.update(PlaybackSourceMetadataDbHelper.TABLE_TRACK, cv, "cache_key = ?", arrayOf(cacheKey))
            record.copy(lastAccessedAt = nowMillis)
        }.getOrElse {
            degradedToMemory = true
            fallbackMemory.getTrack(cacheKey, nowMillis)
        }
    }

    @Synchronized
    override fun putTrack(record: TrackMetadataCacheRecord, maxEntries: Int) {
        if (degradedToMemory) {
            fallbackMemory.putTrack(record, maxEntries)
            return
        }
        runCatching {
            val db = dbHelper.writableDatabase
            val cv = ContentValues().apply {
                put("cache_key", record.cacheKey)
                put("payload_json", gson.toJson(record.metadata))
                put("expires_at", record.expiresAt)
                put("last_accessed_at", record.lastAccessedAt)
            }
            db.insertWithOnConflict(
                PlaybackSourceMetadataDbHelper.TABLE_TRACK,
                null,
                cv,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            trimTable(db, PlaybackSourceMetadataDbHelper.TABLE_TRACK, record.lastAccessedAt, maxEntries)
        }.onFailure {
            degradedToMemory = true
            fallbackMemory.putTrack(record, maxEntries)
        }
    }

    @Synchronized
    override fun getArtist(cacheKey: String, nowMillis: Long): ArtistAliasCacheRecord? {
        if (degradedToMemory) return fallbackMemory.getArtist(cacheKey, nowMillis)
        return runCatching {
            val db = dbHelper.writableDatabase
            val record = db.query(
                PlaybackSourceMetadataDbHelper.TABLE_ARTIST,
                arrayOf("payload_json", "expires_at", "last_accessed_at"),
                "cache_key = ?",
                arrayOf(cacheKey),
                null,
                null,
                null,
            ).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val json = cursor.getString(0)
                val expiresAt = cursor.getLong(1)
                val lastAccessedAt = cursor.getLong(2)
                if (expiresAt <= nowMillis) {
                    db.delete(PlaybackSourceMetadataDbHelper.TABLE_ARTIST, "cache_key = ?", arrayOf(cacheKey))
                    return@use null
                }
                val parsed = runCatching { gson.fromJson(json, ArtistAliasResult::class.java) }.getOrNull()
                    ?: return@use null
                ArtistAliasCacheRecord(cacheKey, parsed, expiresAt, lastAccessedAt)
            } ?: return@runCatching null

            val cv = ContentValues().apply { put("last_accessed_at", nowMillis) }
            db.update(PlaybackSourceMetadataDbHelper.TABLE_ARTIST, cv, "cache_key = ?", arrayOf(cacheKey))
            record.copy(lastAccessedAt = nowMillis)
        }.getOrElse {
            degradedToMemory = true
            fallbackMemory.getArtist(cacheKey, nowMillis)
        }
    }

    @Synchronized
    override fun putArtist(record: ArtistAliasCacheRecord, maxEntries: Int) {
        if (degradedToMemory) {
            fallbackMemory.putArtist(record, maxEntries)
            return
        }
        runCatching {
            val db = dbHelper.writableDatabase
            val cv = ContentValues().apply {
                put("cache_key", record.cacheKey)
                put("payload_json", gson.toJson(record.result))
                put("expires_at", record.expiresAt)
                put("last_accessed_at", record.lastAccessedAt)
            }
            db.insertWithOnConflict(
                PlaybackSourceMetadataDbHelper.TABLE_ARTIST,
                null,
                cv,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            trimTable(db, PlaybackSourceMetadataDbHelper.TABLE_ARTIST, record.lastAccessedAt, maxEntries)
        }.onFailure {
            degradedToMemory = true
            fallbackMemory.putArtist(record, maxEntries)
        }
    }

    @Synchronized
    override fun clear() {
        fallbackMemory.clear()
        if (degradedToMemory) return
        runCatching {
            val db = dbHelper.writableDatabase
            db.delete(PlaybackSourceMetadataDbHelper.TABLE_TRACK, null, null)
            db.delete(PlaybackSourceMetadataDbHelper.TABLE_ARTIST, null, null)
        }.onFailure {
            degradedToMemory = true
        }
    }

    private fun trimTable(db: SQLiteDatabase, table: String, nowMillis: Long, maxEntries: Int) {
        db.delete(table, "expires_at <= ?", arrayOf(nowMillis.toString()))
        val count = db.rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
        if (count > maxEntries) {
            val excess = count - maxEntries
            db.execSQL(
                "DELETE FROM $table WHERE cache_key IN (SELECT cache_key FROM $table ORDER BY last_accessed_at ASC LIMIT ?)",
                arrayOf(excess),
            )
        }
    }
}

class PlaybackSourceMetadataCache @Inject constructor(
    private val store: PlaybackSourceMetadataStore,
) {
    private val failureCache = LinkedHashMap<String, Pair<String, Long>>(64, 0.75f, true)

    fun readTrack(
        source: String,
        routeFingerprint: String,
        canonicalHash: String,
        accountScope: String = "anonymous",
        nowMillis: Long = System.currentTimeMillis(),
    ): TrackMatchMetadata? {
        val key = trackKey(source, routeFingerprint, canonicalHash, accountScope)
        return store.getTrack(key, nowMillis)?.metadata
    }

    fun writeTrack(
        source: String,
        routeFingerprint: String,
        canonicalHash: String,
        metadata: TrackMatchMetadata,
        accountScope: String = "anonymous",
        nowMillis: Long = System.currentTimeMillis(),
        ttlMs: Long = TRACK_TTL_MS,
    ) {
        val key = trackKey(source, routeFingerprint, canonicalHash, accountScope)
        store.putTrack(
            TrackMetadataCacheRecord(
                cacheKey = key,
                metadata = metadata,
                expiresAt = nowMillis + ttlMs.coerceAtLeast(1_000L),
                lastAccessedAt = nowMillis,
            ),
            maxEntries = MAX_TRACK_ENTRIES,
        )
    }

    fun readArtist(
        source: String,
        routeFingerprint: String,
        authorId: String,
        accountScope: String = "anonymous",
        nowMillis: Long = System.currentTimeMillis(),
    ): ArtistAliasResult? {
        val key = artistKey(source, routeFingerprint, authorId, accountScope)
        return store.getArtist(key, nowMillis)?.result
    }

    fun writeArtist(
        source: String,
        routeFingerprint: String,
        authorId: String,
        result: ArtistAliasResult,
        accountScope: String = "anonymous",
        nowMillis: Long = System.currentTimeMillis(),
        ttlMs: Long = ARTIST_TTL_MS,
    ) {
        val key = artistKey(source, routeFingerprint, authorId, accountScope)
        store.putArtist(
            ArtistAliasCacheRecord(
                cacheKey = key,
                result = result,
                expiresAt = nowMillis + ttlMs.coerceAtLeast(1_000L),
                lastAccessedAt = nowMillis,
            ),
            maxEntries = MAX_ARTIST_ENTRIES,
        )
    }

    @Synchronized
    fun readFailure(
        failureKey: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): String? {
        val entry = failureCache[failureKey] ?: return null
        if (entry.second <= nowMillis) {
            failureCache.remove(failureKey)
            return null
        }
        return entry.first
    }

    @Synchronized
    fun writeFailure(
        failureKey: String,
        reason: String,
        nowMillis: Long = System.currentTimeMillis(),
        ttlMs: Long = FAILURE_TTL_MS,
    ) {
        failureCache[failureKey] = reason to (nowMillis + ttlMs.coerceAtLeast(1_000L))
        while (failureCache.size > MAX_FAILURE_ENTRIES) {
            val eldest = failureCache.entries.firstOrNull()?.key ?: break
            failureCache.remove(eldest)
        }
    }

    fun clear() {
        synchronized(this) { failureCache.clear() }
        store.clear()
    }

    private fun trackKey(
        source: String,
        routeFingerprint: String,
        canonicalHash: String,
        accountScope: String,
    ): String = "$SCHEMA_VERSION|${source.lowercase(Locale.ROOT)}|$accountScope|$routeFingerprint|${canonicalHash.lowercase(Locale.ROOT)}"

    private fun artistKey(
        source: String,
        routeFingerprint: String,
        authorId: String,
        accountScope: String,
    ): String = "$SCHEMA_VERSION|${source.lowercase(Locale.ROOT)}|$accountScope|$routeFingerprint|${authorId.trim()}"

    companion object {
        const val SCHEMA_VERSION = 2
        const val MAX_TRACK_ENTRIES = 2048
        const val MAX_ARTIST_ENTRIES = 1024
        const val MAX_FAILURE_ENTRIES = 512
        const val TRACK_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val ARTIST_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val FAILURE_TTL_MS = 60L * 1000L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackSourceMetadataCacheModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackSourceMetadataStore(
        impl: SqlitePlaybackSourceMetadataStore,
    ): PlaybackSourceMetadataStore
}
