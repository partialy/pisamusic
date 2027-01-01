package cn.partialy.pm.download.task

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal const val DOWNLOAD_HISTORY_WHERE = "status IN ('COMPLETED','FAILED','CANCELLED')"
internal const val DOWNLOAD_HISTORY_TIME = "COALESCE(completed_at, updated_at)"
internal const val DOWNLOAD_HISTORY_ORDER = "$DOWNLOAD_HISTORY_TIME DESC, id DESC"

internal class DownloadTaskDbOpenHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS download_tasks (
                id TEXT PRIMARY KEY,
                song_id TEXT NOT NULL,
                source TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL DEFAULT '',
                album TEXT,
                cover_url TEXT NOT NULL DEFAULT '',
                quality_key TEXT NOT NULL,
                file_name TEXT,
                target_path TEXT,
                sidecar_paths_json TEXT NOT NULL DEFAULT '[]',
                status TEXT NOT NULL,
                progress INTEGER NOT NULL DEFAULT 0,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                total_bytes INTEGER NOT NULL DEFAULT 0,
                error_message TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                completed_at INTEGER,
                metadata_status TEXT NOT NULL DEFAULT 'UNKNOWN',
                metadata_warning TEXT,
                attempt_generation INTEGER NOT NULL DEFAULT 0,
                resume_etag TEXT, resume_last_modified TEXT, resume_total_bytes INTEGER,
                resume_quality_key TEXT, resume_resource_identity TEXT, resume_file_modified INTEGER, pause_reason TEXT,
                music_service_extra TEXT,
                duration_ms INTEGER,
                server_download_batch_id TEXT,
                destination_snapshot_json TEXT,
                staging_path TEXT,
                staging_manifest_json TEXT,
                final_ref_json TEXT,
                final_sidecar_refs_json TEXT,
                save_error TEXT,
                download_protocol_version INTEGER NOT NULL DEFAULT 2,
                actual_download_source TEXT, actual_download_song_id TEXT, actual_download_quality_key TEXT,
                download_resource_identity TEXT, download_downgraded INTEGER NOT NULL DEFAULT 0,
                row_revision INTEGER NOT NULL DEFAULT 0,
                local_metadata_json TEXT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_download_tasks_updated ON download_tasks(updated_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_download_tasks_status ON download_tasks(status, updated_at DESC)")
        createStorageJournals(db)
        createHistoryIndex(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE download_tasks ADD COLUMN metadata_status TEXT NOT NULL DEFAULT 'UNKNOWN'")
            db.execSQL("ALTER TABLE download_tasks ADD COLUMN metadata_warning TEXT")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE download_tasks ADD COLUMN attempt_generation INTEGER NOT NULL DEFAULT 0")
            listOf("resume_etag TEXT", "resume_last_modified TEXT", "resume_total_bytes INTEGER", "resume_quality_key TEXT", "resume_resource_identity TEXT", "resume_file_modified INTEGER", "pause_reason TEXT").forEach {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN $it")
            }
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE download_tasks ADD COLUMN music_service_extra TEXT")
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE download_tasks ADD COLUMN server_download_batch_id TEXT")
        }
        if (oldVersion < 6) {
            listOf(
                "destination_snapshot_json TEXT",
                "staging_path TEXT",
                "staging_manifest_json TEXT",
                "final_ref_json TEXT",
                "final_sidecar_refs_json TEXT",
                "save_error TEXT",
                "row_revision INTEGER NOT NULL DEFAULT 0",
            ).forEach { db.execSQL("ALTER TABLE download_tasks ADD COLUMN $it") }
            createStorageJournals(db)
        }
        if (oldVersion < 7) createHistoryIndex(db)
        if (oldVersion < 8) listOf("download_protocol_version INTEGER NOT NULL DEFAULT 2", "actual_download_source TEXT", "actual_download_song_id TEXT", "actual_download_quality_key TEXT", "download_resource_identity TEXT", "download_downgraded INTEGER NOT NULL DEFAULT 0").forEach { db.execSQL("ALTER TABLE download_tasks ADD COLUMN $it") }
        if (oldVersion < 9) db.execSQL("ALTER TABLE download_tasks ADD COLUMN duration_ms INTEGER")
        if (oldVersion < 10) {
            db.execSQL("ALTER TABLE download_tasks ADD COLUMN local_metadata_json TEXT")
            if (oldVersion >= 6) {
                db.execSQL("ALTER TABLE download_repair_journal ADD COLUMN updates_download INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE download_repair_journal ADD COLUMN physical_key TEXT")
            }
        }
    }

    private fun createHistoryIndex(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_download_history_order ON download_tasks($DOWNLOAD_HISTORY_ORDER) WHERE $DOWNLOAD_HISTORY_WHERE",
        )
    }

    private fun createStorageJournals(db: SQLiteDatabase) {
        // Do not cascade deletion: uncommitted external objects may still need explicit recovery.
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS download_artifact_journal (
                task_id TEXT NOT NULL,
                generation INTEGER NOT NULL,
                artifact_id TEXT NOT NULL,
                destination_json TEXT NOT NULL,
                state TEXT NOT NULL,
                ref_json TEXT,
                temporary_name TEXT NOT NULL,
                expected_name TEXT NOT NULL,
                expected_size INTEGER NOT NULL,
                sha256 TEXT NOT NULL,
                cleanup_pending INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(task_id, generation, artifact_id)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS download_repair_journal (
                repair_id TEXT PRIMARY KEY,
                stable_ref TEXT NOT NULL,
                original_backup TEXT NOT NULL,
                repaired_stage TEXT NOT NULL,
                original_hash TEXT NOT NULL,
                repaired_hash TEXT NOT NULL,
                state TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                updates_download INTEGER NOT NULL DEFAULT 1,
                physical_key TEXT
            )
        """.trimIndent())
    }

    companion object {
        private const val DB_NAME = "pm_download_tasks.db"
        private const val DB_VERSION = 10
    }
}
