package cn.partialy.pm.utils.artist

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.model.ArtistKey
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.FavoriteArtist
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper

internal class FavoriteArtistStore(context: Context) {
    private val helper = LocalMusicDbOpenHelper.shared(context.applicationContext)

    fun list(accountId: String): List<FavoriteArtist> =
        helper.readableDatabase.query(TABLE, null, "account_id=?", arrayOf(accountId),
            null, null, "updated_at DESC, source ASC, artist_id ASC").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val source = runCatching { SongType.valueOf(cursor.getString(1)) }.getOrNull() ?: continue
                    val ref = ArtistRef.create(source, cursor.getString(2), cursor.getString(3), cursor.getString(4)) ?: continue
                    add(FavoriteArtist(ref, cursor.getLong(5), cursor.getLong(6)))
                }
            }
        }

    fun toggle(accountId: String, artist: ArtistRef): Boolean {
        val db = helper.writableDatabase
        val key = artist.key
        val args = arrayOf(accountId, key.source.name, key.artistId)
        db.beginTransaction()
        try {
            val added = if (db.delete(TABLE, "account_id=? AND source=? AND artist_id=?", args) > 0) false else {
                val now = System.currentTimeMillis()
                val values = ContentValues().apply {
                    put("account_id", accountId)
                    put("source", key.source.name)
                    put("artist_id", key.artistId)
                    put("name", artist.name)
                    put("avatar_url", artist.avatarUrl.orEmpty())
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertOrThrow(TABLE, null, values)
                true
            }
            db.setTransactionSuccessful()
            return added
        } finally {
            db.endTransaction()
        }
    }

    fun remove(accountId: String, key: ArtistKey): Boolean =
        helper.writableDatabase.delete(TABLE, "account_id=? AND source=? AND artist_id=?",
            arrayOf(accountId, key.source.name, key.artistId)) > 0

    companion object {
        private const val TABLE = "favorite_artists"
        fun createSchema(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS favorite_artists (
                    account_id TEXT NOT NULL DEFAULT '',
                    source TEXT NOT NULL,
                    artist_id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    avatar_url TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY(account_id, source, artist_id)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_favorite_artists_account_time ON favorite_artists(account_id, updated_at DESC)")
        }
    }
}
