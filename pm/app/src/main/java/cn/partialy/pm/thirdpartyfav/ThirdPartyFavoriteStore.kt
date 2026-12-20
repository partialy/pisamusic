package cn.partialy.pm.thirdpartyfav

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.model.CanonicalSong
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.model.payloadPlayableOrDefault
import cn.partialy.pm.model.toCanonicalSong
import cn.partialy.pm.network.qq.qqPlaybackFields
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** 三方红心收藏独立本地缓存（只读远端镜像，不混入 favorite_songs 与 sync_outbox）。 */
@Singleton
class ThirdPartyFavoriteStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val helper = LocalMusicDbOpenHelper.shared(context.applicationContext)
    private val lock = Any()
    private val gson = Gson()

    fun readSnapshot(
        cacheScope: String,
        source: ThirdPartyFavoriteSource,
    ): ThirdPartyFavoriteSnapshot = synchronized(lock) {
        val db = helper.readableDatabase
        val meta = readMetaLocked(db, cacheScope, source)
        val songs = readSongsLocked(db, cacheScope, source)
        ThirdPartyFavoriteSnapshot(
            source = source,
            songs = songs,
            lastRefreshedAt = meta?.lastRefreshedAt ?: 0L,
            hasSynced = meta != null && meta.lastRefreshedAt > 0L,
        )
    }

    fun readMeta(
        cacheScope: String,
        source: ThirdPartyFavoriteSource,
    ): ThirdPartyFavoriteMeta? = synchronized(lock) {
        readMetaLocked(helper.readableDatabase, cacheScope, source)
    }

    fun applyIncrementalUpdate(
        cacheScope: String,
        source: ThirdPartyFavoriteSource,
        accountId: String,
        newSongs: List<SongInfo>,
        refreshedAt: Long = System.currentTimeMillis(),
    ): ThirdPartyFavoriteRefreshResult = synchronized(lock) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val oldSongs = readSongsLocked(db, cacheScope, source)
            val diff = ThirdPartyFavoriteMapper.computeDiff(oldSongs, newSongs)
            if (diff.changed) {
                for (removedId in diff.removedIds) {
                    db.delete(
                        TABLE_SONGS,
                        "cache_scope = ? AND song_id = ?",
                        arrayOf(cacheScope, removedId),
                    )
                }
                for (item in diff.upsertedItems) {
                    db.insertWithOnConflict(
                        TABLE_SONGS,
                        null,
                        item.song.toValues(cacheScope, item.sortOrder, item.fingerprint, refreshedAt),
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
            }
            val metaValues = ContentValues().apply {
                put("cache_scope", cacheScope)
                put("source", source.wire)
                put("account_id", accountId)
                put("last_refreshed_at", refreshedAt)
                put("song_count", diff.totalCount)
                put("list_hash", diff.listHash)
            }
            db.insertWithOnConflict(TABLE_META, null, metaValues, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
            ThirdPartyFavoriteRefreshResult(
                addedCount = diff.addedCount,
                removedCount = diff.removedCount,
                updatedCount = diff.updatedCount,
                totalCount = diff.totalCount,
            )
        } finally {
            db.endTransaction()
        }
    }

    fun clearScope(cacheScope: String) = synchronized(lock) {
        clearScopeInDb(helper.writableDatabase, cacheScope)
    }

    private fun readMetaLocked(
        db: SQLiteDatabase,
        cacheScope: String,
        source: ThirdPartyFavoriteSource,
    ): ThirdPartyFavoriteMeta? {
        db.query(
            TABLE_META,
            arrayOf("cache_scope", "source", "account_id", "last_refreshed_at", "song_count", "list_hash"),
            "cache_scope = ?",
            arrayOf(cacheScope),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val resolvedSource = ThirdPartyFavoriteSource.fromWire(cursor.getString(1)) ?: source
            return ThirdPartyFavoriteMeta(
                cacheScope = cursor.getString(0).orEmpty(),
                source = resolvedSource,
                accountId = cursor.getString(2).orEmpty(),
                lastRefreshedAt = cursor.getLong(3),
                songCount = cursor.getInt(4),
                listHash = cursor.getString(5).orEmpty(),
            )
        }
    }

    private fun readSongsLocked(
        db: SQLiteDatabase,
        cacheScope: String,
        fallbackSource: ThirdPartyFavoriteSource,
    ): List<SongInfo> {
        db.query(
            TABLE_SONGS,
            arrayOf(
                "song_id",
                "song_type",
                "name",
                "singer",
                "album",
                "cover",
                "duration",
                "duration_ms",
                "payload_json",
            ),
            "cache_scope = ?",
            arrayOf(cacheScope),
            null,
            null,
            "sort_order ASC, rowid ASC",
        ).use { cursor ->
            val out = ArrayList<SongInfo>(cursor.count)
            while (cursor.moveToNext()) {
                out.add(cursor.toSongInfo(fallbackSource))
            }
            return out
        }
    }

    private fun SongInfo.toValues(
        cacheScope: String,
        sortOrder: Int,
        fingerprint: String,
        updatedAt: Long,
    ): ContentValues = ContentValues().apply {
        val canonical = toCanonicalSong()
        put("cache_scope", cacheScope)
        put("song_id", id)
        put("song_type", type.name)
        put("name", name)
        put("singer", artist)
        put("album", album.orEmpty())
        put("cover", coverUrl)
        if (duration != null) put("duration", duration) else putNull("duration")
        if (durationMs != null) put("duration_ms", durationMs) else putNull("duration_ms")
        put("payload_json", gson.toJson(canonical))
        put("fingerprint", fingerprint)
        put("sort_order", sortOrder)
        put("updated_at", updatedAt)
    }

    private fun Cursor.toSongInfo(fallbackSource: ThirdPartyFavoriteSource): SongInfo {
        val songId = getString(0).orEmpty()
        val rawType = getString(1).orEmpty()
        val type = runCatching { SongType.valueOf(rawType) }.getOrNull()
            ?: SongType.fromCanonicalSourceOrNull(fallbackSource.wire)
            ?: fallbackSource.songType
        val name = getString(2).orEmpty()
        val singer = getString(3).orEmpty()
        val album = getString(4)?.takeIf { it.isNotBlank() }
        val cover = getString(5).orEmpty()
        val duration = if (isNull(6)) null else getInt(6)
        val durationMs = if (isNull(7)) null else getLong(7)
        val payloadJson = getString(8).orEmpty()
        val metadata = runCatching { gson.fromJson(payloadJson, CanonicalSong::class.java) }.getOrNull()
        val extra = if (type == SongType.QQ) {
            metadata?.musicServiceExtra?.qqPlaybackFields()
        } else {
            null
        }
        return SongInfo(
            id = songId,
            type = type,
            name = name,
            artist = singer,
            coverUrl = cover,
            album = album,
            lyric = null,
            duration = duration,
            playable = payloadPlayableOrDefault(payloadJson),
            durationMs = durationMs ?: metadata?.durationMs,
            musicServiceExtra = extra,
            kgMixSongId = metadata?.kgMixSongId,
        )
    }

    companion object {
        private const val TABLE_SONGS = "third_party_favorite_songs"
        private const val TABLE_META = "third_party_favorite_meta"

        internal fun createSchema(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_SONGS (
                    cache_scope TEXT NOT NULL,
                    song_id TEXT NOT NULL,
                    song_type TEXT NOT NULL,
                    name TEXT NOT NULL,
                    singer TEXT NOT NULL DEFAULT '',
                    album TEXT NOT NULL DEFAULT '',
                    cover TEXT NOT NULL DEFAULT '',
                    duration INTEGER,
                    duration_ms INTEGER,
                    payload_json TEXT NOT NULL DEFAULT '{}',
                    fingerprint TEXT NOT NULL DEFAULT '',
                    sort_order INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY (cache_scope, song_id)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_tp_fav_songs_scope_order ON $TABLE_SONGS(cache_scope, sort_order)",
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_META (
                    cache_scope TEXT PRIMARY KEY,
                    source TEXT NOT NULL,
                    account_id TEXT NOT NULL DEFAULT '',
                    last_refreshed_at INTEGER NOT NULL DEFAULT 0,
                    song_count INTEGER NOT NULL DEFAULT 0,
                    list_hash TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
        }

        internal fun clearScopeInDb(db: SQLiteDatabase, cacheScope: String) {
            val normalized = cacheScope.trim().lowercase()
            if (normalized.isEmpty()) return
            db.beginTransaction()
            try {
                db.delete(TABLE_SONGS, "cache_scope = ?", arrayOf(normalized))
                db.delete(TABLE_META, "cache_scope = ?", arrayOf(normalized))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        internal fun clearKgWyInDb(db: SQLiteDatabase) {
            db.beginTransaction()
            try {
                db.delete(TABLE_SONGS, "cache_scope IN ('kg', 'wy')", null)
                db.delete(TABLE_META, "cache_scope IN ('kg', 'wy')", null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
