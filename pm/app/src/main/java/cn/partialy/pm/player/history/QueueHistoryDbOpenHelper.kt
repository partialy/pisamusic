package cn.partialy.pm.player.history

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class QueueHistoryDbOpenHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "pm_queue_history.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE queue_history (
                id TEXT PRIMARY KEY NOT NULL,
                source_id TEXT,
                title TEXT,
                cover_url TEXT,
                song_count INTEGER NOT NULL,
                current_song_key TEXT,
                current_song_name TEXT,
                position_ms INTEGER NOT NULL,
                play_mode TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE queue_history_items (
                history_id TEXT NOT NULL REFERENCES queue_history(id) ON DELETE CASCADE,
                queue_type INTEGER NOT NULL,
                sort_index INTEGER NOT NULL,
                song_key TEXT NOT NULL,
                song_json TEXT,
                PRIMARY KEY (history_id, queue_type, sort_index)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX idx_queue_history_updated ON queue_history(updated_at DESC, id DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}
