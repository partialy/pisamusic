package cn.partialy.pm.logging.upload

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogHardLimits
import cn.partialy.pm.logging.LogPolicyStore
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.db.LogDbOpenHelper
import cn.partialy.pm.logging.writer.LogDispatcher
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.utils.ServerDevicePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class ClientLogBatchUploadEventDto(
    val eventId: String,
    val traceId: String? = null,
    val spanId: String? = null,
    val parentSpanId: String? = null,
    val sessionId: String? = null,
    val occurredAt: Long,
    val elapsedMs: Long,
    val category: String,
    val level: String,
    val eventName: String,
    val outcome: String? = null,
    val source: String? = null,
    val durationMs: Long? = null,
    val errorCode: String? = null,
    val message: String,
    val payloadJson: String,
    val schemaVersion: Int = 1,
)

data class ClientLogBatchUploadRequest(
    val batchId: String,
    val platform: String = "android",
    val deviceId: String,
    val appVersion: String,
    val triggerMode: String,
    val policyRevision: Long,
    val events: List<ClientLogBatchUploadEventDto>,
)

data class ClientLogBatchUploadData(
    val batchId: String = "",
    val receivedCount: Int = 0,
    val acceptedIds: List<String> = emptyList(),
    val duplicateIds: List<String> = emptyList(),
    val rejectedIds: List<String> = emptyList(),
)

data class ClientLogBatchUploadResponse(
    val code: Int = 0,
    val msg: String? = null,
    val success: Boolean = false,
    val data: ClientLogBatchUploadData? = null,
)

