package cn.partialy.pm.utils

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.lyric.*
import cn.partialy.pm.localmedia.LocalMediaMatchSchema
import cn.partialy.pm.localmedia.LocalMediaMatchMethod

class LocalMediaIndexDbStore(context: Context, databaseName: String = DB_NAME) {
    private val appContext = context.applicationContext
    private val helper = Helper(context.applicationContext, databaseName)
    internal val matchDatabase: SQLiteDatabase get() = helper.writableDatabase
    internal fun close() = helper.close()

    data class CoverIndex(
        val source: String,
        val value: String,
        val method: LocalMediaMatchMethod? = null,
        val fileSignature: String? = null,
        val revision: Long = 0,
        val sourceType: String? = null,
        val sourceSongId: String? = null,
    )

    data class LyricIndex(
        val lyric: String,
        val source: String,
    )

    data class LocalSourceLyricIndex(
        val lyric: String,
        val source: String,
        val fileSignature: String?,
    )

    fun getLyric(song: SongInfo): String? {
        return getLyricIndex(song)?.lyric
    }

    fun getLyricIndex(song: SongInfo): LyricIndex? {
        val key = song.mediaKey()
        helper.readableDatabase.query(
            "lyric_index",
            arrayOf("lyric", "source"),
            "song_key = ?",
            arrayOf(key),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val lyric = cursor.getString(0).orEmpty()
            val source = cursor.getString(1).orEmpty()
            return if (lyric.isNotBlank()) LyricIndex(lyric, source) else null
        }
    }

