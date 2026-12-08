package cn.partialy.pm.logging.db

import android.database.sqlite.SQLiteDatabase

/**
 * 从 `LocalMusicDbOpenHelper` 精确提取的 4 张旧诊断表兼容 DDL（含 V2 换源字段），
 * 供新库 `pm_logs.db` 创建兼容表及单元测试校验。
 */
object LegacyLogSchema {
    val TABLE_PLAYBACK_FAULT_LOGS = """
        CREATE TABLE IF NOT EXISTS playback_fault_logs (
            id TEXT PRIMARY KEY,
            scene TEXT NOT NULL,
            failure_type TEXT NOT NULL,
            occurred_at INTEGER NOT NULL,
            method_name TEXT NOT NULL DEFAULT '',
            request_method TEXT NOT NULL DEFAULT '',
            request_url TEXT NOT NULL DEFAULT '',
            request_params_json TEXT NOT NULL DEFAULT '{}',
            nonce_id TEXT NOT NULL DEFAULT '',
            response_code INTEGER,
            response_body TEXT NOT NULL DEFAULT '',
            resolved_url TEXT NOT NULL DEFAULT '',
            error_type TEXT NOT NULL DEFAULT '',
            error_message TEXT NOT NULL DEFAULT '',
            stack_trace TEXT NOT NULL DEFAULT '',
            song_source TEXT NOT NULL DEFAULT '',
            song_id TEXT NOT NULL DEFAULT '',
            quality TEXT NOT NULL DEFAULT '',
            is_upload INTEGER NOT NULL DEFAULT 0,
            uploaded_at INTEGER
        )
    """.trimIndent()

    const val IDX_PLAYBACK_FAULT_UPLOAD_TIME =
        "CREATE INDEX IF NOT EXISTS idx_playback_fault_upload_time ON playback_fault_logs(is_upload, occurred_at)"

    const val IDX_PLAYBACK_FAULT_OCCURRED =
        "CREATE INDEX IF NOT EXISTS idx_playback_fault_occurred ON playback_fault_logs(occurred_at DESC)"

    val TABLE_PLAYBACK_FAULT_STATE = """
        CREATE TABLE IF NOT EXISTS playback_fault_state (
            id INTEGER PRIMARY KEY CHECK (id = 1),
            last_reported_at INTEGER
        )
    """.trimIndent()

    const val SEED_PLAYBACK_FAULT_STATE =
        "INSERT OR IGNORE INTO playback_fault_state(id, last_reported_at) VALUES (1, NULL)"

    val TABLE_PLAYBACK_DIAGNOSTIC_EVENTS = """
        CREATE TABLE IF NOT EXISTS playback_diagnostic_events (
            id TEXT PRIMARY KEY,
            session_id TEXT NOT NULL,
            occurred_at INTEGER NOT NULL,
            elapsed_realtime INTEGER NOT NULL,
            event_type TEXT NOT NULL,
            action TEXT NOT NULL DEFAULT '',
            reason TEXT NOT NULL DEFAULT '',
            control_source TEXT NOT NULL DEFAULT '',
            controller_package TEXT NOT NULL DEFAULT '',
            song_source TEXT NOT NULL DEFAULT '',
            song_id TEXT NOT NULL DEFAULT '',
            play_when_ready INTEGER NOT NULL DEFAULT 0,
            is_playing INTEGER NOT NULL DEFAULT 0,
            playback_state INTEGER NOT NULL DEFAULT 0,
            suppression_reason INTEGER NOT NULL DEFAULT 0,
            position_ms INTEGER NOT NULL DEFAULT 0,
            coexistence_mode TEXT NOT NULL DEFAULT '',
            screen_interactive INTEGER NOT NULL DEFAULT 0,
            output_device_types_json TEXT NOT NULL DEFAULT '[]',
            details_json TEXT NOT NULL DEFAULT '{}'
        )
    """.trimIndent()

    const val IDX_PLAYBACK_DIAGNOSTIC_TIME =
        "CREATE INDEX IF NOT EXISTS idx_playback_diagnostic_time ON playback_diagnostic_events(occurred_at DESC, elapsed_realtime DESC, id DESC)"

    const val IDX_PLAYBACK_DIAGNOSTIC_SESSION =
        "CREATE INDEX IF NOT EXISTS idx_playback_diagnostic_session ON playback_diagnostic_events(session_id, elapsed_realtime, id)"

    val TABLE_PLAYBACK_SOURCE_TRACES = """
        CREATE TABLE IF NOT EXISTS playback_source_traces (
            trace_id TEXT PRIMARY KEY,
            occurred_at INTEGER NOT NULL,
            trigger_reason TEXT NOT NULL DEFAULT 'initial',
            policy_revision INTEGER NOT NULL DEFAULT 0,
            policy_mode TEXT NOT NULL DEFAULT 'prefer',
            entered_fallback INTEGER NOT NULL DEFAULT 0,
            skip_reason TEXT,
            try_order TEXT NOT NULL DEFAULT '',
            origin_source TEXT NOT NULL,
            origin_song_id TEXT NOT NULL,
            origin_title TEXT NOT NULL DEFAULT '',
            origin_artist TEXT NOT NULL DEFAULT '',
            origin_duration_sec INTEGER,
            origin_info_json TEXT NOT NULL DEFAULT '{}',
            kw_info_json TEXT,
            wy_info_json TEXT,
            qq_info_json TEXT,
            kg_info_json TEXT,
            extra_sources_json TEXT,
            final_outcome TEXT NOT NULL,
            actual_source TEXT,
            actual_song_id TEXT,
            actual_quality_key TEXT,
            is_switched INTEGER NOT NULL DEFAULT 0,
            from_match_cache INTEGER NOT NULL DEFAULT 0,
            from_physical_cache INTEGER NOT NULL DEFAULT 0,
            failed_stage TEXT,
            error_summary TEXT,
            total_duration_ms INTEGER NOT NULL DEFAULT 0,
            timeline_json TEXT NOT NULL DEFAULT '[]',
            is_uploaded INTEGER NOT NULL DEFAULT 0,
            uploaded_at INTEGER
        )
    """.trimIndent()

    const val IDX_PST_OCCURRED_AT =
        "CREATE INDEX IF NOT EXISTS idx_pst_occurred_at ON playback_source_traces(occurred_at DESC)"

    const val IDX_PST_UPLOAD_OCCURRED =
        "CREATE INDEX IF NOT EXISTS idx_pst_upload_occurred ON playback_source_traces(is_uploaded, occurred_at ASC)"

    val ALL_DDL: List<String> = listOf(
        TABLE_PLAYBACK_FAULT_LOGS,
        IDX_PLAYBACK_FAULT_UPLOAD_TIME,
        IDX_PLAYBACK_FAULT_OCCURRED,
        TABLE_PLAYBACK_FAULT_STATE,
        SEED_PLAYBACK_FAULT_STATE,
        TABLE_PLAYBACK_DIAGNOSTIC_EVENTS,
        IDX_PLAYBACK_DIAGNOSTIC_TIME,
        IDX_PLAYBACK_DIAGNOSTIC_SESSION,
        TABLE_PLAYBACK_SOURCE_TRACES,
        IDX_PST_OCCURRED_AT,
        IDX_PST_UPLOAD_OCCURRED,
    )

    fun createAll(db: SQLiteDatabase) {
        ALL_DDL.forEach(db::execSQL)
    }
}
