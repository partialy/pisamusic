package cn.partialy.pm.network.cache

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * L2 专用 SQLite JSON 缓存存储（request_cache.db Schema V2）。
 * 开启 WAL 与 INCREMENTAL auto_vacuum；常规写路径不触发阻塞性全库 VACUUM。
 */
internal class SqliteJsonCacheStore(
    private val context: Context,
    private val databaseName: String,
) {
    private val helper = object : SQLiteOpenHelper(context, databaseName, null, DB_VERSION) {
        init {
            setWriteAheadLoggingEnabled(true)
        }

        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            runCatching {
                db.rawQuery("PRAGMA auto_vacuum = INCREMENTAL", null).use { it.moveToFirst() }
            }
        }

        override fun onCreate(db: SQLiteDatabase) {
            createSchema(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // 请求缓存为可再生公共数据，升级 V2 时安全重建表与索引。
            db.execSQL("DROP TABLE IF EXISTS entries")
            createSchema(db)
        }

        private fun createSchema(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE entries (
                    k TEXT PRIMARY KEY,
                    op_key TEXT NOT NULL,
                    source TEXT NOT NULL,
                    payload TEXT NOT NULL,
                    created INTEGER NOT NULL,
                    expires INTEGER NOT NULL,
                    stale INTEGER NOT NULL,
                    accessed INTEGER NOT NULL,
                    hit_count INTEGER NOT NULL DEFAULT 1,
                    preloadable INTEGER NOT NULL DEFAULT 0,
                    bytes INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_entries_accessed ON entries(accessed)")
            db.execSQL("CREATE INDEX idx_entries_stale ON entries(stale)")
            db.execSQL("CREATE INDEX idx_entries_op_source ON entries(op_key, source)")
            db.execSQL("CREATE INDEX idx_entries_hot ON entries(preloadable, hit_count DESC, accessed DESC)")
        }
    }

    fun read(key: String): CachedJsonEntry? = runCatching {
        helper.readableDatabase.rawQuery(
            """
            SELECT k, op_key, source, payload, bytes, created, expires, stale, accessed, preloadable
            FROM entries WHERE k = ?
            """.trimIndent(),
            arrayOf(key),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            CachedJsonEntry(
                key = cursor.getString(0),
                opKey = cursor.getString(1),
                source = cursor.getString(2),
                payload = cursor.getString(3),
                byteSize = cursor.getInt(4),
                createdAt = cursor.getLong(5),
                expiresAt = cursor.getLong(6),
                staleUntil = cursor.getLong(7),
                lastAccessedAt = cursor.getLong(8),
                preloadable = cursor.getInt(9) != 0,
            )
        }
    }.getOrNull()

    fun write(entry: CachedJsonEntry) {
        runCatching {
            val sql = helper.writableDatabase
            sql.execSQL(
                """
                INSERT INTO entries(k, op_key, source, payload, created, expires, stale, accessed, hit_count, preloadable, bytes)
                VALUES(?,?,?,?,?,?,?,?,1,?,?)
                ON CONFLICT(k) DO UPDATE SET
                    op_key = excluded.op_key,
                    source = excluded.source,
                    payload = excluded.payload,
                    created = excluded.created,
                    expires = excluded.expires,
                    stale = excluded.stale,
                    accessed = excluded.accessed,
                    hit_count = hit_count + 1,
                    preloadable = excluded.preloadable,
                    bytes = excluded.bytes
                """.trimIndent(),
                arrayOf<Any>(
                    entry.key,
                    entry.opKey,
                    entry.source,
                    entry.payload,
                    entry.createdAt,
                    entry.expiresAt,
                    entry.staleUntil,
                    entry.lastAccessedAt,
                    if (entry.preloadable) 1 else 0,
                    entry.byteSize,
                ),
            )
        }
    }

    fun delete(key: String) {
        runCatching {
            helper.writableDatabase.delete("entries", "k = ?", arrayOf(key))
        }
    }

    fun flushTouches(updates: List<CacheTouchUpdate>) {
        if (updates.isEmpty()) return
        runCatching {
            val sql = helper.writableDatabase
            sql.beginTransactionNonExclusive()
            try {
                for (update in updates) {
                    sql.execSQL(
                        "UPDATE entries SET accessed = MAX(accessed, ?), hit_count = hit_count + ? WHERE k = ?",
                        arrayOf<Any>(update.lastAccessedAt, update.hitDelta, update.key),
                    )
                }
                sql.setTransactionSuccessful()
            } finally {
                sql.endTransaction()
            }
        }
    }

    fun loadHotEntries(
        nowMs: Long,
        maxEntries: Int = HOT_PRELOAD_MAX_ENTRIES,
        maxBytes: Long = HOT_PRELOAD_MAX_BYTES,
    ): List<CachedJsonEntry> = runCatching {
        val result = ArrayList<CachedJsonEntry>()
        var totalBytes = 0L
        helper.readableDatabase.rawQuery(
            """
            SELECT k, op_key, source, payload, bytes, created, expires, stale, accessed, preloadable
            FROM entries
            WHERE preloadable = 1 AND expires > ?
            ORDER BY hit_count DESC, accessed DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(nowMs.toString(), maxEntries.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val byteSize = cursor.getInt(4)
                if (result.isNotEmpty() && totalBytes + byteSize > maxBytes) break
                totalBytes += byteSize
                result.add(
                    CachedJsonEntry(
                        key = cursor.getString(0),
                        opKey = cursor.getString(1),
                        source = cursor.getString(2),
                        payload = cursor.getString(3),
                        byteSize = byteSize,
                        createdAt = cursor.getLong(5),
                        expiresAt = cursor.getLong(6),
                        staleUntil = cursor.getLong(7),
                        lastAccessedAt = cursor.getLong(8),
                        preloadable = cursor.getInt(9) != 0,
                    ),
                )
            }
        }
        result
    }.getOrDefault(emptyList())

    fun cleanupExpiredAndTrim(
        nowMs: Long,
        budgetBytes: Long,
        forceVacuum: Boolean = false,
        maxEntries: Int = MAX_DISK_ENTRIES,
    ) {
        runCatching {
            val sql = helper.writableDatabase
            sql.delete("entries", "stale <= ?", arrayOf(nowMs.toString()))
            sql.execSQL(
                "DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed DESC LIMIT -1 OFFSET ?)",
                arrayOf(maxEntries),
            )
            var totalBytes = totalPayloadBytes(sql)
            while (totalBytes > budgetBytes) {
                val deleted = sql.delete(
                    "entries",
                    "k IN (SELECT k FROM entries ORDER BY accessed ASC LIMIT 100)",
                    null,
                )
                if (deleted == 0) break
                totalBytes = totalPayloadBytes(sql)
            }
            sql.rawQuery("PRAGMA wal_checkpoint(PASSIVE)", null).use { it.moveToFirst() }
            if (forceVacuum || diskBytes() > budgetBytes) {
                sql.execSQL("VACUUM")
                sql.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            } else {
                sql.rawQuery("PRAGMA incremental_vacuum(256)", null).use { it.moveToFirst() }
            }
        }
    }

    fun clear(opKey: String? = null, budgetBytes: Long) {
        val sql = helper.writableDatabase
        if (opKey == null) {
            sql.execSQL("DELETE FROM entries")
        } else {
            sql.delete("entries", "op_key = ?", arrayOf(opKey))
        }
        runCatching {
            sql.execSQL("VACUUM")
            sql.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
        if (diskBytes() > budgetBytes) {
            cleanupExpiredAndTrim(Long.MIN_VALUE, budgetBytes, forceVacuum = true)
        }
    }

    fun counts(): Pair<Long, Long> = runCatching {
        helper.readableDatabase.rawQuery("SELECT COALESCE(SUM(bytes),0), COUNT(*) FROM entries", null).use {
            it.moveToFirst()
            it.getLong(0) to it.getLong(1)
        }
    }.getOrDefault(0L to 0L)

    fun diskBytes(): Long {
        val file = context.getDatabasePath(databaseName)
        return listOf("", "-wal", "-shm").sumOf { File(file.path + it).length() }
    }

    fun close() {
        runCatching { helper.close() }
    }

    private fun totalPayloadBytes(sql: SQLiteDatabase): Long =
        sql.rawQuery("SELECT COALESCE(SUM(bytes),0) FROM entries", null).use {
            it.moveToFirst()
            it.getLong(0)
        }

    companion object {
        const val DB_VERSION = 2
        const val MAX_DISK_ENTRIES = 5000
        const val HOT_PRELOAD_MAX_ENTRIES = 60
        const val HOT_PRELOAD_MAX_BYTES = 2L * 1024L * 1024L
    }
}
