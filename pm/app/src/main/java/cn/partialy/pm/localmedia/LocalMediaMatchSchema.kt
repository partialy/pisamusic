package cn.partialy.pm.localmedia

import android.database.sqlite.SQLiteDatabase

internal object LocalMediaMatchSchema {
    fun upgrade(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE local_lyric_match ADD COLUMN match_method TEXT NOT NULL DEFAULT 'MANUAL'")
        db.execSQL("ALTER TABLE local_lyric_match ADD COLUMN match_score REAL")
        db.execSQL("ALTER TABLE local_lyric_match ADD COLUMN file_signature TEXT")
        db.execSQL("ALTER TABLE cover_index ADD COLUMN match_method TEXT")
        db.execSQL("ALTER TABLE cover_index ADD COLUMN source_type TEXT")
        db.execSQL("ALTER TABLE cover_index ADD COLUMN source_song_id TEXT")
        db.execSQL("ALTER TABLE cover_index ADD COLUMN file_signature TEXT")
        db.execSQL("ALTER TABLE cover_index ADD COLUMN resource_revision INTEGER NOT NULL DEFAULT 0")
        createTables(db)
    }

    private fun createTables(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS local_media_match (
                local_record_id TEXT PRIMARY KEY NOT NULL,
                song_key TEXT NOT NULL,
                file_signature TEXT,
                source_type TEXT,
                source_song_id TEXT,
                source_song_name TEXT,
                source_artist TEXT,
                source_album TEXT,
                source_duration_ms INTEGER,
                match_method TEXT,
                match_score REAL,
                lyric_status TEXT NOT NULL DEFAULT 'PENDING',
                cover_status TEXT NOT NULL DEFAULT 'PENDING',
                last_error_code TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_media_match_key ON local_media_match(song_key)")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS local_media_match_jobs (
                job_id TEXT PRIMARY KEY NOT NULL,
                scope_type TEXT NOT NULL,
                scope_snapshot TEXT NOT NULL,
                options_json TEXT NOT NULL,
                state TEXT NOT NULL,
                generation INTEGER NOT NULL DEFAULT 0,
                total INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                finished_at INTEGER,
                last_error_code TEXT
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS local_media_match_items (
                job_id TEXT NOT NULL,
                local_record_id TEXT NOT NULL,
                song_key TEXT NOT NULL,
                file_signature TEXT,
                state TEXT NOT NULL,
                lyric_status TEXT NOT NULL,
                cover_status TEXT NOT NULL,
                attempt_count INTEGER NOT NULL DEFAULT 0,
                next_retry_at INTEGER,
                last_error_code TEXT,
                generation INTEGER NOT NULL DEFAULT 0,
                lease_until INTEGER,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(job_id,local_record_id)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_media_items_state ON local_media_match_items(job_id,state,next_retry_at)")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS local_media_match_candidates (
                job_id TEXT NOT NULL,
                local_record_id TEXT NOT NULL,
                source_type TEXT NOT NULL,
                source_song_id TEXT NOT NULL,
                metadata_json TEXT NOT NULL,
                score REAL NOT NULL,
                rank INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                PRIMARY KEY(job_id,local_record_id,source_type,source_song_id)
            )
        """.trimIndent())
    }
}
