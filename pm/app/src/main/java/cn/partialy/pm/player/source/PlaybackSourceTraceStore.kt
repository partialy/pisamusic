package cn.partialy.pm.player.source

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.logging.db.LogDbOpenHelper
import cn.partialy.pm.logging.writer.LogDispatcher
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

interface PlaybackSourceTraceSink {
    fun insert(record: PlaybackSourceTraceRecord)
}

object NoOpPlaybackSourceTraceSink : PlaybackSourceTraceSink {
    override fun insert(record: PlaybackSourceTraceRecord) = Unit
}

class InMemoryPlaybackSourceTraceStore(
    private val maxRecords: Int = SqlitePlaybackSourceTraceStore.MAX_RECORDS,
) : PlaybackSourceTraceSink {
    private val records = ArrayList<PlaybackSourceTraceRecord>()

    @Synchronized
    override fun insert(record: PlaybackSourceTraceRecord) {
        records.removeAll { it.traceId == record.traceId }
        records.add(record)
        trimToLimit()
    }

    @Synchronized
    fun snapshot(): List<PlaybackSourceTraceRecord> = records.toList()

    @Synchronized
    fun pendingTraces(limit: Int = 100): List<PlaybackSourceTraceRecord> =
        records.filter { !it.isUploaded }
            .sortedWith(compareBy<PlaybackSourceTraceRecord> { it.occurredAt }.thenBy { it.traceId })
            .take(limit)

    @Synchronized
    fun markUploaded(traceIds: List<String>, uploadedAt: Long) {
        val set = traceIds.toSet()
        for (i in records.indices) {
            val item = records[i]
            if (item.traceId in set && !item.isUploaded) {
                records[i] = item.copy(isUploaded = true, uploadedAt = uploadedAt)
            }
        }
    }

    private fun trimToLimit() {
        var overflow = records.size - maxRecords
        if (overflow <= 0) return
        val uploadedOldest = records
            .filter { it.isUploaded }
            .sortedWith(compareBy<PlaybackSourceTraceRecord> { it.occurredAt }.thenBy { it.traceId })
            .take(overflow)
            .map { it.traceId }
            .toSet()
        if (uploadedOldest.isNotEmpty()) {
            records.removeAll { it.traceId in uploadedOldest }
            overflow = records.size - maxRecords
        }
        if (overflow > 0) {
            val unuploadedOldest = records
                .sortedWith(compareBy<PlaybackSourceTraceRecord> { it.occurredAt }.thenBy { it.traceId })
                .take(overflow)
                .map { it.traceId }
                .toSet()
            records.removeAll { it.traceId in unuploadedOldest }
        }
    }
}

