package cn.partialy.pm.player.cache

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 缓存目录的纯值映射。
 *
 * 真实播放 URL 不属于持久化目录，禁止在这里添加源站地址字段。
 */
object PlaybackCacheCatalogValues {

    fun from(
        song: SongInfo,
        identity: PlaybackCacheIdentity,
        nowMillis: Long = System.currentTimeMillis(),
    ): Map<String, Any?> = linkedMapOf(
        "song_key" to legacySongKey(song),
        "source" to identity.source,
        "source_id" to song.id.trim(),
        "quality_key" to identity.qualityKey,
        "name" to song.name,
        "artist" to song.artist,
        "album" to song.album.orEmpty(),
        "cover_url" to song.coverUrl,
        "duration" to song.duration,
        "cache_key" to identity.cacheKey,
        "cached_bytes" to 0L,
        "total_bytes" to 0L,
        "expected_total_bytes" to 0L,
        "status" to PlaybackCacheStatus.PARTIAL.storageValue,
        "last_accessed_at" to nowMillis,
        "updated_at" to nowMillis,
        "payload_json" to "{}",
    )

    private fun legacySongKey(song: SongInfo): String = "${song.type.name}_${song.id.trim()}"
}

/** 不依赖 Android 的目录候选规则，供 JVM 单测与 SQLite 映射共同复用。 */
object PlaybackCacheCatalogRules {

    fun isReady(status: String?, totalBytes: Long, cachedBytes: Long): Boolean =
        status?.trim()?.equals(PlaybackCacheStatus.READY.storageValue, ignoreCase = true) == true &&
            totalBytes > 0L &&
            cachedBytes == totalBytes
}

/** 仅包含歌曲描述和稳定缓存身份；不包含任何源站 URL。 */
data class PlaybackCacheCatalogCandidate(
    val song: SongInfo,
    val identity: PlaybackCacheIdentity,
    val totalBytes: Long,
    val cachedBytes: Long,
    val status: PlaybackCacheStatus,
    val lastAccessedAt: Long,
    val updatedAt: Long,
    val hitCount: Int = 0,
)

/** 分页结果保留原始 SQLite 游标进度，避免坏行被过滤后误判为已经耗尽。 */
internal data class PlaybackCacheCatalogPage(
    val candidates: List<PlaybackCacheCatalogCandidate>,
    val nextOffset: Int,
    val exhausted: Boolean,
)

/**
 * 播放缓存的 SQLite 目录。
 *
 * Media3 仍是真实缓存 Span 的唯一事实来源；目录中的 READY 只能作为待实时复核的候选。
 */