@Singleton
class LogUploadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dbHelper: LogDbOpenHelper,
    private val dispatcher: LogDispatcher,
    private val policyStore: LogPolicyStore,
    private val systemApiService: SystemApiService,
) {
    private val activeUploads = ConcurrentHashMap.newKeySet<Job>()

    fun cancelInFlightForClear() {
        activeUploads.forEach { it.cancel() }
    }

    private val prefs by lazy {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /**
     * 维护自动上报未来事件窗口起点：开启自动上报时记录起点，关闭时清空；
     * 确保自动上报仅选取开启后的未来事件，不追溯历史。
     */
    fun syncAutoUploadWindow(effectiveAutoUpload: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val current = prefs.getLong(KEY_AUTO_WINDOW_START_MS, 0L)
        if (effectiveAutoUpload) {
            if (current <= 0L) {
                prefs.edit().putLong(KEY_AUTO_WINDOW_START_MS, nowMs).apply()
            }
        } else if (current > 0L) {
            prefs.edit().remove(KEY_AUTO_WINDOW_START_MS).apply()
        }
    }

    /**
     * 手动/自动/反馈附带上报一批脱敏通用日志（严格仅登录态可用，访客直接返回 null）。
     */
    suspend fun uploadBatch(
        triggerMode: String,
        maxEvents: Int = LogHardLimits.MAX_BATCH_EVENTS,
        traceIdFilter: String? = null,
    ): ClientLogBatchUploadData? = withContext(Dispatchers.IO) {
        val logGeneration = dispatcher.generation()
        val job = currentCoroutineContext()[Job] ?: return@withContext null
        activeUploads.add(job)
        try {
            if (!dispatcher.isCurrentGeneration(logGeneration)) return@withContext null
            uploadCurrentBatch(triggerMode, maxEvents, traceIdFilter, logGeneration)
        } finally {
            activeUploads.remove(job)
        }
    }

    private suspend fun uploadCurrentBatch(
        triggerMode: String,
        maxEvents: Int,
        traceIdFilter: String?,
        logGeneration: Long,
    ): ClientLogBatchUploadData? {
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn || session.token.isBlank()) {
            return null
        }

        val nowMs = System.currentTimeMillis()
        val policy = policyStore.current()
        if (!policy.enabled) return null
        if (triggerMode == "auto") {
            if (!policy.isAutoUploadEffective(nowMs)) return null
        } else if (!policy.manualUploadEnabled) {
            return null
        }

        val accountScope = PmLoggerRuntime.currentAccountScope(context)
        val remainingDailyEvents = if (triggerMode == "auto") {
            remainingDailyEventBudget(accountScope, policy.dailyMaxEvents, nowMs)
        } else {
            Int.MAX_VALUE
        }
        val remainingDailyBytes = if (triggerMode == "auto") {
            remainingDailyByteBudget(accountScope, policy.dailyMaxBytes, nowMs)
        } else {
            Int.MAX_VALUE
        }
        if (remainingDailyEvents <= 0 || remainingDailyBytes <= 0) {
            return null
        }

        dispatcher.flush(1500L)
        val windowStartMs = if (triggerMode == "auto") prefs.getLong(KEY_AUTO_WINDOW_START_MS, 0L) else 0L
        val targetCount = minOf(maxEvents.coerceIn(1, policy.batchMaxEvents), remainingDailyEvents)
        val candidates = selectEligibleEvents(
            accountScope = accountScope,
            triggerMode = triggerMode,
            maxEvents = targetCount,
            minOccurredAt = windowStartMs.takeIf { it > 0L },
            traceIdFilter = traceIdFilter?.trim()?.takeIf { it.isNotEmpty() },
        )
        if (candidates.isEmpty()) return null

        val maxBatchBytes = minOf(policy.batchMaxBytes, remainingDailyBytes)
        val (limited, estimatedBytes) = fitBatchBytesLimit(candidates, maxBatchBytes)
        if (limited.isEmpty()) return null

        val batchId = UUID.randomUUID().toString()
        val deviceId = ServerDevicePrefs.getDeviceId(context).trim().ifBlank { "unknown" }
        persistPendingBatch(batchId, triggerMode, limited, logGeneration)
        if (!dispatcher.isCurrentGeneration(logGeneration)) return null

        val response = try {
            systemApiService.submitClientLogBatch(
                authorization = "Bearer ${session.token}",
                deviceId = deviceId,
                body = ClientLogBatchUploadRequest(
                    batchId = batchId,
                    platform = "android",
                    deviceId = deviceId,
                    appVersion = BuildConfig.VERSION_NAME,
                    triggerMode = triggerMode,
                    policyRevision = policy.revision,
                    events = limited,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Throwable) {
            markBatchFailed(batchId, err.message ?: err::class.java.simpleName)
            throw err
        }

        if (!dispatcher.isCurrentGeneration(logGeneration)) return null
        if (!response.success || response.data == null) {
            val msg = response.msg?.takeIf { it.isNotBlank() } ?: "通用日志上报失败"
            markBatchFailed(batchId, msg)
            error(msg)
        }

        markBatchAcked(batchId, response.data.acceptedIds, response.data.duplicateIds, response.data.rejectedIds)
        if (triggerMode == "auto") {
            val sentCount = response.data.acceptedIds.size + response.data.duplicateIds.size
            if (sentCount > 0) {
                recordDailyAutoUsage(accountScope, sentCount, estimatedBytes, nowMs)
            }
        }
        return response.data
    }

    /**
     * 仅上报指定 Trace ID 关联的通用诊断链路（手动触发，登录态校验）。
     */
    suspend fun uploadTrace(traceId: String): ClientLogBatchUploadData? {
        if (traceId.isBlank()) return null
        return uploadBatch(
            triggerMode = "manual",
            maxEvents = LogHardLimits.MAX_BATCH_EVENTS,
            traceIdFilter = traceId,
        )
    }

    fun cancelPendingForAccountSwitch() {
        prefs.edit().remove(KEY_AUTO_WINDOW_START_MS).apply()
        dispatcher.enqueueMaintenance("cancel_pending_upload_batches") {
            runCatching {
                val db = dbHelper.writableDatabase
                db.beginTransaction()
                try {
                    db.execSQL(
                        "UPDATE log_upload_batches SET state = 'cancelled', updated_at = ? WHERE state IN ('pending', 'uploading', 'retry')",
                        arrayOf(System.currentTimeMillis()),
                    )
                    db.execSQL("UPDATE log_upload_items SET state = 'cancelled' WHERE state IN ('pending', 'uploading', 'retry')")
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }

    private fun selectEligibleEvents(
        accountScope: String,
        triggerMode: String,
        maxEvents: Int,
        minOccurredAt: Long? = null,
        traceIdFilter: String? = null,
    ): List<ClientLogBatchUploadEventDto> {
        val policy = policyStore.current()
        val db = dbHelper.readableDatabase
        val clauses = mutableListOf(
            "account_scope = ?",
            """
            NOT EXISTS (
                SELECT 1 FROM log_upload_items i
                WHERE i.event_kind = 'log_event'
                  AND i.event_id = log_events.event_id
                  AND i.state IN ('acked', 'rejected')
            )
            """.trimIndent(),
        )
        val args = mutableListOf(accountScope)
        if (minOccurredAt != null) {
            clauses.add("occurred_at >= ?")
            args.add(minOccurredAt.toString())
        }
        if (traceIdFilter != null) {
            clauses.add("trace_id = ?")
            args.add(traceIdFilter)
        }
        val sql = """
            SELECT event_id, trace_id, span_id, parent_span_id, session_id,
                   occurred_at, elapsed_ms, category, level, event_name,
                   outcome, source, duration_ms, error_code, message, payload_json, schema_version
            FROM log_events
            WHERE ${clauses.joinToString(" AND ")}
            ORDER BY occurred_at DESC, seq DESC
            LIMIT ${maxEvents * 2}
        """.trimIndent()

        val result = mutableListOf<ClientLogBatchUploadEventDto>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext() && result.size < maxEvents) {
                val catWire = c.getString(7)
                val cat = LogCategory.fromWireName(catWire) ?: continue
                val levelPri = c.getInt(8)
                val level = cn.partialy.pm.logging.LogLevel.fromPriority(levelPri)
                val modPolicy = policy.policyFor(cat)
                if (!modPolicy.enabled) continue
                if (level.priority < modPolicy.captureMinLevel.priority) continue
                if (triggerMode == "auto") {
                    if (!modPolicy.autoUploadEnabled) continue
                    if (level.priority < modPolicy.autoUploadMinLevel.priority) continue
                } else {
                    if (!modPolicy.manualUploadEnabled) continue
                }
                result.add(
                    ClientLogBatchUploadEventDto(
                        eventId = c.getString(0),
                        traceId = if (c.isNull(1)) null else c.getString(1),
                        spanId = if (c.isNull(2)) null else c.getString(2),
                        parentSpanId = if (c.isNull(3)) null else c.getString(3),
                        sessionId = if (c.isNull(4)) null else c.getString(4),
                        occurredAt = c.getLong(5),
                        elapsedMs = c.getLong(6),
                        category = catWire,
                        level = level.wireName,
                        eventName = c.getString(9),
                        outcome = if (c.isNull(10)) null else c.getString(10),
                        source = if (c.isNull(11)) null else c.getString(11),
                        durationMs = if (c.isNull(12)) null else c.getLong(12),
                        errorCode = if (c.isNull(13)) null else c.getString(13),
                        message = c.getString(14),
                        payloadJson = c.getString(15),
                        schemaVersion = c.getInt(16),
                    ),
                )
            }
        }
        return result
    }

    private fun fitBatchBytesLimit(
        events: List<ClientLogBatchUploadEventDto>,
        maxBytes: Int,
    ): Pair<List<ClientLogBatchUploadEventDto>, Int> {
        val out = mutableListOf<ClientLogBatchUploadEventDto>()
        var bytes = 512
        for (e in events) {
            val est = (e.message.length + e.payloadJson.length + 256) * 2
            if (out.isNotEmpty() && bytes + est > maxBytes) break
            out.add(e)
            bytes += est
        }
        return out to bytes
    }

    private fun computeDigest(events: List<ClientLogBatchUploadEventDto>): String = runCatching {
        val raw = events.joinToString(",") { it.eventId }
        MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray())
            .take(12)
            .joinToString("") { "%02x".format(it) }
    }.getOrDefault("${events.size}")

    private fun persistPendingBatch(
        batchId: String,
        protocol: String,
        events: List<ClientLogBatchUploadEventDto>,
        logGeneration: Long,
    ) {
        val now = System.currentTimeMillis()
        val digest = computeDigest(events)
        dispatcher.enqueueMaintenance("persist_upload_batch") {
            if (dispatcher.generation() != logGeneration) return@enqueueMaintenance
            val db = dbHelper.writableDatabase
            db.beginTransaction()
            try {
                val batchVals = ContentValues().apply {
                    put("batch_id", batchId)
                    put("protocol", protocol)
                    put("state", "uploading")
                    put("payload_digest", digest)
                    put("created_at", now)
                    put("updated_at", now)
                    put("attempt_count", 1)
                }
                db.insertWithOnConflict("log_upload_batches", null, batchVals, SQLiteDatabase.CONFLICT_REPLACE)
                for (evt in events) {
                    val itemVals = ContentValues().apply {
                        put("batch_id", batchId)
                        put("event_kind", "log_event")
                        put("event_id", evt.eventId)
                        put("state", "uploading")
                    }
                    db.insertWithOnConflict("log_upload_items", null, itemVals, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        dispatcher.flush(1500L)
    }

    private fun markBatchAcked(
        batchId: String,
        acceptedIds: List<String>,
        duplicateIds: List<String>,
        rejectedIds: List<String>,
    ) {
        val now = System.currentTimeMillis()
        dispatcher.enqueueMaintenance("ack_upload_batch") {
            val db = dbHelper.writableDatabase
            db.beginTransaction()
            try {
                val acked = (acceptedIds + duplicateIds).distinct()
                for (id in acked) {
                    db.execSQL(
                        "UPDATE log_upload_items SET state = 'acked' WHERE batch_id = ? AND event_id = ?",
                        arrayOf(batchId, id),
                    )
                }
                for (id in rejectedIds) {
                    db.execSQL(
                        "UPDATE log_upload_items SET state = 'rejected' WHERE batch_id = ? AND event_id = ?",
                        arrayOf(batchId, id),
                    )
                }
                db.execSQL(
                    "UPDATE log_upload_batches SET state = 'completed', updated_at = ? WHERE batch_id = ?",
                    arrayOf<Any>(now, batchId),
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        dispatcher.flush(1500L)
    }

    private fun markBatchFailed(batchId: String, errorMsg: String) {
        val now = System.currentTimeMillis()
        dispatcher.enqueueMaintenance("fail_upload_batch") {
            val db = dbHelper.writableDatabase
            db.beginTransaction()
            try {
                db.execSQL(
                    "UPDATE log_upload_batches SET state = 'retry', updated_at = ?, last_error = ? WHERE batch_id = ?",
                    arrayOf<Any>(now, errorMsg.take(256), batchId),
                )
                db.execSQL(
                    "UPDATE log_upload_items SET state = 'retry' WHERE batch_id = ? AND state = 'uploading'",
                    arrayOf(batchId),
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun utcDayKey(nowMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(nowMs))
    }

    private fun remainingDailyEventBudget(accountScope: String, maxDailyEvents: Int, nowMs: Long): Int {
        val day = utcDayKey(nowMs)
        val savedDay = prefs.getString("${KEY_DAILY_DAY_PREFIX}$accountScope", null)
        val used = if (savedDay == day) prefs.getInt("${KEY_DAILY_EVENTS_PREFIX}$accountScope", 0) else 0
        return (maxDailyEvents - used).coerceAtLeast(0)
    }

    private fun remainingDailyByteBudget(accountScope: String, maxDailyBytes: Int, nowMs: Long): Int {
        val day = utcDayKey(nowMs)
        val savedDay = prefs.getString("${KEY_DAILY_DAY_PREFIX}$accountScope", null)
        val used = if (savedDay == day) prefs.getInt("${KEY_DAILY_BYTES_PREFIX}$accountScope", 0) else 0
        return (maxDailyBytes - used).coerceAtLeast(0)
    }

    private fun recordDailyAutoUsage(accountScope: String, eventsDelta: Int, bytesDelta: Int, nowMs: Long) {
        val day = utcDayKey(nowMs)
        val savedDay = prefs.getString("${KEY_DAILY_DAY_PREFIX}$accountScope", null)
        val prevEvents = if (savedDay == day) prefs.getInt("${KEY_DAILY_EVENTS_PREFIX}$accountScope", 0) else 0
        val prevBytes = if (savedDay == day) prefs.getInt("${KEY_DAILY_BYTES_PREFIX}$accountScope", 0) else 0
        prefs.edit()
            .putString("${KEY_DAILY_DAY_PREFIX}$accountScope", day)
            .putInt("${KEY_DAILY_EVENTS_PREFIX}$accountScope", prevEvents + eventsDelta)
            .putInt("${KEY_DAILY_BYTES_PREFIX}$accountScope", prevBytes + bytesDelta)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "pm_log_upload_prefs"
        const val KEY_AUTO_WINDOW_START_MS = "auto_window_start_ms"
        const val KEY_DAILY_DAY_PREFIX = "daily_day_"
        const val KEY_DAILY_EVENTS_PREFIX = "daily_events_"
        const val KEY_DAILY_BYTES_PREFIX = "daily_bytes_"
    }
}