@Singleton
class SqlitePlaybackSourceTraceStore @Inject constructor(
    private val helper: LogDbOpenHelper,
    private val dispatcher: LogDispatcher,
) : PlaybackSourceTraceSink {

    override fun insert(record: PlaybackSourceTraceRecord) {
        dispatcher.enqueueMaintenance("source_trace_insert") {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                db.insertWithOnConflict(
                    TABLE,
                    null,
                    record.toValues(),
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
                trimToLimit(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun pendingCount(): Int {
        dispatcher.flush(1500L)
        return helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE WHERE is_uploaded = 0",
            null,
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun totalCount(): Int {
        dispatcher.flush(1500L)
        return helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE",
            null,
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun pendingTraces(limit: Int = 100): List<PlaybackSourceTraceRecord> {
        dispatcher.flush(1500L)
        return helper.readableDatabase.query(
            TABLE,
            null,
            "is_uploaded = 0",
            null,
            null,
            null,
            "occurred_at ASC, trace_id ASC",
            limit.coerceIn(1, 500).toString(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.toRecord())
                }
            }
        }
    }

    fun markUploaded(traceIds: List<String>, uploadedAt: Long) {
        if (traceIds.isEmpty()) return
        dispatcher.enqueueMaintenance("source_trace_mark_uploaded") {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                val values = ContentValues().apply {
                    put("is_uploaded", 1)
                    put("uploaded_at", uploadedAt)
                }
                traceIds.chunked(100).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.update(
                        TABLE,
                        values,
                        "trace_id IN ($placeholders) AND is_uploaded = 0",
                        chunk.toTypedArray(),
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        dispatcher.flush(1500L)
    }

    private fun trimToLimit(db: SQLiteDatabase) {
        val count = db.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
        var overflow = count - MAX_RECORDS
        if (overflow <= 0) return

        val uploadedIds = oldestIds(db, "is_uploaded = 1", overflow)
        deleteIds(db, uploadedIds)
        overflow -= uploadedIds.size
        if (overflow > 0) {
            deleteIds(db, oldestIds(db, null, overflow))
        }
    }

    private fun oldestIds(db: SQLiteDatabase, selection: String?, limit: Int): List<String> =
        db.query(
            TABLE,
            arrayOf("trace_id"),
            selection,
            null,
            null,
            null,
            "occurred_at ASC, trace_id ASC",
            limit.toString(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(0))
                }
            }
        }

    private fun deleteIds(db: SQLiteDatabase, ids: List<String>) {
        ids.chunked(100).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            db.delete(TABLE, "trace_id IN ($placeholders)", chunk.toTypedArray())
        }
    }

    private fun PlaybackSourceTraceRecord.toValues() = ContentValues().apply {
        put("trace_id", traceId)
        put("occurred_at", occurredAt)
        put("trigger_reason", triggerReason)
        put("policy_revision", policyRevision)
        put("policy_mode", policyMode)
        put("entered_fallback", if (enteredFallback) 1 else 0)
        if (skipReason != null) put("skip_reason", skipReason) else putNull("skip_reason")
        put("try_order", tryOrder)
        put("origin_source", originSource)
        put("origin_song_id", originSongId)
        put("origin_title", originTitle)
        put("origin_artist", originArtist)
        if (originDurationSec != null) put("origin_duration_sec", originDurationSec) else putNull("origin_duration_sec")
        put("origin_info_json", originInfoJson)
        if (kwInfoJson != null) put("kw_info_json", kwInfoJson) else putNull("kw_info_json")
        if (wyInfoJson != null) put("wy_info_json", wyInfoJson) else putNull("wy_info_json")
        if (qqInfoJson != null) put("qq_info_json", qqInfoJson) else putNull("qq_info_json")
        if (kgInfoJson != null) put("kg_info_json", kgInfoJson) else putNull("kg_info_json")
        if (extraSourcesJson != null) put("extra_sources_json", extraSourcesJson) else putNull("extra_sources_json")
        put("final_outcome", finalOutcome)
        if (actualSource != null) put("actual_source", actualSource) else putNull("actual_source")
        if (actualSongId != null) put("actual_song_id", actualSongId) else putNull("actual_song_id")
        if (actualQualityKey != null) put("actual_quality_key", actualQualityKey) else putNull("actual_quality_key")
        put("is_switched", if (isSwitched) 1 else 0)
        put("from_match_cache", if (fromMatchCache) 1 else 0)
        put("from_physical_cache", if (fromPhysicalCache) 1 else 0)
        if (failedStage != null) put("failed_stage", failedStage) else putNull("failed_stage")
        if (errorSummary != null) put("error_summary", errorSummary) else putNull("error_summary")
        put("total_duration_ms", totalDurationMs)
        put("timeline_json", timelineJson)
        put("is_uploaded", if (isUploaded) 1 else 0)
        if (uploadedAt != null) put("uploaded_at", uploadedAt) else putNull("uploaded_at")
    }

    private fun Cursor.toRecord(): PlaybackSourceTraceRecord = PlaybackSourceTraceRecord(
        traceId = getString(getColumnIndexOrThrow("trace_id")),
        occurredAt = getLong(getColumnIndexOrThrow("occurred_at")),
        triggerReason = getString(getColumnIndexOrThrow("trigger_reason")),
        policyRevision = getInt(getColumnIndexOrThrow("policy_revision")),
        policyMode = getString(getColumnIndexOrThrow("policy_mode")),
        enteredFallback = getInt(getColumnIndexOrThrow("entered_fallback")) == 1,
        skipReason = optionalString("skip_reason"),
        tryOrder = getString(getColumnIndexOrThrow("try_order")),
        originSource = getString(getColumnIndexOrThrow("origin_source")),
        originSongId = getString(getColumnIndexOrThrow("origin_song_id")),
        originTitle = getString(getColumnIndexOrThrow("origin_title")),
        originArtist = getString(getColumnIndexOrThrow("origin_artist")),
        originDurationSec = optionalInt("origin_duration_sec"),
        originInfoJson = getString(getColumnIndexOrThrow("origin_info_json")),
        kwInfoJson = optionalString("kw_info_json"),
        wyInfoJson = optionalString("wy_info_json"),
        qqInfoJson = optionalString("qq_info_json"),
        kgInfoJson = optionalString("kg_info_json"),
        extraSourcesJson = optionalString("extra_sources_json"),
        finalOutcome = getString(getColumnIndexOrThrow("final_outcome")),
        actualSource = optionalString("actual_source"),
        actualSongId = optionalString("actual_song_id"),
        actualQualityKey = optionalString("actual_quality_key"),
        isSwitched = getInt(getColumnIndexOrThrow("is_switched")) == 1,
        fromMatchCache = getInt(getColumnIndexOrThrow("from_match_cache")) == 1,
        fromPhysicalCache = getInt(getColumnIndexOrThrow("from_physical_cache")) == 1,
        failedStage = optionalString("failed_stage"),
        errorSummary = optionalString("error_summary"),
        totalDurationMs = getLong(getColumnIndexOrThrow("total_duration_ms")),
        timelineJson = getString(getColumnIndexOrThrow("timeline_json")),
        isUploaded = getInt(getColumnIndexOrThrow("is_uploaded")) == 1,
        uploadedAt = optionalLong("uploaded_at"),
    )

    private fun Cursor.optionalString(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun Cursor.optionalInt(column: String): Int? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getInt(index)
    }

    private fun Cursor.optionalLong(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    companion object {
        const val TABLE = "playback_source_traces"
        const val MAX_RECORDS = 500
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackSourceTraceModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackSourceTraceSink(
        impl: SqlitePlaybackSourceTraceStore,
    ): PlaybackSourceTraceSink
}