    fun upsertLyric(song: SongInfo, lyric: String, source: String) {
        val text = lyric.trim()
        if (text.isBlank() || text == "error" || text == "暂无歌词") return
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("song_key", song.mediaKey())
            put("song_type", song.type.name)
            put("song_id", song.id)
            put("song_name", song.name)
            put("artist", song.artist)
            put("lyric", text)
            put("source", source)
            put("updated_at", now)
        }
        helper.writableDatabase.insertWithOnConflict(
            "lyric_index",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun upsertCover(song: SongInfo, source: String, value: String) {
        val normalized = value.trim()
        if (normalized.isBlank()) return
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("song_key", song.mediaKey())
            put("song_type", song.type.name)
            put("song_id", song.id)
            put("song_name", song.name)
            put("artist", song.artist)
            put("cover_source", source)
            put("cover_value", normalized)
            put("updated_at", now)
        }
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val protected = song.type == SongType.LOCAL && db.query("cover_index", arrayOf("song_key"),
                "song_key = ? AND cover_source IN ('local_auto_match','local_manual_match')",
                arrayOf(song.mediaKey()), null, null, null).use { it.moveToFirst() }
            if (!protected) db.insertWithOnConflict("cover_index", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    internal fun upsertLocalCoverMatch(song: SongInfo, source: SongInfo, path: String,
        method: LocalMediaMatchMethod, signature: String, canCommit: () -> Boolean = { true },
        onSaved: () -> Unit = {}, overwriteManual: Boolean = false): Boolean {
        require(song.type == SongType.LOCAL && source.type != SongType.LOCAL && signature.isNotBlank())
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            if (!canCommit()) return false
            val previous = getCover(song)
            if (!overwriteManual && previous?.method == LocalMediaMatchMethod.MANUAL) return false
            val values = ContentValues().apply {
                put("song_key", song.mediaKey()); put("song_type", song.type.name); put("song_id", song.id)
                put("song_name", song.name); put("artist", song.artist)
                put("cover_source", if (method == LocalMediaMatchMethod.MANUAL) "local_manual_match" else "local_auto_match")
                put("cover_value", path); put("match_method", method.name); put("source_type", source.type.name)
                put("source_song_id", source.id); put("file_signature", signature)
                put("resource_revision", (previous?.revision ?: 0L) + 1L)
                put("updated_at", System.currentTimeMillis())
            }
            check(db.insertWithOnConflict("cover_index", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
            onSaved()
            db.setTransactionSuccessful()
            return true
        } finally { db.endTransaction() }
    }

    internal fun upsertLocalEmbeddedCover(
        song: SongInfo,
        pathOrNone: String,
        signature: String,
        overwriteMatched: Boolean = false,
    ): Boolean {
        if (song.type != SongType.LOCAL || pathOrNone.isBlank() || signature.isBlank()) return false
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val previous = getCover(song)
            if (!overwriteMatched && previous != null && previous.method != null && previous.fileSignature == signature &&
                (previous.source == "local_manual_match" || previous.source == "local_auto_match")
            ) {
                return false
            }
            val values = ContentValues().apply {
                put("song_key", song.mediaKey())
                put("song_type", song.type.name)
                put("song_id", song.id)
                put("song_name", song.name)
                put("artist", song.artist)
                put("cover_source", COVER_SOURCE_LOCAL_EMBEDDED)
                put("cover_value", pathOrNone)
                putNull("match_method")
                putNull("source_type")
                putNull("source_song_id")
                put("file_signature", signature)
                put("resource_revision", (previous?.revision ?: 0L) + 1L)
                put("updated_at", System.currentTimeMillis())
            }
            check(db.insertWithOnConflict("cover_index", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    internal fun upsertLocalSourceLyric(song: SongInfo, lyricOrNone: String, source: String, signature: String) {
        if (song.type != SongType.LOCAL || signature.isBlank()) return
        val values = ContentValues().apply {
            put("song_key", song.mediaKey())
            put("song_type", song.type.name)
            put("song_id", song.id)
            put("song_name", song.name)
            put("artist", song.artist)
            put("lyric", lyricOrNone)
            put("source", source)
            put("file_signature", signature)
            put("updated_at", System.currentTimeMillis())
        }
        helper.writableDatabase.insertWithOnConflict(
            "lyric_index",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    internal fun getLocalSourceLyric(song: SongInfo): LocalSourceLyricIndex? {
        if (song.type != SongType.LOCAL) return null
        helper.readableDatabase.query(
            "lyric_index",
            arrayOf("lyric", "source", "file_signature"),
            "song_key = ?",
            arrayOf(song.mediaKey()),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val lyric = cursor.getString(0).orEmpty()
            val source = cursor.getString(1).orEmpty()
            val signature = cursor.getString(2)
            return if (lyric.isNotBlank()) LocalSourceLyricIndex(lyric, source, signature) else null
        }
    }

    internal fun invalidateLocalEmbeddedCache(reference: String) {
        val key = mediaKey(SongType.LOCAL, reference)
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("cover_index", "song_key = ? AND cover_source = ?", arrayOf(key, COVER_SOURCE_LOCAL_EMBEDDED))
            db.delete("lyric_index", "song_key = ? AND file_signature IS NOT NULL", arrayOf(key))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getCover(song: SongInfo): CoverIndex? {
        helper.readableDatabase.query(
            "cover_index",
            arrayOf("cover_source", "cover_value", "match_method", "file_signature", "resource_revision", "source_type", "source_song_id"),
            "song_key = ?",
            arrayOf(song.mediaKey()),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val source = cursor.getString(0).orEmpty()
            val value = cursor.getString(1).orEmpty()
            return if (source.isNotBlank() && value.isNotBlank()) CoverIndex(source, value, cursor.getString(2)?.let { runCatching { LocalMediaMatchMethod.valueOf(it) }.getOrNull() },
                cursor.getString(3), cursor.getLong(4), cursor.getString(5), cursor.getString(6)) else null
        }
    }

    /**
     * 逐字歌词采用独立的持久索引，避免普通 LRC 的缓存更新覆盖 KRC/YRC。
     * LOCAL 的 song.id 使用最终音频实际引用（绝对路径或 content URI）。
     */
    fun getWordLyricIndex(song: SongInfo): LyricIndex? {
        helper.readableDatabase.query(
            "word_lyric_index",
            arrayOf("lyric", "source"),
            "song_key = ?",
            arrayOf(song.mediaKey()),
            null, null, null, "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val lyric = cursor.getString(0).orEmpty()
            return lyric.takeIf(String::isNotBlank)?.let { LyricIndex(it, cursor.getString(1).orEmpty()) }
        }
    }

    fun upsertWordLyric(song: SongInfo, lyric: String, source: String) {
        if (song.type != SongType.LOCAL) return
        val format = when {
            source.contains("krc", true) -> cn.partialy.pm.lyric.LyricFormat.KRC
            source.contains("yrc", true) -> cn.partialy.pm.lyric.LyricFormat.YRC
            else -> return
        }
        val parsed = cn.partialy.pm.lyric.LyricParser.parseContent(
            cn.partialy.pm.lyric.RawLyric(lyric, format, source)
        )
        if (!parsed.hasWordTiming) return
        val values = ContentValues().apply {
            put("song_key", song.mediaKey())
            put("lyric", lyric)
            put("source", source)
            put("updated_at", System.currentTimeMillis())
        }
        helper.writableDatabase.insertWithOnConflict(
            "word_lyric_index", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun removeWordLyric(song: SongInfo) {
        helper.writableDatabase.delete("word_lyric_index", "song_key = ?", arrayOf(song.mediaKey()))
    }

    fun getLocalLyricMatch(song: SongInfo): LocalLyricMatchRecord? {
        helper.readableDatabase.query("local_lyric_match", null, "song_key = ?", arrayOf(song.mediaKey()), null, null, null).use { c ->
            if (!c.moveToFirst()) return null
            fun value(name: String) = c.getString(c.getColumnIndexOrThrow(name))
            val format = runCatching { LyricFormat.valueOf(value("format")) }.getOrNull() ?: return null
            val duration = c.getColumnIndexOrThrow("source_duration_ms")
            val method = runCatching { LocalMediaMatchMethod.valueOf(value("match_method")) }.getOrNull() ?: return null
            val score = c.getColumnIndexOrThrow("match_score")
            val source = when {
                song.type != SongType.LOCAL -> ONLINE_MANUAL_LYRIC_SOURCE
                method == LocalMediaMatchMethod.MANUAL -> "local_manual"
                else -> "local_auto"
            }
            return LocalLyricMatchRecord(value("source_type"), value("source_song_id"), value("source_song_name"), value("source_artist"),
                if (c.isNull(duration)) null else c.getLong(duration), RawLyric(value("lyric"), format, source, value("translated_text"), value("roman_text")),
                method, if (c.isNull(score)) null else c.getDouble(score), value("file_signature"))
        }
    }
    fun upsertLocalLyricMatch(song: SongInfo, record: LocalLyricMatchRecord, canCommit: () -> Boolean = { true },
        onSaved: () -> Unit = {}, preserveManual: Boolean = false): Boolean {
        require(song.type == SongType.LOCAL || (record.method == LocalMediaMatchMethod.MANUAL && record.fileSignature == null))
        require(validMatch(record.raw) != null)
        val values = ContentValues().apply {
            put("song_key", song.mediaKey()); put("source_type", record.sourceType); put("source_song_id", record.sourceSongId)
            put("source_song_name", record.sourceName); put("source_artist", record.sourceArtist); put("source_duration_ms", record.durationMs)
            put("format", record.raw.format.name); put("lyric", record.raw.text); put("translated_text", record.raw.translatedText)
            put("roman_text", record.raw.romanText); put("updated_at", System.currentTimeMillis())
            put("match_method", record.method.name); put("match_score", record.score); put("file_signature", record.fileSignature)
        }
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            if (!canCommit()) return false
            if (record.method != LocalMediaMatchMethod.MANUAL || preserveManual) {
                val manual = db.query("local_lyric_match", arrayOf("song_key"),
                    "song_key = ? AND match_method = ?", arrayOf(song.mediaKey(), LocalMediaMatchMethod.MANUAL.name),
                    null, null, null).use { it.moveToFirst() }
                if (manual) return false
                val previous = getLocalLyricMatch(song)
                if (previous?.fileSignature == record.fileSignature && previous != null &&
                    validMatch(previous.raw)?.hasWordTiming == true && validMatch(record.raw)?.hasWordTiming != true) return false
            }
            check(db.insertWithOnConflict("local_lyric_match", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
            onSaved()
            db.setTransactionSuccessful()
            return true
        } finally { db.endTransaction() }
    }
    fun removeLocalLyricMatch(song: SongInfo) {
        helper.writableDatabase.delete("local_lyric_match", "song_key = ?", arrayOf(song.mediaKey()))
    }

    internal fun isCurrentLocalLyricMatch(song: SongInfo, record: LocalLyricMatchRecord): Boolean =
        record.fileSignature?.let { it == cn.partialy.pm.localmedia.LocalFileSignature.reference(appContext,song.id) }
            ?: (record.method == LocalMediaMatchMethod.MANUAL)

    fun getAllLocalLyricMatchKeys(keys: List<String>? = null): Set<String> {
        if (keys != null && keys.isEmpty()) return emptySet()
        return helper.readableDatabase.query(
            "local_lyric_match",
            arrayOf("song_key", "file_signature"),
            keys?.joinToString(",", "song_key LIKE 'LOCAL:%' AND song_key IN (", ")") { "?" } ?: "song_key LIKE 'LOCAL:%'",
            keys?.toTypedArray(),
            null,
            null,
            null,
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    val key = cursor.getString(0).orEmpty()
                    val signature = cursor.getString(1)
                    if (key.isNotBlank() && (signature == null ||
                        (key.startsWith("LOCAL:") && signature ==
                            cn.partialy.pm.localmedia.LocalFileSignature.reference(appContext,key.removePrefix("LOCAL:"))))) add(key)
                }
            }
        }
    }

    fun clearLyrics() {
        helper.writableDatabase.delete("lyric_index", null, null)
        helper.writableDatabase.delete("word_lyric_index", null, null)
    }

    fun lyricBytes(): Long {
        helper.readableDatabase.rawQuery(
            "SELECT (SELECT COALESCE(SUM(LENGTH(CAST(lyric AS BLOB))),0) FROM lyric_index) + " +
                "(SELECT COALESCE(SUM(LENGTH(CAST(lyric AS BLOB))),0) FROM word_lyric_index)",
            emptyArray(),
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }

    private fun SongInfo.mediaKey(): String = mediaKey(type, id)

    private class Helper(context: Context, databaseName: String) : SQLiteOpenHelper(context, databaseName, null, DB_VERSION) {
        private fun createMatchTable(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS local_lyric_match (song_key TEXT PRIMARY KEY NOT NULL, source_type TEXT NOT NULL, source_song_id TEXT NOT NULL, source_song_name TEXT NOT NULL, source_artist TEXT NOT NULL, format TEXT NOT NULL, lyric TEXT NOT NULL, translated_text TEXT, roman_text TEXT, source_duration_ms INTEGER, updated_at INTEGER NOT NULL)")
        }
        override fun onCreate(db: SQLiteDatabase) {
            createMatchTable(db)
            db.execSQL(
                """
                CREATE TABLE lyric_index (
                    song_key TEXT PRIMARY KEY,
                    song_type TEXT NOT NULL,
                    song_id TEXT NOT NULL,
                    song_name TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    lyric TEXT NOT NULL,
                    source TEXT NOT NULL,
                    file_signature TEXT,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE cover_index (
                    song_key TEXT PRIMARY KEY,
                    song_type TEXT NOT NULL,
                    song_id TEXT NOT NULL,
                    song_name TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    cover_source TEXT NOT NULL,
                    cover_value TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS word_lyric_index (
                    song_key TEXT PRIMARY KEY,
                    lyric TEXT NOT NULL,
                    source TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX idx_lyric_index_type_id ON lyric_index(song_type, song_id)")
            db.execSQL("CREATE INDEX idx_cover_index_type_id ON cover_index(song_type, song_id)")
            LocalMediaMatchSchema.upgrade(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 3) createMatchTable(db)
            if (oldVersion < 2) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS word_lyric_index (
                        song_key TEXT PRIMARY KEY,
                        lyric TEXT NOT NULL,
                        source TEXT NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                """.trimIndent())
            }
            if (oldVersion < 4) LocalMediaMatchSchema.upgrade(db)
            if (oldVersion < 5) {
                var hasSignature = false
                db.rawQuery("PRAGMA table_info(lyric_index)", emptyArray()).use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == "file_signature") {
                            hasSignature = true
                            break
                        }
                    }
                }
                if (!hasSignature) {
                    db.execSQL("ALTER TABLE lyric_index ADD COLUMN file_signature TEXT")
                }
            }
        }
    }

    companion object {
        private const val DB_NAME = "pm_media_index.db"
        private const val DB_VERSION = 5

        const val COVER_SOURCE_LOCAL_EMBEDDED = "local_embedded"
        const val COVER_VALUE_NONE = "__NONE__"
        const val LYRIC_VALUE_NONE = "__NONE__"

        fun mediaKey(type: SongType, id: String): String = "${type.name}:$id"
    }
}