@Singleton
class PlaybackCacheCatalog @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val helper = LocalMusicDbOpenHelper(context)

    /** 播放前登记/刷新歌曲描述，保留已有缓存完整性快照。 */
    fun register(song: SongInfo, identity: PlaybackCacheIdentity) {
        require(song.type != SongType.LOCAL) { "local song must not enter playback cache catalog" }
        require(identity.source == song.type.toCanonicalSource()) {
            "cache identity source does not match song type"
        }
        require(identity.songId == CacheIdentity.normalizeSongId(identity.source, song.id)) {
            "cache identity song id does not match song"
        }

        val mappedValues = PlaybackCacheCatalogValues.from(song, identity)
        val database = helper.writableDatabase
        database.beginTransaction()
        try {
            database.insertWithOnConflict(
                TABLE,
                null,
                mappedValues.toContentValues(),
                SQLiteDatabase.CONFLICT_IGNORE,
            )
            database.update(
                TABLE,
                mappedValues
                    .filterKeys { it in REGISTER_UPDATE_COLUMNS }
                    .toContentValues(),
                "song_key = ? AND quality_key = ?",
                arrayOf(
                    mappedValues.getValue("song_key").toString(),
                    identity.qualityKey,
                ),
            )
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    /** 单条 UPDATE 原子写入实时覆盖快照与访问时间。 */
    fun updateSnapshot(
        cacheKey: String,
        totalBytes: Long,
        cachedBytes: Long,
        status: PlaybackCacheStatus,
    ) {
        if (cacheKey.isBlank()) return
        val safeTotalBytes = totalBytes.coerceAtLeast(0L)
        val safeCachedBytes = cachedBytes.coerceAtLeast(0L)
        val safeStatus = if (
            status == PlaybackCacheStatus.READY &&
            PlaybackCacheCatalogRules.isReady(status.storageValue, safeTotalBytes, safeCachedBytes)
        ) {
            PlaybackCacheStatus.READY
        } else {
            PlaybackCacheStatus.PARTIAL
        }
        val now = System.currentTimeMillis()
        helper.writableDatabase.update(
            TABLE,
            contentValuesOf(
                "cached_bytes" to safeCachedBytes,
                "total_bytes" to safeTotalBytes,
                "status" to safeStatus.storageValue,
                "last_accessed_at" to now,
                "updated_at" to now,
            ),
            "cache_key = ?",
            arrayOf(cacheKey),
        )
        if (safeStatus == PlaybackCacheStatus.READY && safeTotalBytes > 0L) {
            updateExpectedTotalBytes(cacheKey, safeTotalBytes)
        }
    }

    fun getExpectedTotalBytes(cacheKey: String): Long? {
        if (cacheKey.isBlank()) return null
        return helper.readableDatabase.query(
            TABLE,
            arrayOf("expected_total_bytes"),
            "cache_key = ? AND expected_total_bytes > 0",
            arrayOf(cacheKey),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0).takeIf { it > 0L } else null
        }
    }

    fun updateExpectedTotalBytes(cacheKey: String, totalBytes: Long) {
        if (cacheKey.isBlank()) return
        helper.writableDatabase.update(
            TABLE,
            contentValuesOf("expected_total_bytes" to totalBytes.coerceAtLeast(0L)),
            "cache_key = ?",
            arrayOf(cacheKey),
        )
    }

    /** 返回待 Media3 实时复核的完整缓存候选，查询投影明确排除旧版 URL 列。 */
    fun listCandidates(limit: Int = 200): List<PlaybackCacheCatalogCandidate> =
        listCandidatePage(offset = 0, limit = limit).candidates

    /** 按固定大小读取候选页，供门面持续扫描当前音质的完整缓存。 */
    internal fun listCandidatePage(offset: Int, limit: Int): PlaybackCacheCatalogPage {
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, MAX_CANDIDATES)
        val candidates = mutableListOf<PlaybackCacheCatalogCandidate>()
        val rawRowCount = helper.readableDatabase.query(
            TABLE,
            CANDIDATE_COLUMNS,
            "status = ? AND total_bytes > 0 AND cached_bytes = total_bytes",
            arrayOf(PlaybackCacheStatus.READY.storageValue),
            null,
            null,
            "last_accessed_at DESC, updated_at DESC",
            "$safeLimit OFFSET $safeOffset",
        ).use { cursor ->
            val count = cursor.count
            while (cursor.moveToNext()) {
                cursor.toCandidateOrNull()?.let(candidates::add)
            }
            count
        }
        return PlaybackCacheCatalogPage(
            candidates = candidates,
            nextOffset = safeOffset + rawRowCount,
            exhausted = rawRowCount < safeLimit,
        )
    }

    fun rememberMapping(originKey: String, actualKey: String) {
        if (originKey == actualKey) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "playback_cache_aliases", null,
                contentValuesOf("origin_cache_key" to originKey, "actual_cache_key" to actualKey,
                    "updated_at" to System.currentTimeMillis()), SQLiteDatabase.CONFLICT_REPLACE,
            )
            // Bound the number of historical alternatives per origin without expiring complete audio.
            db.execSQL("""DELETE FROM playback_cache_aliases WHERE origin_cache_key=?
                AND actual_cache_key NOT IN (SELECT actual_cache_key FROM playback_cache_aliases
                    WHERE origin_cache_key=? ORDER BY updated_at DESC, actual_cache_key LIMIT 32)""", arrayOf(originKey, originKey))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun mappings(originKey: String): List<PlaybackCacheCatalogCandidate> =
        helper.readableDatabase.rawQuery(
            """SELECT ${CANDIDATE_COLUMNS.joinToString(",") { "r.$it" }} FROM cached_playback_records r JOIN playback_cache_aliases a
                ON a.actual_cache_key=r.cache_key WHERE a.origin_cache_key=?
                ORDER BY a.updated_at DESC, a.actual_cache_key LIMIT 32""", arrayOf(originKey),
        ).use { cursor -> buildList { while(cursor.moveToNext()) cursor.toCandidateOrNull(false)?.let(::add) } }

    fun songVariants(song: SongInfo): List<PlaybackCacheCatalogCandidate> =
        helper.readableDatabase.query(TABLE, CANDIDATE_COLUMNS, "source=? AND source_id=?",
            arrayOf(song.type.toCanonicalSource(), song.id.trim()), null, null, "last_accessed_at DESC", "32")
            .use { cursor -> buildList { while(cursor.moveToNext()) cursor.toCandidateOrNull(false)?.let(::add) } }

    internal fun queryPage(keyword: String, offset: Int, limit: Int): PlaybackCacheCatalogPage {
        val q = keyword.trim().take(200)
        val safeLimit = limit.coerceIn(1, 100)
        val safeOffset = offset.coerceAtLeast(0)
        return helper.readableDatabase.query(TABLE, CANDIDATE_COLUMNS,
            "(?='' OR instr(lower(name || ' ' || artist || ' ' || album || ' ' || source || ' ' || source_id || ' ' || cache_key), lower(?))>0)",
            arrayOf(q,q), null, null, "last_accessed_at DESC, song_key ASC, quality_key ASC",
            "$safeLimit OFFSET $safeOffset").use { cursor ->
            val count=cursor.count
            val rows=buildList { while(cursor.moveToNext()) cursor.toCandidateOrNull(false)?.let(::add) }
            PlaybackCacheCatalogPage(rows,safeOffset+count,count<safeLimit)
        }
    }

    /** 命中本地完整缓存起播时递增命中次数并刷新最近访问时间。 */
    fun recordHit(cacheKey: String) {
        if (cacheKey.isBlank()) return
        val now = System.currentTimeMillis()
        helper.writableDatabase.execSQL(
            "UPDATE $TABLE SET hit_count = hit_count + 1, last_accessed_at = ?, updated_at = ? WHERE cache_key = ?",
            arrayOf<Any>(now, now, cacheKey),
        )
    }

    /** 删除单条缓存目录记录及关联别名映射。 */
    fun deleteByCacheKey(cacheKey: String) {
        if (cacheKey.isBlank()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE, "cache_key = ?", arrayOf(cacheKey))
            db.delete(
                "playback_cache_aliases",
                "origin_cache_key = ? OR actual_cache_key = ?",
                arrayOf(cacheKey, cacheKey),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clear() {
        val db=helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE, null, null)
            db.delete("playback_cache_aliases",null,null)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun Cursor.toCandidateOrNull(readyOnly: Boolean = true): PlaybackCacheCatalogCandidate? {
        val source = nullableString("source").orEmpty()
        val sourceId = nullableString("source_id").orEmpty()
        val qualityKey = nullableString("quality_key").orEmpty()
        val name = nullableString("name").orEmpty()
        if (source.isBlank() || sourceId.isBlank() || qualityKey.isBlank() || (readyOnly && name.isBlank())) return null

        val songType = (SongType.fromCanonicalSourceOrNull(source)
            ?: runCatching { SongType.valueOf(source.trim().uppercase(Locale.ROOT)) }.getOrNull())
            ?.takeUnless { it == SongType.LOCAL }
            ?: return null
        val identity = runCatching {
            CacheIdentity.create(source, sourceId, qualityKey)
        }.getOrNull() ?: return null
        if (nullableString("cache_key") != identity.cacheKey) return null

        val totalBytes = nullableLong("total_bytes") ?: 0L
        val cachedBytes = nullableLong("cached_bytes") ?: 0L
        val storedStatus = nullableString("status")
        val ready = PlaybackCacheCatalogRules.isReady(storedStatus, totalBytes, cachedBytes)
        if (readyOnly && !ready) return null

        return PlaybackCacheCatalogCandidate(
            song = SongInfo(
                id = sourceId,
                type = songType,
                name = name.ifBlank { sourceId },
                artist = nullableString("artist").orEmpty(),
                coverUrl = nullableString("cover_url").orEmpty(),
                album = nullableString("album"),
                duration = nullableInt("duration"),
            ),
            identity = identity,
            totalBytes = totalBytes,
            cachedBytes = cachedBytes,
            status = if (ready) PlaybackCacheStatus.READY else PlaybackCacheStatus.PARTIAL,
            lastAccessedAt = nullableLong("last_accessed_at") ?: 0L,
            updatedAt = nullableLong("updated_at") ?: 0L,
            hitCount = (nullableInt("hit_count") ?: 0).coerceAtLeast(0),
        )
    }

    private fun Cursor.nullableString(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun Cursor.nullableLong(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    private fun Cursor.nullableInt(column: String): Int? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getInt(index)
    }

    companion object {
        private const val TABLE = "cached_playback_records"
        private const val MAX_CANDIDATES = 1_000
        private val REGISTER_UPDATE_COLUMNS = setOf(
            "source",
            "source_id",
            "name",
            "artist",
            "album",
            "cover_url",
            "duration",
            "cache_key",
            "last_accessed_at",
            "updated_at",
            "payload_json",
        )
        private val CANDIDATE_COLUMNS = arrayOf(
            "source",
            "source_id",
            "quality_key",
            "name",
            "artist",
            "album",
            "cover_url",
            "duration",
            "cache_key",
            "cached_bytes",
            "total_bytes",
            "status",
            "last_accessed_at",
            "updated_at",
            "hit_count",
        )
    }
}

private val PlaybackCacheStatus.storageValue: String
    get() = name.lowercase(Locale.ROOT)

private fun Map<String, Any?>.toContentValues(): ContentValues = ContentValues(size).apply {
    forEach { (key, value) ->
        when (value) {
            null -> putNull(key)
            is String -> put(key, value)
            is Int -> put(key, value)
            is Long -> put(key, value)
            else -> error("unsupported catalog value for $key: ${value::class.java.name}")
        }
    }
}

private fun contentValuesOf(vararg pairs: Pair<String, Any?>): ContentValues =
    pairs.toMap().toContentValues()
