package cn.partialy.pm.localmedia

import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

data class LocalMediaStorageStats(
    val lyricCount: Int, val lyricBytes: Long,
    val coverCount: Int, val coverBytes: Long,
    val automaticLyrics: Int, val automaticCovers: Int,
    val manualLyrics: Int, val manualCovers: Int,
    val orphanCount: Int, val orphanBytes: Long,
    val historyCount: Int, val hasActiveJob: Boolean,
) {
    val totalBytes get() = lyricBytes + coverBytes + orphanBytes
}

data class LocalMediaCleanupResult(val lyrics: Int = 0, val covers: Int = 0,
    val files: Int = 0, val bytes: Long = 0, val failedFiles: Int = 0, val histories: Int = 0)

class LocalMediaTaskActiveException : IllegalStateException("请先结束当前词图任务")

/** 只管理本模块索引及私有图片；普通缓存与原始音频不在清理范围内。 */
@Singleton
class LocalMediaMaintenance @Inject constructor(
    private val index: LocalMediaIndexDbStore,
    private val files: LocalMediaCoverStore,
    private val tasks: LocalMediaMatchTaskStore,
    private val lyrics: LocalLyricMatchRepository,
    private val covers: LocalMediaCoverRepository,
) {
    private val db get() = index.matchDatabase
    private fun <T> tx(block: (SQLiteDatabase) -> T): T {
        val d = db
        d.beginTransaction()
        try {
            val result = block(d)
            d.setTransactionSuccessful()
            return result
        } finally { d.endTransaction() }
    }
    private fun keys(d: SQLiteDatabase, sql: String): Set<String> =
        d.rawQuery(sql,null).use { c -> buildSet { while(c.moveToNext()) c.getString(0)?.let(::add) } }

    private fun refs(d: SQLiteDatabase) = keys(d,
        "SELECT cover_value FROM cover_index WHERE cover_value LIKE 'covers/%'")

    internal fun removeSongResources(references: Set<String>): Boolean = files.withPublicationLock {
        val songKeys = references.mapTo(hashSetOf()) { LocalMediaIndexDbStore.mediaKey(SongType.LOCAL, it) }
        val coverPaths = tx { d ->
            buildSet {
                songKeys.forEach { key ->
                    val args = arrayOf(key)
                    d.rawQuery("SELECT cover_value FROM cover_index WHERE song_key = ?", args).use { cursor ->
                        if (cursor.moveToFirst()) add(cursor.getString(0))
                    }
                    for (table in listOf("cover_index", "local_lyric_match", "lyric_index", "word_lyric_index", "local_media_match")) {
                        d.delete(table, "song_key = ?", args)
                    }
                }
            }
        }
        lyrics.invalidateKeys(songKeys)
        covers.invalidateReferences(references)
        tasks.notifyMaintenanceChanged()
        val referenced = refs(db)
        coverPaths.filterNot(referenced::contains).map(files::deleteOwnedCover).all { it }
    }

    suspend fun stats(): LocalMediaStorageStats = withContext(Dispatchers.IO) {
        files.withPublicationLock {
            val d = db
            val lyric = d.rawQuery("""
                SELECT COUNT(*), COALESCE(SUM(LENGTH(CAST(lyric AS BLOB)) +
                    COALESCE(LENGTH(CAST(translated_text AS BLOB)),0) +
                    COALESCE(LENGTH(CAST(roman_text AS BLOB)),0)),0),
                    COALESCE(SUM(CASE WHEN match_method IN ('TAG','SEARCH') THEN 1 ELSE 0 END),0),
                    COALESCE(SUM(CASE WHEN match_method='MANUAL' THEN 1 ELSE 0 END),0)
                FROM local_lyric_match WHERE song_key LIKE 'LOCAL:%'
            """.trimIndent(),null).use { c ->
                check(c.moveToFirst()); longArrayOf(c.getLong(0),c.getLong(1),c.getLong(2),c.getLong(3))
            }
            val cover = d.rawQuery("""
                SELECT COUNT(*), COALESCE(SUM(CASE WHEN match_method IN ('TAG','SEARCH') THEN 1 ELSE 0 END),0),
                    COALESCE(SUM(CASE WHEN match_method='MANUAL' THEN 1 ELSE 0 END),0)
                FROM cover_index WHERE song_type='LOCAL' AND match_method IS NOT NULL
            """.trimIndent(),null).use { c ->
                check(c.moveToFirst()); intArrayOf(c.getInt(0),c.getInt(1),c.getInt(2))
            }
            val referenced = refs(d)
            val (used,orphan) = files.ownedFiles().partition { it.first in referenced }
            val history = d.rawQuery("SELECT COUNT(*) FROM local_media_match_jobs",null)
                .use { c -> check(c.moveToFirst()); c.getInt(0) }
            LocalMediaStorageStats(lyric[0].toInt(),lyric[1],cover[0],used.sumOf { it.second.length() },
                lyric[2].toInt(),cover[1],lyric[3].toInt(),cover[2],
                orphan.size,orphan.sumOf { it.second.length() },history,tasks.activeJob()!=null)
        }
    }

    suspend fun clearAutomatic(clearLyrics: Boolean, clearCovers: Boolean): LocalMediaCleanupResult =
        withContext(Dispatchers.IO + NonCancellable) {
            require(clearLyrics || clearCovers)
            files.withPublicationLock {
                val (lyricKeys,coverKeys) = tx { d ->
                    if (tasks.activeJob()!=null) throw LocalMediaTaskActiveException()
                    val l = if(clearLyrics) keys(d,"SELECT song_key FROM local_lyric_match WHERE match_method IN ('TAG','SEARCH')") else emptySet()
                    val c = if(clearCovers) keys(d,"SELECT song_key FROM cover_index WHERE song_type='LOCAL' AND match_method IN ('TAG','SEARCH')") else emptySet()
                    if(clearLyrics) d.delete("local_lyric_match","match_method IN ('TAG','SEARCH')",null)
                    if(clearCovers) d.delete("cover_index","song_type='LOCAL' AND match_method IN ('TAG','SEARCH')",null)
                    // Summary provenance must not claim a resource still exists after explicit clearing.
                    if(clearLyrics) d.execSQL("UPDATE local_media_match SET lyric_status='PENDING' WHERE NOT EXISTS " +
                        "(SELECT 1 FROM local_lyric_match l WHERE l.song_key=local_media_match.song_key)")
                    if(clearCovers) d.execSQL("UPDATE local_media_match SET cover_status='PENDING' WHERE NOT EXISTS " +
                        "(SELECT 1 FROM cover_index c WHERE c.song_key=local_media_match.song_key AND c.match_method IS NOT NULL)")
                    d.execSQL("DELETE FROM local_media_match WHERE NOT EXISTS (SELECT 1 FROM local_lyric_match l WHERE l.song_key=local_media_match.song_key) " +
                        "AND NOT EXISTS (SELECT 1 FROM cover_index c WHERE c.song_key=local_media_match.song_key AND c.match_method IS NOT NULL)")
                    l to c
                }
                lyrics.invalidateKeys(lyricKeys)
                covers.invalidateReferences(coverKeys.mapTo(hashSetOf()) { it.removePrefix("LOCAL:") })
                tasks.notifyMaintenanceChanged()
                val result = if(clearCovers) collectOrphansLocked(0) else LocalMediaCleanupResult()
                result.copy(lyrics=lyricKeys.size,covers=coverKeys.size)
            }
        }

    /** Old temp files and unreferenced content hashes only; no following links, no directory recursion. */
    suspend fun collectOrphans(graceMillis: Long = 0): LocalMediaCleanupResult =
        withContext(Dispatchers.IO + NonCancellable) {
            files.withPublicationLock { collectOrphansLocked(graceMillis.coerceAtLeast(0)) }
        }

    private fun collectOrphansLocked(graceMillis: Long): LocalMediaCleanupResult {
        val referenced = refs(db)
        val now = System.currentTimeMillis()
        var removed = 0; var bytes = 0L; var failed = 0
        files.ownedFiles().forEach { (path,file) ->
            if(path !in referenced && now-file.lastModified() >= graceMillis) {
                val length = file.length()
                if(runCatching { file.delete() }.getOrDefault(false)) { removed++; bytes+=length }
                else failed++
            }
        }
        return LocalMediaCleanupResult(files=removed,bytes=bytes,failedFiles=failed)
    }

    /** Preserve active jobs and unresolved candidate confirmations. History deletion never deletes saved media. */
    suspend fun clearHistory(): LocalMediaCleanupResult = withContext(Dispatchers.IO + NonCancellable) {
        val removed = tx { d ->
            val condition = "state IN ('COMPLETED','PARTIAL_COMPLETED','CANCELLED') AND NOT EXISTS " +
                "(SELECT 1 FROM local_media_match_items i WHERE i.job_id=local_media_match_jobs.job_id AND i.state='WAITING_CONFIRMATION')"
            val ids = "SELECT job_id FROM local_media_match_jobs WHERE $condition"
            d.execSQL("DELETE FROM local_media_match_candidates WHERE job_id IN ($ids)")
            d.execSQL("DELETE FROM local_media_match_items WHERE job_id IN ($ids)")
            d.delete("local_media_match_jobs",condition,null)
        }
        tasks.notifyMaintenanceChanged()
        LocalMediaCleanupResult(histories=removed)
    }
}
