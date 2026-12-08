package cn.partialy.pm.logging.db

import android.database.sqlite.SQLiteDatabase

/**
 * `pm_logs.db` V1 新增表与索引定义。
 */
object LogSchema {
    const val DB_NAME = "pm_logs.db"
    const val DB_VERSION = 1

    val TABLE_LOG_EVENTS = """
        CREATE TABLE IF NOT EXISTS log_events (
            seq INTEGER PRIMARY KEY AUTOINCREMENT,
            event_id TEXT NOT NULL UNIQUE,
            trace_id TEXT,
            span_id TEXT,
            parent_span_id TEXT,
            session_id TEXT,
            account_scope TEXT NOT NULL DEFAULT 'guest',
            occurred_at INTEGER NOT NULL,
            elapsed_ms INTEGER NOT NULL,
            category TEXT NOT NULL,
            level INTEGER NOT NULL,
            event_name TEXT NOT NULL,
            outcome TEXT,
            source TEXT,
            duration_ms INTEGER,
            error_code TEXT,
            message TEXT NOT NULL DEFAULT '',
            payload_json TEXT NOT NULL DEFAULT '{}',
            app_version TEXT NOT NULL,
            schema_version INTEGER NOT NULL DEFAULT 1
        )
    """.trimIndent()

    const val IDX_LOG_TIME =
        "CREATE INDEX IF NOT EXISTS idx_log_time ON log_events(occurred_at DESC, seq DESC)"

    const val IDX_LOG_CATEGORY_TIME =
        "CREATE INDEX IF NOT EXISTS idx_log_category_time ON log_events(category, occurred_at DESC, seq DESC)"

    const val IDX_LOG_TRACE =
        "CREATE INDEX IF NOT EXISTS idx_log_trace ON log_events(trace_id, elapsed_ms, seq)"

    const val IDX_LOG_LEVEL_TIME =
        "CREATE INDEX IF NOT EXISTS idx_log_level_time ON log_events(level, occurred_at DESC)"

    const val IDX_LOG_ACCOUNT_TIME =
        "CREATE INDEX IF NOT EXISTS idx_log_account_time ON log_events(account_scope, occurred_at DESC, seq DESC)"

    val TABLE_LOG_MIGRATIONS = """
        CREATE TABLE IF NOT EXISTS log_migrations (
            migration_key TEXT PRIMARY KEY,
            status TEXT NOT NULL,
            last_key TEXT,
            copied_count INTEGER NOT NULL DEFAULT 0,
            source_count INTEGER,
            source_digest TEXT,
            verified_at INTEGER,
            updated_at INTEGER NOT NULL,
            last_error TEXT
        )
    """.trimIndent()

    val TABLE_LOG_UPLOAD_BATCHES = """
        CREATE TABLE IF NOT EXISTS log_upload_batches (
            batch_id TEXT PRIMARY KEY,
            protocol TEXT NOT NULL,
            state TEXT NOT NULL,
            payload_digest TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            attempt_count INTEGER NOT NULL DEFAULT 0,
            next_retry_at INTEGER,
            last_error TEXT
        )
    """.trimIndent()

    val TABLE_LOG_UPLOAD_ITEMS = """
        CREATE TABLE IF NOT EXISTS log_upload_items (
            batch_id TEXT NOT NULL REFERENCES log_upload_batches(batch_id) ON DELETE CASCADE,
            event_kind TEXT NOT NULL,
            event_id TEXT NOT NULL,
            state TEXT NOT NULL,
            PRIMARY KEY(batch_id, event_kind, event_id)
        )
    """.trimIndent()

    const val IDX_LOG_UPLOAD_ITEM =
        "CREATE INDEX IF NOT EXISTS idx_log_upload_item ON log_upload_items(event_kind, event_id, state)"

    val ALL_DDL: List<String> = listOf(
        TABLE_LOG_EVENTS,
        IDX_LOG_TIME,
        IDX_LOG_CATEGORY_TIME,
        IDX_LOG_TRACE,
        IDX_LOG_LEVEL_TIME,
        IDX_LOG_ACCOUNT_TIME,
        TABLE_LOG_MIGRATIONS,
        TABLE_LOG_UPLOAD_BATCHES,
        TABLE_LOG_UPLOAD_ITEMS,
        IDX_LOG_UPLOAD_ITEM,
    )

    fun createAll(db: SQLiteDatabase) {
        ALL_DDL.forEach(db::execSQL)
    }
}
