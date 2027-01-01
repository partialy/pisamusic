package cn.partialy.pm.utils.localdata

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract

data class LocalMusicFolder(
    val treeUri: Uri,
    val documentId: String,
    val name: String,
    val path: String,
) {
    val key: String get() = "document:${treeUri.authority}:$documentId"
}

internal class LocalFolderStore(context: Context) {
    private val helper = LocalMusicDbOpenHelper.shared(context)

    fun foldersByTrack(recordIds: List<String>? = null): Map<String, List<LocalMusicFolder>> {
        if (recordIds != null && recordIds.isEmpty()) return emptyMap()
        val where = if (recordIds == null) "" else "WHERE t.record_id IN (${recordIds.joinToString(",") { "?" }})"
        return helper.readableDatabase.rawQuery(
            """
            SELECT t.record_id, f.tree_uri, f.document_id, f.name, f.path
            FROM local_music_folder_tracks t JOIN local_music_folders f
            ON f.folder_id = t.folder_id AND f.tree_uri = t.tree_uri
            $where
            ORDER BY f.path, f.tree_uri
            """.trimIndent(), recordIds?.toTypedArray(),
        ).use { cursor ->
            val result = mutableMapOf<String, MutableList<LocalMusicFolder>>()
            while (cursor.moveToNext()) {
                result.getOrPut(cursor.getString(0)) { mutableListOf() }.add(
                    LocalMusicFolder(Uri.parse(cursor.getString(1)), cursor.getString(2), cursor.getString(3), cursor.getString(4)),
                )
            }
            result
        }
    }

    fun knownParents(reference: String): List<Pair<Uri, String>> = helper.readableDatabase.rawQuery(
        """
        SELECT t.tree_uri, f.document_id, t.reference
        FROM local_songs s JOIN local_music_folder_tracks t ON t.record_id = s.id
        JOIN local_music_folders f ON f.folder_id = t.folder_id AND f.tree_uri = t.tree_uri
        WHERE s.content_uri = ?
        ORDER BY t.reference = ? DESC
        """.trimIndent(), arrayOf(reference, reference),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Uri.parse(cursor.getString(2)) to cursor.getString(1))
        }
    }

    fun associate(db: SQLiteDatabase, folder: LocalMusicFolder, recordId: String, reference: String, referenceKey: String) {
        db.insertWithOnConflict("local_music_folders", null, ContentValues().apply {
            put("folder_id", folder.key)
            put("tree_uri", folder.treeUri.toString())
            put("document_id", folder.documentId)
            put("name", folder.name)
            put("path", folder.path)
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        db.insertWithOnConflict("local_music_folder_tracks", null, ContentValues().apply {
            put("folder_id", folder.key)
            put("tree_uri", folder.treeUri.toString())
            put("record_id", recordId)
            put("reference", reference)
            put("reference_key", referenceKey)
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        db.delete("local_music_folder_exclusions", "folder_id = ? AND reference_key = ?", arrayOf(folder.key, referenceKey))
    }

    fun exclude(db: SQLiteDatabase, folder: LocalMusicFolder, referenceKey: String) {
        db.insertWithOnConflict("local_music_folder_exclusions", null, ContentValues().apply {
            put("folder_id", folder.key)
            put("reference_key", referenceKey)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun excludeTrack(db: SQLiteDatabase, recordId: String) {
        db.execSQL(
            """
            INSERT OR IGNORE INTO local_music_folder_exclusions (folder_id, reference_key)
            SELECT folder_id, reference_key FROM local_music_folder_tracks WHERE record_id = ?
            """.trimIndent(),
            arrayOf(recordId),
        )
    }

    fun isExcluded(db: SQLiteDatabase, folder: LocalMusicFolder, referenceKey: String): Boolean =
        db.rawQuery("SELECT 1 FROM local_music_folder_exclusions WHERE folder_id = ? AND reference_key = ?",
            arrayOf(folder.key, referenceKey)).use { it.moveToFirst() }

    fun tracks(db: SQLiteDatabase, folder: LocalMusicFolder): List<Pair<String, String>> = db.rawQuery(
        "SELECT DISTINCT record_id, reference_key FROM local_music_folder_tracks WHERE folder_id = ?",
        arrayOf(folder.key),
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) }
    }

    fun detach(db: SQLiteDatabase, folder: LocalMusicFolder, recordId: String, referenceKey: String) {
        db.delete("local_music_folder_tracks", "folder_id = ? AND record_id = ? AND reference_key = ?",
            arrayOf(folder.key, recordId, referenceKey))
    }

    fun hasOtherFolder(db: SQLiteDatabase, recordId: String): Boolean = db.rawQuery(
        "SELECT 1 FROM local_music_folder_tracks WHERE record_id = ? LIMIT 1", arrayOf(recordId),
    ).use { it.moveToFirst() }

    companion object {
        fun createSchema(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS local_music_folders (
                    folder_id TEXT NOT NULL, tree_uri TEXT NOT NULL, document_id TEXT NOT NULL,
                    name TEXT NOT NULL, path TEXT NOT NULL, PRIMARY KEY (folder_id, tree_uri)
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS local_music_folder_tracks (
                    folder_id TEXT NOT NULL, tree_uri TEXT NOT NULL, record_id TEXT NOT NULL,
                    reference TEXT NOT NULL, reference_key TEXT NOT NULL,
                    PRIMARY KEY (folder_id, tree_uri, record_id, reference_key)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_folder_tracks_record ON local_music_folder_tracks(record_id)")
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS local_music_folder_exclusions (
                    folder_id TEXT NOT NULL, reference_key TEXT NOT NULL,
                    PRIMARY KEY (folder_id, reference_key)
                )
            """.trimIndent())
        }
    }
}
