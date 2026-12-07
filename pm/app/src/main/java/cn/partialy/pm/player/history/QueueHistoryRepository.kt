package cn.partialy.pm.player.history

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import cn.partialy.pm.player.PersistedSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class QueueHistoryRepository(context: Context) {
    private val helper = QueueHistoryDbOpenHelper(context)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()

    private suspend fun <T> io(block: () -> T): T = mutex.withLock {
        withContext(Dispatchers.IO) { block() }
    }

    suspend fun archive(snapshot: QueueHistorySnapshot) = io {
        if (snapshot.songs.isEmpty()) return@io
        val db = helper.writableDatabase
        val s = snapshot.summary
        db.beginTransaction()
        try {
            db.delete("queue_history", "id=?", arrayOf(s.id))
            db.insertOrThrow("queue_history", null, ContentValues().apply {
                put("id", s.id); put("source_id", s.origin.sourceId); put("title", s.origin.title)
                put("cover_url", s.origin.coverUrl); put("song_count", snapshot.songs.size)
                put("current_song_key", s.currentSongKey); put("current_song_name", s.currentSongName)
                put("position_ms", s.positionMs); put("play_mode", s.playMode)
                put("created_at", s.createdAt); put("updated_at", s.updatedAt)
            })
            val insert = db.compileStatement("INSERT INTO queue_history_items(history_id,queue_type,sort_index,song_key,song_json) VALUES(?,?,?,?,?)")
            insert.use { stmt ->
                fun add(type: Long, index: Int, key: String, payload: String?) {
                    stmt.clearBindings()
                    stmt.bindString(1, s.id); stmt.bindLong(2, type)
                    stmt.bindLong(3, index.toLong()); stmt.bindString(4, key)
                    if (payload == null) stmt.bindNull(5) else stmt.bindString(5, payload)
                    stmt.executeInsert()
                }
                snapshot.songs.forEachIndexed { index, song ->
                    add(0, index, "${song.type}_${song.id}", json.encodeToString(song))
                }
                snapshot.playNextKeys.forEachIndexed { index, key -> add(1, index, key, null) }
            }
            db.execSQL("DELETE FROM queue_history WHERE id IN (SELECT id FROM queue_history ORDER BY updated_at DESC,id DESC LIMIT -1 OFFSET 100)")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _revision.value++
    }

    suspend fun list(): List<QueueHistorySummary> = io {
        helper.readableDatabase.rawQuery("SELECT * FROM queue_history ORDER BY updated_at DESC,id DESC", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.summary()) }
        }
    }

    suspend fun get(id: String): QueueHistorySnapshot? = io {
        val db = helper.readableDatabase
        val summary = db.rawQuery("SELECT * FROM queue_history WHERE id=?", arrayOf(id)).use {
            if (it.moveToFirst()) it.summary() else null
        } ?: return@io null
        val songs = mutableListOf<PersistedSong>()
        val next = mutableListOf<String>()
        db.rawQuery("SELECT queue_type,song_key,song_json FROM queue_history_items WHERE history_id=? ORDER BY queue_type,sort_index", arrayOf(id)).use {
            while (it.moveToNext()) {
                if (it.getInt(0) == 0) {
                    runCatching { json.decodeFromString(PersistedSong.serializer(), it.getString(2)) }.getOrNull()?.let(songs::add)
                } else next.add(it.getString(1))
            }
        }
        QueueHistorySnapshot(summary, songs, next)
    }

    suspend fun page(id: String, offset: Int, limit: Int): List<PersistedSong> = io {
        helper.readableDatabase.rawQuery(
            "SELECT song_json FROM queue_history_items WHERE history_id=? AND queue_type=0 ORDER BY sort_index LIMIT ? OFFSET ?",
            arrayOf(id, limit.coerceIn(1, 200).toString(), offset.coerceAtLeast(0).toString()),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    runCatching { json.decodeFromString(PersistedSong.serializer(), cursor.getString(0)) }.getOrNull()?.let(::add)
                }
            }
        }
    }

    suspend fun delete(id: String) = io {
        helper.writableDatabase.delete("queue_history", "id=?", arrayOf(id))
        _revision.value++
    }

    suspend fun clear() = io {
        helper.writableDatabase.delete("queue_history", null, null)
        _revision.value++
    }

    suspend fun touch(id: String, at: Long) = io {
        helper.writableDatabase.update("queue_history", ContentValues().apply { put("updated_at", at) }, "id=?", arrayOf(id))
        _revision.value++
    }

    private fun Cursor.summary(): QueueHistorySummary {
        fun str(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
        fun num(name: String): Long = getLong(getColumnIndexOrThrow(name))
        return QueueHistorySummary(
            id = requireNotNull(str("id")),
            origin = QueueOriginMetadata(str("source_id"), str("title"), str("cover_url")),
            songCount = num("song_count").toInt(),
            currentSongKey = str("current_song_key"),
            currentSongName = str("current_song_name"),
            positionMs = num("position_ms"),
            playMode = requireNotNull(str("play_mode")),
            createdAt = num("created_at"),
            updatedAt = num("updated_at"),
        )
    }
}
