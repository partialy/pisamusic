package cn.partialy.pm.logging.db

import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.LogPolicyStore
import cn.partialy.pm.logging.cleanup.LogRetentionManager
import cn.partialy.pm.logging.migration.LegacyLogMigrator
import cn.partialy.pm.logging.privacy.LogSanitizer
import cn.partialy.pm.logging.writer.LogDispatcher
import com.google.gson.GsonBuilder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class UnifiedLogKind {
    LOG_EVENT,
    PLAYBACK_FAULT,
    PLAYBACK_DIAGNOSTIC,
    PLAYBACK_SOURCE_TRACE,
}

data class UnifiedLogItem(
    val kind: UnifiedLogKind,
    val stableKey: String,
    val id: String,
    val occurredAt: Long,
    val category: LogCategory,
    val level: LogLevel,
    val title: String,
    val summary: String,
    val source: String?,
    val traceId: String?,
    val uploaded: Boolean,
    val detailJson: String,
)

data class LogCenterSummary(
    val totalCount: Long,
    val pendingUploadCount: Long,
    val droppedCount: Long,
    val totalStorageBytes: Long,
    val softLimitBytes: Long,
)

/**
 * 日志中心统一只读投影与清理仓储：
 * - 合并查询 `log_events` 与 3 张可展示旧表（不暴露 `playback_fault_state` / `log_migrations`）。
 * - 使用 Keyset 分页，禁止全库加载。
 */
