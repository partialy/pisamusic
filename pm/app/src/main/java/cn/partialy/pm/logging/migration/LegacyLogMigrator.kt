package cn.partialy.pm.logging.migration

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogEvent
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.crash.CrashSpool
import cn.partialy.pm.logging.crash.CrashSpoolRecord
import cn.partialy.pm.logging.db.LogDbOpenHelper
import cn.partialy.pm.logging.db.LogEventDao
import cn.partialy.pm.logging.privacy.LogSanitizer
import cn.partialy.pm.logging.writer.LogDispatcher
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 启动后在单 writer 线程串行执行：
 * 1. 导入 CrashSpool 应急崩溃记录至 `pm_logs.db`（`playback_fault_logs` + `log_events`），确认 commit 后删除 spool 文件。
 * 2. 以只读方式从旧库 `pm_local_music.db` 幂等复制四张旧诊断表（绝不修改/删除旧表）。
 */
class LegacyLogMigrator(
    private val context: Context,
    private val logDbHelper: LogDbOpenHelper,
    private val logEventDao: LogEventDao,
    private val dispatcher: LogDispatcher,
    private val crashSpool: CrashSpool,
    private val appVersion: String,
) {
    private val legacyTables = listOf("playback_fault_logs", "playback_fault_state", "playback_diagnostic_events", "playback_source_traces")
    private val started = AtomicBoolean(false)
    private val readyLatch = CountDownLatch(1)

    fun startAsync() {
        if (!started.compareAndSet(false, true)) return
        val scheduled = dispatcher.enqueueMaintenance("legacy_log_migration") {
            try {
                importCrashSpoolSync()
                migrateLegacyTablesSync()
            } finally {
                readyLatch.countDown()
            }
        }
        if (!scheduled) {
            readyLatch.countDown()
        }
    }

    fun awaitReady(timeoutMs: Long = 2000L): Boolean {
        startAsync()
        return runCatching {
            readyLatch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }

    internal fun clearLegacySources() {
        crashSpool.clear()
        val sourceFile = context.getDatabasePath(LocalMusicDbOpenHelper.DB_NAME)
        if (!sourceFile.isFile) return
        SQLiteDatabase.openDatabase(sourceFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.beginTransaction()
            try {
                legacyTables.filter { tableExists(db, it) }.forEach { table ->
                    db.delete(table, null, null)
                    check(queryCount(db, table) == 0L)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    internal fun importCrashSpoolSync() {
        val pending = crashSpool.readPending()
        if (pending.isEmpty()) return

        val db = logDbHelper.writableDatabase
        for (record in pending) {
            val committed = runCatching {
                db.beginTransaction()
                try {
                    val faultValues = record.toFaultContentValues()
                    db.insertWithOnConflict(
                        "playback_fault_logs",
                        null,
                        faultValues,
                        SQLiteDatabase.CONFLICT_IGNORE,
                    )
                    val logEvent = record.toLogEvent(appVersion)
                    logEventDao.insertBatch(db, listOf(logEvent))
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                true
            }.getOrDefault(false)

            if (committed) {
                crashSpool.delete(record.eventId)
            }
        }
    }

    internal fun migrateLegacyTablesSync() {
        val targetDb = logDbHelper.writableDatabase
        if (areAllMigrationsCompleted(targetDb)) return

        val legacyDbFile = context.getDatabasePath(LocalMusicDbOpenHelper.DB_NAME)
        if (!legacyDbFile.isFile) return

        val sourceDb = runCatching {
            SQLiteDatabase.openDatabase(
                legacyDbFile.path,
                null,
                SQLiteDatabase.OPEN_READONLY,
            )
        }.getOrNull() ?: return

        try {
            if (legacyTables.none { tableExists(sourceDb, it) && queryCount(sourceDb, it) > 0 }) return
            migrateFaultState(sourceDb, targetDb)
            migrateFaultLogs(sourceDb, targetDb)
            migrateDiagnosticEvents(sourceDb, targetDb)
            migrateSourceTraces(sourceDb, targetDb)
        } finally {
            runCatching { sourceDb.close() }
        }
    }

    private fun areAllMigrationsCompleted(db: SQLiteDatabase): Boolean {
        val placeholders = LegacyMigrationKeys.ALL.joinToString(",") { "?" }
        val count = db.rawQuery(
            "SELECT COUNT(*) FROM log_migrations WHERE migration_key IN ($placeholders) AND status = 'COMPLETED'",
            LegacyMigrationKeys.ALL.toTypedArray(),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
        return count >= LegacyMigrationKeys.ALL.size
    }

    private fun migrateFaultState(sourceDb: SQLiteDatabase, targetDb: SQLiteDatabase) {
        val key = LegacyMigrationKeys.PLAYBACK_FAULT_STATE
        if (isCompleted(targetDb, key)) return
        runCatching {
            if (!tableExists(sourceDb, "playback_fault_state")) {
                upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, null, 0L, 0L, System.currentTimeMillis(), null)
                return
            }
            val oldLast = sourceDb.rawQuery("SELECT last_reported_at FROM playback_fault_state WHERE id = 1", null).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
            val newLast = targetDb.rawQuery("SELECT last_reported_at FROM playback_fault_state WHERE id = 1", null).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
            val merged = listOfNotNull(oldLast, newLast).maxOrNull()
            targetDb.beginTransaction()
            try {
                if (merged != null) {
                    targetDb.execSQL(
                        "INSERT OR REPLACE INTO playback_fault_state(id, last_reported_at) VALUES (1, ?)",
                        arrayOf(merged),
                    )
                }
                upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, "1", 1L, 1L, System.currentTimeMillis(), null)
                targetDb.setTransactionSuccessful()
            } finally {
                targetDb.endTransaction()
            }
        }.onFailure { err ->
            recordFailure(targetDb, key, err)
        }
    }

    private fun migrateFaultLogs(sourceDb: SQLiteDatabase, targetDb: SQLiteDatabase) {
        val key = LegacyMigrationKeys.PLAYBACK_FAULT_LOGS
        if (isCompleted(targetDb, key)) return
        runCatching {
            if (!tableExists(sourceDb, "playback_fault_logs")) {
                upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, null, 0L, 0L, System.currentTimeMillis(), null)
                return
            }
            val columns = readColumns(sourceDb, "playback_fault_logs")
            val sourceCount = queryCount(sourceDb, "playback_fault_logs")
            var lastKey = readLastKey(targetDb, key)
            var copied = readCopiedCount(targetDb, key)

            while (true) {
                val batch = readFaultBatch(sourceDb, columns, lastKey)
                if (batch.isEmpty()) break
                targetDb.beginTransaction()
                try {
                    for (values in batch) {
                        targetDb.insertWithOnConflict("playback_fault_logs", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                    lastKey = batch.last().getAsString("id")
                    copied += batch.size
                    upsertMigrationState(targetDb, key, LogMigrationStatus.IN_PROGRESS, lastKey, copied, sourceCount, null, null)
                    targetDb.setTransactionSuccessful()
                } finally {
                    targetDb.endTransaction()
                }
            }
            upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, lastKey, copied, sourceCount, System.currentTimeMillis(), null)
        }.onFailure { err ->
            recordFailure(targetDb, key, err)
        }
    }

    private fun migrateDiagnosticEvents(sourceDb: SQLiteDatabase, targetDb: SQLiteDatabase) {
        val key = LegacyMigrationKeys.PLAYBACK_DIAGNOSTIC_EVENTS
        if (isCompleted(targetDb, key)) return
        runCatching {
            if (!tableExists(sourceDb, "playback_diagnostic_events")) {
                upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, null, 0L, 0L, System.currentTimeMillis(), null)
                return
            }
            val columns = readColumns(sourceDb, "playback_diagnostic_events")
            val sourceCount = queryCount(sourceDb, "playback_diagnostic_events")
            var lastKey = readLastKey(targetDb, key)
            var copied = readCopiedCount(targetDb, key)

            while (true) {
                val batch = readDiagnosticBatch(sourceDb, columns, lastKey)
                if (batch.isEmpty()) break
                targetDb.beginTransaction()
                try {
                    for (values in batch) {
                        targetDb.insertWithOnConflict("playback_diagnostic_events", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                    lastKey = batch.last().getAsString("id")
                    copied += batch.size
                    upsertMigrationState(targetDb, key, LogMigrationStatus.IN_PROGRESS, lastKey, copied, sourceCount, null, null)
                    targetDb.setTransactionSuccessful()
                } finally {
                    targetDb.endTransaction()
                }
            }
            upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, lastKey, copied, sourceCount, System.currentTimeMillis(), null)
        }.onFailure { err ->
            recordFailure(targetDb, key, err)
        }
    }

    private fun migrateSourceTraces(sourceDb: SQLiteDatabase, targetDb: SQLiteDatabase) {
        val key = LegacyMigrationKeys.PLAYBACK_SOURCE_TRACES
        if (isCompleted(targetDb, key)) return
        runCatching {
            if (!tableExists(sourceDb, "playback_source_traces")) {
                upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, null, 0L, 0L, System.currentTimeMillis(), null)
                return
            }
            val columns = readColumns(sourceDb, "playback_source_traces")
            val sourceCount = queryCount(sourceDb, "playback_source_traces")
            var lastKey = readLastKey(targetDb, key)
            var copied = readCopiedCount(targetDb, key)

            while (true) {
                val batch = readSourceTraceBatch(sourceDb, columns, lastKey)
                if (batch.isEmpty()) break
                targetDb.beginTransaction()
                try {
                    for (values in batch) {
                        targetDb.insertWithOnConflict("playback_source_traces", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                    lastKey = batch.last().getAsString("trace_id")
                    copied += batch.size
                    upsertMigrationState(targetDb, key, LogMigrationStatus.IN_PROGRESS, lastKey, copied, sourceCount, null, null)
                    targetDb.setTransactionSuccessful()
                } finally {
                    targetDb.endTransaction()
                }
            }
            upsertMigrationState(targetDb, key, LogMigrationStatus.COMPLETED, lastKey, copied, sourceCount, System.currentTimeMillis(), null)
        }.onFailure { err ->
            recordFailure(targetDb, key, err)
        }
    }

    private fun readFaultBatch(sourceDb: SQLiteDatabase, cols: Set<String>, lastId: String?): List<ContentValues> {
        val selection = if (lastId != null) "id > ?" else null
        val args = if (lastId != null) arrayOf(lastId) else null
        return sourceDb.query("playback_fault_logs", null, selection, args, null, null, "id ASC", BATCH_SIZE.toString()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val values = ContentValues()
                    values.put("id", c.str(cols, "id"))
                    values.put("scene", c.str(cols, "scene", "play_url"))
                    values.put("failure_type", c.str(cols, "failure_type"))
                    values.put("occurred_at", c.long(cols, "occurred_at"))
                    values.put("method_name", c.str(cols, "method_name"))
                    values.put("request_method", c.str(cols, "request_method"))
                    values.put("request_url", LogSanitizer.sanitizeUrl(c.str(cols, "request_url")))
                    values.put("request_params_json", LogSanitizer.sanitizeJsonString(c.str(cols, "request_params_json", "{}")))
                    values.put("nonce_id", c.str(cols, "nonce_id"))
                    c.optInt(cols, "response_code")?.let { values.put("response_code", it) } ?: values.putNull("response_code")
                    values.put("response_body", LogSanitizer.sanitizeJsonString(c.str(cols, "response_body")))
                    values.put("resolved_url", LogSanitizer.sanitizeUrl(c.str(cols, "resolved_url")))
                    values.put("error_type", c.str(cols, "error_type"))
                    values.put("error_message", LogSanitizer.sanitizeText(c.str(cols, "error_message"), 2048))
                    values.put("stack_trace", LogSanitizer.sanitizeText(c.str(cols, "stack_trace"), 4096))
                    values.put("song_source", c.str(cols, "song_source"))
                    values.put("song_id", c.str(cols, "song_id"))
                    values.put("quality", c.str(cols, "quality"))
                    values.put("is_upload", c.int(cols, "is_upload", 0))
                    c.optLong(cols, "uploaded_at")?.let { values.put("uploaded_at", it) } ?: values.putNull("uploaded_at")
                    add(values)
                }
            }
        }
    }

    private fun readDiagnosticBatch(sourceDb: SQLiteDatabase, cols: Set<String>, lastId: String?): List<ContentValues> {
        val selection = if (lastId != null) "id > ?" else null
        val args = if (lastId != null) arrayOf(lastId) else null
        return sourceDb.query("playback_diagnostic_events", null, selection, args, null, null, "id ASC", BATCH_SIZE.toString()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val values = ContentValues()
                    values.put("id", c.str(cols, "id"))
                    values.put("session_id", c.str(cols, "session_id"))
                    values.put("occurred_at", c.long(cols, "occurred_at"))
                    values.put("elapsed_realtime", c.long(cols, "elapsed_realtime"))
                    values.put("event_type", c.str(cols, "event_type"))
                    values.put("action", c.str(cols, "action"))
                    values.put("reason", c.str(cols, "reason"))
                    values.put("control_source", c.str(cols, "control_source"))
                    values.put("controller_package", c.str(cols, "controller_package"))
                    values.put("song_source", c.str(cols, "song_source"))
                    values.put("song_id", c.str(cols, "song_id"))
                    values.put("play_when_ready", c.int(cols, "play_when_ready", 0))
                    values.put("is_playing", c.int(cols, "is_playing", 0))
                    values.put("playback_state", c.int(cols, "playback_state", 0))
                    values.put("suppression_reason", c.int(cols, "suppression_reason", 0))
                    values.put("position_ms", c.long(cols, "position_ms"))
                    values.put("coexistence_mode", c.str(cols, "coexistence_mode"))
                    values.put("screen_interactive", c.int(cols, "screen_interactive", 0))
                    values.put("output_device_types_json", c.str(cols, "output_device_types_json", "[]"))
                    values.put("details_json", LogSanitizer.sanitizeJsonString(c.str(cols, "details_json", "{}")))
                    add(values)
                }
            }
        }
    }

    private fun readSourceTraceBatch(sourceDb: SQLiteDatabase, cols: Set<String>, lastId: String?): List<ContentValues> {
        val selection = if (lastId != null) "trace_id > ?" else null
        val args = if (lastId != null) arrayOf(lastId) else null
        return sourceDb.query("playback_source_traces", null, selection, args, null, null, "trace_id ASC", BATCH_SIZE.toString()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val values = ContentValues()
                    values.put("trace_id", c.str(cols, "trace_id"))
                    values.put("occurred_at", c.long(cols, "occurred_at"))
                    values.put("trigger_reason", c.str(cols, "trigger_reason", "initial"))
                    values.put("policy_revision", c.int(cols, "policy_revision", 0))
                    values.put("policy_mode", c.str(cols, "policy_mode", "prefer"))
                    values.put("entered_fallback", c.int(cols, "entered_fallback", 0))
                    c.optStr(cols, "skip_reason")?.let { values.put("skip_reason", it) } ?: values.putNull("skip_reason")
                    values.put("try_order", c.str(cols, "try_order"))
                    values.put("origin_source", c.str(cols, "origin_source"))
                    values.put("origin_song_id", c.str(cols, "origin_song_id"))
                    values.put("origin_title", c.str(cols, "origin_title"))
                    values.put("origin_artist", c.str(cols, "origin_artist"))
                    c.optInt(cols, "origin_duration_sec")?.let { values.put("origin_duration_sec", it) } ?: values.putNull("origin_duration_sec")
                    values.put("origin_info_json", c.str(cols, "origin_info_json", "{}"))
                    c.optStr(cols, "kw_info_json")?.let { values.put("kw_info_json", it) } ?: values.putNull("kw_info_json")
                    c.optStr(cols, "wy_info_json")?.let { values.put("wy_info_json", it) } ?: values.putNull("wy_info_json")
                    c.optStr(cols, "qq_info_json")?.let { values.put("qq_info_json", it) } ?: values.putNull("qq_info_json")
                    c.optStr(cols, "kg_info_json")?.let { values.put("kg_info_json", it) } ?: values.putNull("kg_info_json")
                    c.optStr(cols, "extra_sources_json")?.let { values.put("extra_sources_json", it) } ?: values.putNull("extra_sources_json")
                    values.put("final_outcome", c.str(cols, "final_outcome"))
                    c.optStr(cols, "actual_source")?.let { values.put("actual_source", it) } ?: values.putNull("actual_source")
                    c.optStr(cols, "actual_song_id")?.let { values.put("actual_song_id", it) } ?: values.putNull("actual_song_id")
                    c.optStr(cols, "actual_quality_key")?.let { values.put("actual_quality_key", it) } ?: values.putNull("actual_quality_key")
                    values.put("is_switched", c.int(cols, "is_switched", 0))
                    values.put("from_match_cache", c.int(cols, "from_match_cache", 0))
                    values.put("from_physical_cache", c.int(cols, "from_physical_cache", 0))
                    c.optStr(cols, "failed_stage")?.let { values.put("failed_stage", it) } ?: values.putNull("failed_stage")
                    c.optStr(cols, "error_summary")?.let { values.put("error_summary", LogSanitizer.sanitizeText(it, 1024)) } ?: values.putNull("error_summary")
                    values.put("total_duration_ms", c.long(cols, "total_duration_ms"))
                    values.put("timeline_json", c.str(cols, "timeline_json", "[]"))
                    values.put("is_uploaded", c.int(cols, "is_uploaded", 0))
                    c.optLong(cols, "uploaded_at")?.let { values.put("uploaded_at", it) } ?: values.putNull("uploaded_at")
                    add(values)
                }
            }
        }
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1", arrayOf(table)).use {
            return it.moveToFirst()
        }
    }

    private fun readColumns(db: SQLiteDatabase, table: String): Set<String> {
        val cols = hashSetOf<String>()
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIdx >= 0) cols.add(c.getString(nameIdx))
            }
        }
        return cols
    }

    private fun queryCount(db: SQLiteDatabase, table: String): Long {
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            return if (it.moveToFirst()) it.getLong(0) else 0L
        }
    }

    private fun isCompleted(db: SQLiteDatabase, key: String): Boolean {
        db.rawQuery("SELECT status FROM log_migrations WHERE migration_key = ? LIMIT 1", arrayOf(key)).use {
            return it.moveToFirst() && it.getString(0) == LogMigrationStatus.COMPLETED.wireName
        }
    }

    private fun readLastKey(db: SQLiteDatabase, key: String): String? {
        db.rawQuery("SELECT last_key FROM log_migrations WHERE migration_key = ? LIMIT 1", arrayOf(key)).use {
            return if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        }
    }

    private fun readCopiedCount(db: SQLiteDatabase, key: String): Long {
        db.rawQuery("SELECT copied_count FROM log_migrations WHERE migration_key = ? LIMIT 1", arrayOf(key)).use {
            return if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        }
    }

    private fun upsertMigrationState(
        db: SQLiteDatabase,
        key: String,
        status: LogMigrationStatus,
        lastKey: String?,
        copiedCount: Long,
        sourceCount: Long?,
        verifiedAt: Long?,
        lastError: String?,
    ) {
        val values = ContentValues().apply {
            put("migration_key", key)
            put("status", status.wireName)
            if (lastKey != null) put("last_key", lastKey) else putNull("last_key")
            put("copied_count", copiedCount)
            if (sourceCount != null) put("source_count", sourceCount) else putNull("source_count")
            putNull("source_digest")
            if (verifiedAt != null) put("verified_at", verifiedAt) else putNull("verified_at")
            put("updated_at", System.currentTimeMillis())
            if (lastError != null) put("last_error", LogSanitizer.sanitizeText(lastError, 512)) else putNull("last_error")
        }
        db.insertWithOnConflict("log_migrations", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun recordFailure(db: SQLiteDatabase, key: String, error: Throwable) {
        runCatching {
            upsertMigrationState(
                db = db,
                key = key,
                status = LogMigrationStatus.FAILED,
                lastKey = readLastKey(db, key),
                copiedCount = readCopiedCount(db, key),
                sourceCount = null,
                verifiedAt = null,
                lastError = error.message ?: error::class.java.simpleName,
            )
        }
    }

    private fun Cursor.str(cols: Set<String>, col: String, default: String = ""): String {
        if (col !in cols) return default
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) default else getString(idx)
    }

    private fun Cursor.optStr(cols: Set<String>, col: String): String? {
        if (col !in cols) return null
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) null else getString(idx)
    }

    private fun Cursor.int(cols: Set<String>, col: String, default: Int = 0): Int {
        if (col !in cols) return default
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) default else getInt(idx)
    }

    private fun Cursor.optInt(cols: Set<String>, col: String): Int? {
        if (col !in cols) return null
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) null else getInt(idx)
    }

    private fun Cursor.long(cols: Set<String>, col: String, default: Long = 0L): Long {
        if (col !in cols) return default
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) default else getLong(idx)
    }

    private fun Cursor.optLong(cols: Set<String>, col: String): Long? {
        if (col !in cols) return null
        val idx = getColumnIndex(col)
        return if (idx < 0 || isNull(idx)) null else getLong(idx)
    }

    companion object {
        private const val BATCH_SIZE = 100

        internal fun CrashSpoolRecord.toFaultContentValues() = ContentValues().apply {
            put("id", eventId)
            put("scene", scene)
            put("failure_type", "uncaught_crash")
            put("occurred_at", occurredAt)
            put("method_name", errorType)
            put("request_method", "")
            put("request_url", "")
            put("request_params_json", "{}")
            put("nonce_id", "")
            putNull("response_code")
            put("response_body", "")
            put("resolved_url", "")
            put("error_type", errorType)
            put("error_message", LogSanitizer.sanitizeText(errorMessage, 2048))
            put("stack_trace", LogSanitizer.sanitizeText(stackTrace, 4096))
            put("song_source", "")
            put("song_id", "")
            put("quality", "")
            put("is_upload", 0)
            putNull("uploaded_at")
        }

        internal fun CrashSpoolRecord.toLogEvent(appVersion: String): LogEvent {
            val resolvedEventName = eventName.takeIf { it.isNotBlank() } ?: "app_crash"
            val resolvedLevel = when (resolvedEventName) {
                "handled_exception", "uncaught_bg_crash" -> LogLevel.ERROR
                else -> LogLevel.FATAL
            }
            val resolvedTraceId = traceId?.takeIf { it.isNotBlank() } ?: eventId
            val payload = buildMap<String, Any?> {
                put("scene", scene)
                put("error_type", errorType)
                put("stack_trace", stackTrace)
                if (threadName.isNotBlank()) put("thread", threadName)
                put("is_main_thread", isMainThread)
                if (methodName.isNotBlank()) put("method_name", methodName)
            }
            return LogEvent(
                eventId = eventId,
                traceId = resolvedTraceId,
                spanId = resolvedTraceId,
                accountScope = accountScope,
                occurredAt = occurredAt,
                elapsedMs = elapsedMs,
                category = LogCategory.CRASH,
                level = resolvedLevel,
                eventName = resolvedEventName,
                outcome = "crashed",
                errorCode = errorType,
                message = LogSanitizer.sanitizeText(errorMessage, 1024),
                payloadJson = LogSanitizer.sanitizePayloadMap(payload),
                appVersion = appVersion,
            )
        }
    }
}
