package cn.partialy.pm.logging.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogEvent
import cn.partialy.pm.logging.LogLevel

/**
 * 数据库读取后的完整记录（含自增 `seq`，用于 Keyset 分页游标）。
 */
data class LogEventRecord(
    val seq: Long,
    val event: LogEvent,
)

/**
 * `log_events` 表基础读写与分批清理 DAO。
 */
class LogEventDao {

    fun insertBatch(db: SQLiteDatabase, events: List<LogEvent>): Int {
        if (events.isEmpty()) return 0
        var inserted = 0
        db.beginTransaction()
        try {
            for (event in events) {
                val values = ContentValues(19).apply {
                    put("event_id", event.eventId)
                    put("trace_id", event.traceId)
                    put("span_id", event.spanId)
                    put("parent_span_id", event.parentSpanId)
                    put("session_id", event.sessionId)
                    put("account_scope", event.accountScope)
                    put("occurred_at", event.occurredAt)
                    put("elapsed_ms", event.elapsedMs)
                    put("category", event.category.wireName)
                    put("level", event.level.priority)
                    put("event_name", event.eventName)
                    put("outcome", event.outcome)
                    put("source", event.source)
                    if (event.durationMs != null) put("duration_ms", event.durationMs) else putNull("duration_ms")
                    put("error_code", event.errorCode)
                    put("message", event.message)
                    put("payload_json", event.payloadJson)
                    put("app_version", event.appVersion)
                    put("schema_version", event.schemaVersion)
                }
                val rowId = db.insertWithOnConflict(
                    "log_events",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE,
                )
                if (rowId > 0L) inserted++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    fun queryPage(
        db: SQLiteDatabase,
        category: LogCategory? = null,
        minLevel: LogLevel? = null,
        accountScope: String? = null,
        traceId: String? = null,
        beforeOccurredAt: Long? = null,
        beforeSeq: Long? = null,
        limit: Int = 50,
    ): List<LogEventRecord> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (category != null) {
            clauses.add("category = ?")
            args.add(category.wireName)
        }
        if (minLevel != null) {
            clauses.add("level >= ?")
            args.add(minLevel.priority.toString())
        }
        if (!accountScope.isNullOrBlank()) {
            clauses.add("account_scope = ?")
            args.add(accountScope)
        }
        if (!traceId.isNullOrBlank()) {
            clauses.add("trace_id = ?")
            args.add(traceId)
        }
        if (beforeOccurredAt != null && beforeSeq != null) {
            clauses.add("(occurred_at < ? OR (occurred_at = ? AND seq < ?))")
            args.add(beforeOccurredAt.toString())
            args.add(beforeOccurredAt.toString())
            args.add(beforeSeq.toString())
        }

        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        val safeLimit = limit.coerceIn(1, 200)
        val sql = """
            SELECT seq, event_id, trace_id, span_id, parent_span_id, session_id, account_scope,
                   occurred_at, elapsed_ms, category, level, event_name, outcome, source,
                   duration_ms, error_code, message, payload_json, app_version, schema_version
            FROM log_events
            $where
            ORDER BY occurred_at DESC, seq DESC
            LIMIT $safeLimit
        """.trimIndent()

        val result = mutableListOf<LogEventRecord>()
        db.rawQuery(sql, args.toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(readRecord(cursor))
            }
        }
        return result
    }

    fun countTotal(db: SQLiteDatabase): Long {
        db.rawQuery("SELECT COUNT(*) FROM log_events", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }

    fun countByCategory(db: SQLiteDatabase): Map<LogCategory, Long> {
        val map = mutableMapOf<LogCategory, Long>()
        db.rawQuery("SELECT category, COUNT(*) FROM log_events GROUP BY category", null).use { cursor ->
            while (cursor.moveToNext()) {
                val category = LogCategory.fromWireName(cursor.getString(0)) ?: continue
                map[category] = cursor.getLong(1)
            }
        }
        return map
    }

    /**
     * 分批删除过期记录，排除仍在活跃上传批次中的 pinned 记录。
     */
    fun deleteExpiredBatch(
        db: SQLiteDatabase,
        category: LogCategory? = null,
        maxLevel: LogLevel? = null,
        olderThanMs: Long,
        batchLimit: Int = 500,
    ): Int {
        val clauses = mutableListOf("occurred_at < ?")
        val args = mutableListOf(olderThanMs.toString())
        if (category != null) {
            clauses.add("category = ?")
            args.add(category.wireName)
        }
        if (maxLevel != null) {
            clauses.add("level <= ?")
            args.add(maxLevel.priority.toString())
        }
        clauses.add(
            """
            NOT EXISTS (
                SELECT 1 FROM log_upload_items i
                WHERE i.event_kind = 'log_event'
                  AND i.event_id = log_events.event_id
                  AND i.state IN ('pending', 'uploading', 'retry')
            )
            """.trimIndent(),
        )
        val safeLimit = batchLimit.coerceIn(1, 2000)
        val sql = """
            DELETE FROM log_events
            WHERE seq IN (
                SELECT seq FROM log_events
                WHERE ${clauses.joinToString(" AND ")}
                ORDER BY occurred_at ASC, seq ASC
                LIMIT $safeLimit
            )
        """.trimIndent()
        db.execSQL(sql, args.toTypedArray())
        db.rawQuery("SELECT changes()", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    /**
     * 容量淘汰：按最旧时间分批删除未 pinned 的记录。
     */
    fun deleteOldestUnpinnedBatch(
        db: SQLiteDatabase,
        maxLevel: LogLevel? = null,
        batchLimit: Int = 500,
    ): Int {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (maxLevel != null) {
            clauses.add("level <= ?")
            args.add(maxLevel.priority.toString())
        }
        clauses.add(
            """
            NOT EXISTS (
                SELECT 1 FROM log_upload_items i
                WHERE i.event_kind = 'log_event'
                  AND i.event_id = log_events.event_id
                  AND i.state IN ('pending', 'uploading', 'retry')
            )
            """.trimIndent(),
        )
        val safeLimit = batchLimit.coerceIn(1, 2000)
        val sql = """
            DELETE FROM log_events
            WHERE seq IN (
                SELECT seq FROM log_events
                WHERE ${clauses.joinToString(" AND ")}
                ORDER BY occurred_at ASC, seq ASC
                LIMIT $safeLimit
            )
        """.trimIndent()
        db.execSQL(sql, args.toTypedArray())
        db.rawQuery("SELECT changes()", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun readRecord(cursor: Cursor): LogEventRecord {
        val seq = cursor.getLong(0)
        val event = LogEvent(
            eventId = cursor.getString(1),
            traceId = cursor.getStringOrNull(2),
            spanId = cursor.getStringOrNull(3),
            parentSpanId = cursor.getStringOrNull(4),
            sessionId = cursor.getStringOrNull(5),
            accountScope = cursor.getStringOrNull(6) ?: LogEvent.ACCOUNT_SCOPE_GUEST,
            occurredAt = cursor.getLong(7),
            elapsedMs = cursor.getLong(8),
            category = LogCategory.fromWireName(cursor.getString(9)) ?: LogCategory.SYSTEM,
            level = LogLevel.fromPriority(cursor.getInt(10)),
            eventName = cursor.getString(11),
            outcome = cursor.getStringOrNull(12),
            source = cursor.getStringOrNull(13),
            durationMs = if (cursor.isNull(14)) null else cursor.getLong(14),
            errorCode = cursor.getStringOrNull(15),
            message = cursor.getStringOrNull(16).orEmpty(),
            payloadJson = cursor.getStringOrNull(17) ?: "{}",
            appVersion = cursor.getStringOrNull(18).orEmpty(),
            schemaVersion = cursor.getInt(19),
        )
        return LogEventRecord(seq = seq, event = event)
    }

    private fun Cursor.getStringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)
}