@Singleton
class LogQueryRepository @Inject constructor(
    private val dbHelper: LogDbOpenHelper,
    private val dao: LogEventDao,
    private val dispatcher: LogDispatcher,
    private val migrator: LegacyLogMigrator,
    private val retentionManager: LogRetentionManager,
    private val policyStore: LogPolicyStore,
) {
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    fun loadSummary(): LogCenterSummary {
        migrator.awaitReady(1500L)
        dispatcher.flush(1500L)
        val db = dbHelper.readableDatabase
        val eventCount = queryCount(db, "SELECT COUNT(*) FROM log_events")
        val faultCount = queryCount(db, "SELECT COUNT(*) FROM playback_fault_logs")
        val diagCount = queryCount(db, "SELECT COUNT(*) FROM playback_diagnostic_events")
        val traceCount = queryCount(db, "SELECT COUNT(*) FROM playback_source_traces")

        val pendingEvents = queryCount(
            db,
            """
            SELECT COUNT(*) FROM log_events e
            WHERE NOT EXISTS (
                SELECT 1 FROM log_upload_items i
                WHERE i.event_kind = 'log_event'
                  AND i.event_id = e.event_id
                  AND i.state IN ('acked', 'rejected')
            )
            """.trimIndent(),
        )
        val pendingFaults = queryCount(db, "SELECT COUNT(*) FROM playback_fault_logs WHERE is_upload = 0")
        val pendingTraces = queryCount(db, "SELECT COUNT(*) FROM playback_source_traces WHERE is_uploaded = 0")
        val health = dispatcher.healthSnapshot()
        val dropped = health.droppedByCategory.values.sum()
        val overview = retentionManager.readOverview()
        val softLimitBytes = policyStore.current().softLimitMiB * 1024L * 1024L

        return LogCenterSummary(
            totalCount = eventCount + faultCount + diagCount + traceCount,
            pendingUploadCount = pendingEvents + pendingFaults + pendingTraces,
            droppedCount = dropped,
            totalStorageBytes = overview.totalBytes,
            softLimitBytes = softLimitBytes,
        )
    }

    fun queryPage(
        category: LogCategory? = null,
        minLevel: LogLevel? = null,
        source: String? = null,
        traceId: String? = null,
        startTimeMs: Long? = null,
        endTimeMs: Long? = null,
        beforeOccurredAt: Long? = null,
        beforeStableKey: String? = null,
        limit: Int = 50,
    ): List<UnifiedLogItem> {
        migrator.awaitReady(1500L)
        dispatcher.flush(1500L)
        val db = dbHelper.readableDatabase
        val safeLimit = limit.coerceIn(1, 100)
        val candidates = ArrayList<UnifiedLogItem>(safeLimit * 2)

        // 1. 新通用表 log_events
        candidates.addAll(
            queryLogEvents(
                db = db,
                category = category,
                minLevel = minLevel,
                source = source,
                traceId = traceId,
                startTimeMs = startTimeMs,
                endTimeMs = endTimeMs,
                beforeOccurredAt = beforeOccurredAt,
                beforeStableKey = beforeStableKey,
                limit = safeLimit,
            ),
        )

        // 2. 旧故障/崩溃表 playback_fault_logs
        if (category == null || category == LogCategory.PLAYBACK || category == LogCategory.CRASH) {
            candidates.addAll(
                queryFaultLogs(
                    db = db,
                    category = category,
                    minLevel = minLevel,
                    source = source,
                    traceId = traceId,
                    startTimeMs = startTimeMs,
                    endTimeMs = endTimeMs,
                    beforeOccurredAt = beforeOccurredAt,
                    beforeStableKey = beforeStableKey,
                    limit = safeLimit,
                ),
            )
        }

        // 3. 旧播放诊断表 playback_diagnostic_events
        if (category == null || category == LogCategory.PLAYBACK) {
            if (minLevel == null || minLevel.priority <= LogLevel.INFO.priority) {
                candidates.addAll(
                    queryDiagnosticEvents(
                        db = db,
                        source = source,
                        traceId = traceId,
                        startTimeMs = startTimeMs,
                        endTimeMs = endTimeMs,
                        beforeOccurredAt = beforeOccurredAt,
                        beforeStableKey = beforeStableKey,
                        limit = safeLimit,
                    ),
                )
            }
        }

        // 4. 旧换源表 playback_source_traces
        if (category == null || category == LogCategory.SOURCE_MATCH) {
            candidates.addAll(
                querySourceTraces(
                    db = db,
                    minLevel = minLevel,
                    source = source,
                    traceId = traceId,
                    startTimeMs = startTimeMs,
                    endTimeMs = endTimeMs,
                    beforeOccurredAt = beforeOccurredAt,
                    beforeStableKey = beforeStableKey,
                    limit = safeLimit,
                ),
            )
        }

        return candidates
            .sortedWith(compareByDescending<UnifiedLogItem> { it.occurredAt }.thenByDescending { it.stableKey })
            .take(safeLimit)
    }

    fun queryByTrace(traceId: String, limit: Int = 100): List<UnifiedLogItem> {
        if (traceId.isBlank()) return emptyList()
        return queryPage(traceId = traceId.trim(), limit = limit)
            .sortedBy { it.occurredAt }
    }

    /** Exhaust the retained trace by stable cursor rather than silently copying only the first page. */
    fun queryFullTrace(traceId: String): List<UnifiedLogItem> {
        if (traceId.isBlank()) return emptyList()
        val rows = mutableListOf<UnifiedLogItem>()
        var cursor: UnifiedLogItem? = null
        while (true) {
            val page = queryPage(traceId = traceId.trim(), limit = 100,
                beforeOccurredAt = cursor?.occurredAt, beforeStableKey = cursor?.stableKey)
            if (page.isEmpty()) break
            rows += page
            val next = page.last()
            if (next.stableKey == cursor?.stableKey || page.size < 100) break
            cursor = next
        }
        return rows.sortedWith(compareBy<UnifiedLogItem> { it.occurredAt }.thenBy { it.stableKey })
    }

    fun clearLogs(category: LogCategory? = null, olderThanMs: Long? = null): Boolean {
        val latch = CountDownLatch(1)
        val enqueued = dispatcher.enqueueMaintenance("clear_logs") {
            try {
                val db = dbHelper.writableDatabase
                db.beginTransaction()
                try {
                    if (category == null) {
                        if (olderThanMs == null) {
                            db.delete(
                                "log_events",
                                "NOT EXISTS (SELECT 1 FROM log_upload_items i WHERE i.event_kind = 'log_event' AND i.event_id = log_events.event_id AND i.state IN ('pending', 'uploading', 'retry'))",
                                null,
                            )
                            db.delete("playback_fault_logs", null, null)
                            db.delete("playback_diagnostic_events", null, null)
                            db.delete("playback_source_traces", null, null)
                        } else {
                            dao.deleteExpiredBatch(db, olderThanMs = olderThanMs, batchLimit = 2000)
                            db.delete("playback_fault_logs", "occurred_at < ?", arrayOf(olderThanMs.toString()))
                            db.delete("playback_diagnostic_events", "occurred_at < ?", arrayOf(olderThanMs.toString()))
                            db.delete("playback_source_traces", "occurred_at < ?", arrayOf(olderThanMs.toString()))
                        }
                    } else {
                        if (olderThanMs == null) {
                            db.delete(
                                "log_events",
                                "category = ? AND NOT EXISTS (SELECT 1 FROM log_upload_items i WHERE i.event_kind = 'log_event' AND i.event_id = log_events.event_id AND i.state IN ('pending', 'uploading', 'retry'))",
                                arrayOf(category.wireName),
                            )
                        } else {
                            dao.deleteExpiredBatch(db, category = category, olderThanMs = olderThanMs, batchLimit = 2000)
                        }
                        when (category) {
                            LogCategory.PLAYBACK -> {
                                if (olderThanMs == null) {
                                    db.delete("playback_fault_logs", "scene != 'app_crash'", null)
                                    db.delete("playback_diagnostic_events", null, null)
                                } else {
                                    db.delete("playback_fault_logs", "scene != 'app_crash' AND occurred_at < ?", arrayOf(olderThanMs.toString()))
                                    db.delete("playback_diagnostic_events", "occurred_at < ?", arrayOf(olderThanMs.toString()))
                                }
                            }
                            LogCategory.CRASH -> {
                                if (olderThanMs == null) {
                                    db.delete("playback_fault_logs", "scene = 'app_crash'", null)
                                } else {
                                    db.delete("playback_fault_logs", "scene = 'app_crash' AND occurred_at < ?", arrayOf(olderThanMs.toString()))
                                }
                            }
                            LogCategory.SOURCE_MATCH -> {
                                if (olderThanMs == null) {
                                    db.delete("playback_source_traces", null, null)
                                } else {
                                    db.delete("playback_source_traces", "occurred_at < ?", arrayOf(olderThanMs.toString()))
                                }
                            }
                            else -> Unit
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                latch.countDown()
            }
        }
        if (!enqueued) return false
        return runCatching { latch.await(5000L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
    }

    private fun queryLogEvents(
        db: android.database.sqlite.SQLiteDatabase,
        category: LogCategory?,
        minLevel: LogLevel?,
        source: String?,
        traceId: String?,
        startTimeMs: Long?,
        endTimeMs: Long?,
        beforeOccurredAt: Long?,
        beforeStableKey: String?,
        limit: Int,
    ): List<UnifiedLogItem> {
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
        if (!source.isNullOrBlank()) {
            clauses.add("UPPER(source) = ?")
            args.add(source.trim().uppercase())
        }
        if (!traceId.isNullOrBlank()) {
            clauses.add("trace_id = ?")
            args.add(traceId.trim())
        }
        if (startTimeMs != null) {
            clauses.add("occurred_at >= ?")
            args.add(startTimeMs.toString())
        }
        if (endTimeMs != null) {
            clauses.add("occurred_at <= ?")
            args.add(endTimeMs.toString())
        }
        if (beforeOccurredAt != null && beforeStableKey != null) {
            clauses.add("(occurred_at < ? OR (occurred_at = ? AND ('1:' || event_id) < ?))")
            args.add(beforeOccurredAt.toString())
            args.add(beforeOccurredAt.toString())
            args.add(beforeStableKey)
        }
        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        val sql = """
            SELECT event_id, trace_id, span_id, session_id, occurred_at, category, level, event_name,
                   outcome, source, duration_ms, error_code, message, payload_json,
                   parent_span_id, account_scope, elapsed_ms, app_version, schema_version
            FROM log_events
            $where
            ORDER BY occurred_at DESC, ('1:' || event_id) DESC
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val eventId = c.getString(0)
                    val tId = if (c.isNull(1)) null else c.getString(1)
                    val spanId = if (c.isNull(2)) null else c.getString(2)
                    val sessionId = if (c.isNull(3)) null else c.getString(3)
                    val occurredAt = c.getLong(4)
                    val cat = LogCategory.fromWireName(c.getString(5)) ?: LogCategory.SYSTEM
                    val lvl = LogLevel.fromPriority(c.getInt(6))
                    val eventName = c.getString(7)
                    val outcome = if (c.isNull(8)) null else c.getString(8)
                    val src = if (c.isNull(9)) null else c.getString(9)
                    val dur = if (c.isNull(10)) null else c.getLong(10)
                    val errCode = if (c.isNull(11)) null else c.getString(11)
                    val msg = if (c.isNull(12)) "" else c.getString(12)
                    val payload = if (c.isNull(13)) "{}" else c.getString(13)
                    val detail = gson.toJson(
                        linkedMapOf(
                            "kind" to "log_event",
                            "eventId" to eventId,
                            "traceId" to tId,
                            "spanId" to spanId,
                            "parentSpanId" to (if (c.isNull(14)) null else c.getString(14)),
                            "sessionId" to sessionId,
                            "accountScope" to c.getString(15),
                            "occurredAt" to occurredAt,
                            "elapsedMs" to c.getLong(16),
                            "appVersion" to c.getString(17),
                            "schemaVersion" to c.getInt(18),
                            "category" to cat.wireName,
                            "level" to lvl.wireName,
                            "eventName" to eventName,
                            "outcome" to outcome,
                            "source" to src,
                            "durationMs" to dur,
                            "errorCode" to errCode,
                            "message" to msg,
                            "payload" to runCatching {
                                com.google.gson.JsonParser.parseString(payload)
                            }.getOrNull(),
                        ),
                    )
                    add(
                        UnifiedLogItem(
                            kind = UnifiedLogKind.LOG_EVENT,
                            stableKey = "1:$eventId",
                            id = eventId,
                            occurredAt = occurredAt,
                            category = cat,
                            level = lvl,
                            title = eventName,
                            summary = msg.ifBlank { listOfNotNull(outcome, errCode).joinToString(" · ") },
                            source = src,
                            traceId = tId,
                            uploaded = false,
                            detailJson = detail,
                        ),
                    )
                }
            }
        }
    }

    private fun queryFaultLogs(
        db: android.database.sqlite.SQLiteDatabase,
        category: LogCategory?,
        minLevel: LogLevel?,
        source: String?,
        traceId: String?,
        startTimeMs: Long?,
        endTimeMs: Long?,
        beforeOccurredAt: Long?,
        beforeStableKey: String?,
        limit: Int,
    ): List<UnifiedLogItem> {
        if (!traceId.isNullOrBlank()) return emptyList()
        if (minLevel != null && minLevel.priority > LogLevel.FATAL.priority) return emptyList()
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (category == LogCategory.CRASH) {
            clauses.add("scene = 'app_crash'")
        } else if (category == LogCategory.PLAYBACK) {
            clauses.add("scene != 'app_crash'")
        }
        if (minLevel != null && minLevel == LogLevel.FATAL) {
            clauses.add("scene = 'app_crash'")
        }
        if (!source.isNullOrBlank()) {
            clauses.add("UPPER(song_source) = ?")
            args.add(source.trim().uppercase())
        }
        if (startTimeMs != null) {
            clauses.add("occurred_at >= ?")
            args.add(startTimeMs.toString())
        }
        if (endTimeMs != null) {
            clauses.add("occurred_at <= ?")
            args.add(endTimeMs.toString())
        }
        if (beforeOccurredAt != null && beforeStableKey != null) {
            clauses.add("(occurred_at < ? OR (occurred_at = ? AND ('2:' || id) < ?))")
            args.add(beforeOccurredAt.toString())
            args.add(beforeOccurredAt.toString())
            args.add(beforeStableKey)
        }
        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        val sql = """
            SELECT id, scene, failure_type, occurred_at, method_name, request_method, request_url,
                   response_code, error_type, error_message, song_source, quality, is_upload
            FROM playback_fault_logs
            $where
            ORDER BY occurred_at DESC, ('2:' || id) DESC
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val scene = c.getString(1)
                    val failureType = c.getString(2)
                    val occurredAt = c.getLong(3)
                    val methodName = c.getString(4)
                    val reqMethod = c.getString(5)
                    val reqUrl = LogSanitizer.sanitizeUrl(c.getString(6))
                    val code = if (c.isNull(7)) null else c.getInt(7)
                    val errType = c.getString(8)
                    val errMsg = LogSanitizer.sanitizeText(c.getString(9), 512)
                    val songSource = c.getString(10).ifBlank { null }
                    val quality = c.getString(11)
                    val uploaded = c.getInt(12) == 1
                    val isCrash = scene == "app_crash"
                    val detail = gson.toJson(
                        linkedMapOf(
                            "kind" to "playback_fault",
                            "id" to id,
                            "scene" to scene,
                            "failureType" to failureType,
                            "methodName" to methodName,
                            "requestMethod" to reqMethod,
                            "requestUrl" to reqUrl,
                            "responseCode" to code,
                            "errorType" to errType,
                            "errorMessage" to errMsg,
                            "songSource" to songSource,
                            "quality" to quality,
                            "uploaded" to uploaded,
                        ),
                    )
                    add(
                        UnifiedLogItem(
                            kind = UnifiedLogKind.PLAYBACK_FAULT,
                            stableKey = "2:$id",
                            id = id,
                            occurredAt = occurredAt,
                            category = if (isCrash) LogCategory.CRASH else LogCategory.PLAYBACK,
                            level = if (isCrash) LogLevel.FATAL else LogLevel.ERROR,
                            title = if (isCrash) "crash:$failureType" else "fault:$failureType",
                            summary = errMsg.ifBlank { errType.ifBlank { methodName } },
                            source = songSource,
                            traceId = null,
                            uploaded = uploaded,
                            detailJson = detail,
                        ),
                    )
                }
            }
        }
    }

    private fun queryDiagnosticEvents(
        db: android.database.sqlite.SQLiteDatabase,
        source: String?,
        traceId: String?,
        startTimeMs: Long?,
        endTimeMs: Long?,
        beforeOccurredAt: Long?,
        beforeStableKey: String?,
        limit: Int,
    ): List<UnifiedLogItem> {
        if (!traceId.isNullOrBlank()) return emptyList()
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!source.isNullOrBlank()) {
            clauses.add("UPPER(song_source) = ?")
            args.add(source.trim().uppercase())
        }
        if (startTimeMs != null) {
            clauses.add("occurred_at >= ?")
            args.add(startTimeMs.toString())
        }
        if (endTimeMs != null) {
            clauses.add("occurred_at <= ?")
            args.add(endTimeMs.toString())
        }
        if (beforeOccurredAt != null && beforeStableKey != null) {
            clauses.add("(occurred_at < ? OR (occurred_at = ? AND ('3:' || id) < ?))")
            args.add(beforeOccurredAt.toString())
            args.add(beforeOccurredAt.toString())
            args.add(beforeStableKey)
        }
        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        val sql = """
            SELECT id, session_id, occurred_at, event_type, action, reason, control_source,
                   song_source, playback_state, details_json
            FROM playback_diagnostic_events
            $where
            ORDER BY occurred_at DESC, ('3:' || id) DESC
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val sessionId = c.getString(1)
                    val occurredAt = c.getLong(2)
                    val eventType = c.getString(3)
                    val action = c.getString(4)
                    val reason = c.getString(5)
                    val controlSource = c.getString(6)
                    val songSource = c.getString(7).ifBlank { null }
                    val state = c.getInt(8)
                    val details = LogSanitizer.sanitizeJsonString(c.getString(9))
                    val detail = gson.toJson(
                        linkedMapOf(
                            "kind" to "playback_diagnostic",
                            "id" to id,
                            "sessionId" to sessionId,
                            "eventType" to eventType,
                            "action" to action,
                            "reason" to reason,
                            "controlSource" to controlSource,
                            "songSource" to songSource,
                            "playbackState" to state,
                            "details" to runCatching { com.google.gson.JsonParser.parseString(details) }.getOrNull(),
                        ),
                    )
                    add(
                        UnifiedLogItem(
                            kind = UnifiedLogKind.PLAYBACK_DIAGNOSTIC,
                            stableKey = "3:$id",
                            id = id,
                            occurredAt = occurredAt,
                            category = LogCategory.PLAYBACK,
                            level = LogLevel.INFO,
                            title = "diag:$eventType",
                            summary = listOf(action, reason, controlSource).filter { it.isNotBlank() }.joinToString(" · "),
                            source = songSource,
                            traceId = sessionId,
                            uploaded = false,
                            detailJson = detail,
                        ),
                    )
                }
            }
        }
    }

    private fun querySourceTraces(
        db: android.database.sqlite.SQLiteDatabase,
        minLevel: LogLevel?,
        source: String?,
        traceId: String?,
        startTimeMs: Long?,
        endTimeMs: Long?,
        beforeOccurredAt: Long?,
        beforeStableKey: String?,
        limit: Int,
    ): List<UnifiedLogItem> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!source.isNullOrBlank()) {
            clauses.add("(UPPER(origin_source) = ? OR UPPER(actual_source) = ?)")
            val upper = source.trim().uppercase()
            args.add(upper)
            args.add(upper)
        }
        if (!traceId.isNullOrBlank()) {
            clauses.add("trace_id = ?")
            args.add(traceId.trim())
        }
        if (startTimeMs != null) {
            clauses.add("occurred_at >= ?")
            args.add(startTimeMs.toString())
        }
        if (endTimeMs != null) {
            clauses.add("occurred_at <= ?")
            args.add(endTimeMs.toString())
        }
        if (beforeOccurredAt != null && beforeStableKey != null) {
            clauses.add("(occurred_at < ? OR (occurred_at = ? AND ('4:' || trace_id) < ?))")
            args.add(beforeOccurredAt.toString())
            args.add(beforeOccurredAt.toString())
            args.add(beforeStableKey)
        }
        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        val sql = """
            SELECT trace_id, occurred_at, trigger_reason, origin_source, actual_source, final_outcome,
                   is_switched, failed_stage, error_summary, total_duration_ms, is_uploaded
            FROM playback_source_traces
            $where
            ORDER BY occurred_at DESC, ('4:' || trace_id) DESC
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val tId = c.getString(0)
                    val occurredAt = c.getLong(1)
                    val trigger = c.getString(2)
                    val originSource = c.getString(3)
                    val actualSource = if (c.isNull(4)) null else c.getString(4)
                    val outcome = c.getString(5)
                    val isSwitched = c.getInt(6) == 1
                    val failedStage = if (c.isNull(7)) null else c.getString(7)
                    val errSummary = if (c.isNull(8)) null else LogSanitizer.sanitizeText(c.getString(8), 256)
                    val durMs = c.getLong(9)
                    val uploaded = c.getInt(10) == 1
                    val lvl = if (!failedStage.isNullOrBlank()) LogLevel.WARN else LogLevel.INFO
                    if (minLevel != null && lvl.priority < minLevel.priority) continue
                    val detail = gson.toJson(
                        linkedMapOf(
                            "kind" to "playback_source_trace",
                            "traceId" to tId,
                            "triggerReason" to trigger,
                            "originSource" to originSource,
                            "actualSource" to actualSource,
                            "finalOutcome" to outcome,
                            "isSwitched" to isSwitched,
                            "failedStage" to failedStage,
                            "errorSummary" to errSummary,
                            "totalDurationMs" to durMs,
                            "uploaded" to uploaded,
                        ),
                    )
                    add(
                        UnifiedLogItem(
                            kind = UnifiedLogKind.PLAYBACK_SOURCE_TRACE,
                            stableKey = "4:$tId",
                            id = tId,
                            occurredAt = occurredAt,
                            category = LogCategory.SOURCE_MATCH,
                            level = lvl,
                            title = "source_match:$outcome",
                            summary = "$originSource -> ${actualSource ?: "-"} (${durMs}ms)",
                            source = actualSource ?: originSource,
                            traceId = tId,
                            uploaded = uploaded,
                            detailJson = detail,
                        ),
                    )
                }
            }
        }
    }

    private fun queryCount(db: android.database.sqlite.SQLiteDatabase, sql: String): Long {
        db.rawQuery(sql, null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }
}
