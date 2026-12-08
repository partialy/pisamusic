package cn.partialy.pm.localmedia

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import com.google.gson.Gson
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** SQLite 是任务唯一事实来源；仅 IO 调用。网络请求不持有事务。 */
@Singleton
class LocalMediaMatchTaskStore @Inject constructor(private val index: LocalMediaIndexDbStore) {
    private val gson = Gson()
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    private val db get() = index.matchDatabase
    internal fun notifyMaintenanceChanged() = changed()
    private fun changed() { _revision.update { it + 1 } }
    private fun <T> tx(block: (SQLiteDatabase) -> T): T {
        val database = db
        database.beginTransaction()
        try {
            val result = block(database)
            database.setTransactionSuccessful()
            return result
        } finally { database.endTransaction() }
    }

    fun create(scopeType: String, scopeLabel: String, options: LocalMediaMatchOptions,
        tracks: List<LocalLibraryTrack>, signatures: Map<String,String?> = emptyMap()): LocalMediaMatchJob {
        val distinct = tracks.filter { it.recordId.isNotBlank() }.distinctBy { it.recordId }
        require(distinct.isNotEmpty())
        val result = tx { d ->
            check(activeJob() == null) { "已有词图任务，请先处理当前任务" }
            val now = System.currentTimeMillis()
            val job = LocalMediaMatchJob(UUID.randomUUID().toString(), scopeType, scopeLabel, options,
                LocalMediaJobState.QUEUED, 0, distinct.size, now)
            d.insertOrThrow(JOBS, null, ContentValues().apply {
                put("job_id", job.id); put("scope_type", scopeType); put("scope_snapshot", scopeLabel)
                put("options_json", gson.toJson(options)); put("state", job.state.name); put("total", job.total)
                put("created_at", now); put("updated_at", now)
            })
            distinct.forEach { track ->
                d.insertOrThrow(ITEMS, null, ContentValues().apply {
                    put("job_id", job.id); put("local_record_id", track.recordId)
                    put("song_key", LocalMediaIndexDbStore.mediaKey(track.song.type, track.song.id))
                    put("file_signature", signatures[track.recordId])
                    put("state", LocalMediaItemState.PENDING.name)
                    put("lyric_status", if (options.lyrics) "PENDING" else "SKIPPED")
                    put("cover_status", if (options.covers) "PENDING" else "SKIPPED")
                    put("updated_at", now)
                })
            }
            job
        }
        changed()
        return result
    }

    fun getJob(id: String): LocalMediaMatchJob? = db.query(JOBS, null, "job_id = ?", arrayOf(id),
        null, null, null, "1").use { if (it.moveToFirst()) it.job() else null }

    fun activeJob(): LocalMediaMatchJob? = db.query(JOBS, null,
        "state IN ('QUEUED','RUNNING','WAITING_NETWORK','PAUSED')", null, null, null, "created_at DESC", "1")
        .use { if (it.moveToFirst()) it.job() else null }

    fun history(limit: Int = 30, offset: Int = 0): List<LocalMediaMatchJob> =
        db.query(JOBS, null, null, null, null, null, "created_at DESC", "${limit.coerceIn(1,100)} OFFSET ${offset.coerceAtLeast(0)}")
            .use { c -> buildList { while(c.moveToNext()) add(c.job()) } }

    fun progress(id: String): LocalMediaJobProgress? {
        val job = getJob(id) ?: return null
        val counts = db.rawQuery("SELECT state,COUNT(*) FROM $ITEMS WHERE job_id=? GROUP BY state", arrayOf(id))
            .use { c -> buildMap { while (c.moveToNext()) put(LocalMediaItemState.valueOf(c.getString(0)), c.getInt(1)) } }
        return LocalMediaJobProgress(job, counts)
    }

    fun items(id: String, states: Set<LocalMediaItemState> = emptySet(), limit: Int = 100, offset: Int = 0): List<LocalMediaMatchItem> {
        val filter = if (states.isEmpty()) "" else " AND state IN (" + states.joinToString(",") { "?" } + ")"
        return db.query(ITEMS, null, "job_id=?" + filter, (listOf(id) + states.map { it.name }).toTypedArray(),
            null, null, "local_record_id", "${limit.coerceIn(1,200)} OFFSET ${offset.coerceAtLeast(0)}")
            .use { c -> buildList { while(c.moveToNext()) add(c.item()) } }
    }

    fun getItem(jobId: String, recordId: String): LocalMediaMatchItem? = db.query(ITEMS, null,
        "job_id=? AND local_record_id=?", arrayOf(jobId,recordId), null,null,null,"1")
        .use { if(it.moveToFirst()) it.item() else null }

    fun begin(id: String, generation: Long): Boolean = tx { d ->
        val job = getJob(id) ?: return@tx false
        if (job.generation != generation || !job.state.runnable) return@tx false
        d.update(ITEMS, values("state" to "PENDING", "lease_until" to null), "job_id=? AND state='RUNNING'", arrayOf(id))
        updateJob(d,id,values("state" to "RUNNING", "last_error_code" to null))
        true
    }.also { if(it) changed() }

    fun claim(id: String, generation: Long): LocalMediaMatchItem? = tx { d ->
        if (!runnable(id,generation)) return@tx null
        val now = System.currentTimeMillis()
        // A single future retry acts as a job-wide cooldown after a transient failure.
        val cooling = d.rawQuery("SELECT 1 FROM $ITEMS WHERE job_id=? AND state='PENDING' AND next_retry_at>? LIMIT 1",
            arrayOf(id,now.toString())).use { it.moveToFirst() }
        if (cooling) return@tx null
        val item = d.query(ITEMS,null,"job_id=? AND state='PENDING' AND (next_retry_at IS NULL OR next_retry_at<=?)",
            arrayOf(id,now.toString()),null,null,"local_record_id","1").use { if(it.moveToFirst()) it.item() else null }
            ?: return@tx null
        d.update(ITEMS,values("state" to "RUNNING","generation" to generation,
            "lease_until" to (now+600_000L),"next_retry_at" to null), "job_id=? AND local_record_id=?",arrayOf(id,item.recordId))
        item.copy(state=LocalMediaItemState.RUNNING,generation=generation,nextRetryAt=null)
    }.also { if(it!=null) changed() }

    fun releaseInterrupted(id: String, generation: Long) = tx { d ->
        if (!runnable(id,generation)) return@tx
        d.update(ITEMS,values("state" to "PENDING","lease_until" to null),
            "job_id=? AND state='RUNNING'",arrayOf(id))
        updateJob(d,id,values("state" to "QUEUED"))
    }.also { changed() }

    fun runnable(id: String, generation: Long): Boolean =
        getJob(id)?.let { it.generation == generation && it.state.runnable } == true

    fun canCommit(item: LocalMediaMatchItem): Boolean =
        runnable(item.jobId,item.generation) && getItem(item.jobId,item.recordId)?.let {
            it.generation == item.generation && it.state == LocalMediaItemState.RUNNING
        } == true

    fun update(item: LocalMediaMatchItem, signature: String? = item.signature,
        lyric: LocalMediaResourceState = item.lyric, cover: LocalMediaResourceState = item.cover,
        state: LocalMediaItemState = LocalMediaItemState.RUNNING, error: String? = null,
        attempt: Int = item.attempt, retryAt: Long? = null): Boolean = tx { d ->
        if (!canCommit(item)) return@tx false
        d.update(ITEMS,values("file_signature" to signature,"lyric_status" to lyric.name,
            "cover_status" to cover.name,"state" to state.name,"last_error_code" to error,
            "attempt_count" to attempt,"next_retry_at" to retryAt,
            "lease_until" to if(state == LocalMediaItemState.RUNNING) System.currentTimeMillis()+600_000L else null),
            "job_id=? AND local_record_id=?",arrayOf(item.jobId,item.recordId)) == 1
    }.also { if(it) changed() }

    /** 由资源索引写入事务内部调用。同一 SQLite 文件同一线程，资源与成功检查点同时提交。 */
    internal fun markResourceSaved(item: LocalMediaMatchItem, lyric: Boolean) {
        check(db.inTransaction() && canCommit(item)) { "词图任务已失效" }
        val field = if (lyric) "lyric_status" else "cover_status"
        check(db.update(ITEMS,values(field to "SUCCESS"),"job_id=? AND local_record_id=?",
            arrayOf(item.jobId,item.recordId)) == 1)
    }

    fun saveCandidates(item: LocalMediaMatchItem, candidates: List<LocalMediaCandidate>,
        lyric: LocalMediaResourceState, cover: LocalMediaResourceState): Boolean = tx { d ->
        if (!canCommit(item)) return@tx false
        d.delete(CANDIDATES,"job_id=? AND local_record_id=?",arrayOf(item.jobId,item.recordId))
        candidates.take(5).forEachIndexed { rank, candidate ->
            d.insertOrThrow(CANDIDATES,null,values("job_id" to item.jobId,"local_record_id" to item.recordId,
                "source_type" to candidate.song.type.name,"source_song_id" to candidate.song.id,
                "metadata_json" to gson.toJson(candidate.song.copy(embeddedCoverArt=null,lyric=null)),
                "score" to candidate.score,"rank" to rank,"created_at" to System.currentTimeMillis()).apply { remove("updated_at") })
        }
        d.update(ITEMS,values("state" to "WAITING_CONFIRMATION","lyric_status" to lyric.name,
            "cover_status" to cover.name,"last_error_code" to "LOW_CONFIDENCE","lease_until" to null),
            "job_id=? AND local_record_id=?",arrayOf(item.jobId,item.recordId))
        true
    }.also { if(it) changed() }

    fun candidates(jobId: String,recordId: String): List<LocalMediaCandidate> =
        db.query(CANDIDATES,null,"job_id=? AND local_record_id=?",arrayOf(jobId,recordId),null,null,"rank ASC")
            .use { c -> buildList { while(c.moveToNext()) {
                val song = gson.fromJson(c.str("metadata_json"),SongInfo::class.java)
                add(LocalMediaCandidate(song,c.getDouble(c.getColumnIndexOrThrow("score")),false,null))
            } } }

    fun replacePendingCandidates(jobId: String, recordId: String, candidates: List<LocalMediaCandidate>): Boolean = tx { d ->
        if (getItem(jobId, recordId)?.state != LocalMediaItemState.WAITING_CONFIRMATION) return@tx false
        if (candidates.isEmpty()) return@tx false
        d.delete(CANDIDATES,"job_id=? AND local_record_id=?",arrayOf(jobId,recordId))
        candidates.distinctBy { it.song.type to it.song.id }.take(5).forEachIndexed { rank,candidate ->
            d.insertOrThrow(CANDIDATES,null,values("job_id" to jobId,"local_record_id" to recordId,
                "source_type" to candidate.song.type.name,"source_song_id" to candidate.song.id,
                "metadata_json" to gson.toJson(candidate.song.copy(embeddedCoverArt=null,lyric=null)),
                "score" to candidate.score,"rank" to rank,"created_at" to System.currentTimeMillis()).apply { remove("updated_at") })
        }
        true
    }.also { if(it) changed() }

    fun matchLabel(recordId: String, signature: String?): String? {
        if(signature == null) return null
        return db.query(MATCHES,arrayOf("source_type","match_method","match_score"),
            "local_record_id=? AND file_signature=?",arrayOf(recordId,signature),null,null,null,"1").use {
            if(!it.moveToFirst()) null else {
                val method = when(it.getString(1)) {
                    "TAG" -> "标签"
                    "SEARCH" -> "搜索"
                    "MANUAL" -> "人工"
                    else -> "匹配"
                }
                listOfNotNull(it.getString(0),method,if(it.isNull(2)) null else "${it.getDouble(2).toInt()}分").joinToString(" · ")
            }
        }
    }

    fun chosenCandidate(item: LocalMediaMatchItem): SongInfo? = db.query(CANDIDATES,null,
        "job_id=? AND local_record_id=? AND rank=-1",arrayOf(item.jobId,item.recordId),null,null,null,"1")
        .use { if(it.moveToFirst()) gson.fromJson(it.str("metadata_json"),SongInfo::class.java) else null }

    fun recordMatch(item: LocalMediaMatchItem, source: SongInfo, method: LocalMediaMatchMethod,
        score: Double?, lyric: LocalMediaResourceState, cover: LocalMediaResourceState) = tx { d ->
        if (!canCommit(item)) return@tx
        val now = System.currentTimeMillis()
        val existing = d.query(MATCHES,arrayOf("created_at","match_method","file_signature"),"local_record_id=?",
            arrayOf(item.recordId),null,null,null).use { c ->
            if(c.moveToFirst()) Triple(c.getLong(0),c.getString(1),c.getString(2)) else null
        }
        if (existing?.second == "MANUAL" && existing.third == item.signature && method != LocalMediaMatchMethod.MANUAL) return@tx
        d.insertWithOnConflict(MATCHES,null,values("local_record_id" to item.recordId,"song_key" to item.songKey,
            "file_signature" to item.signature,"source_type" to source.type.name,"source_song_id" to source.id,
            "source_song_name" to source.name,"source_artist" to source.artist,"source_album" to source.album,
            "source_duration_ms" to source.durationMs,"match_method" to method.name,"match_score" to score,
            "lyric_status" to lyric.name,"cover_status" to cover.name,"created_at" to (existing?.first ?: now),
            "updated_at" to now),SQLiteDatabase.CONFLICT_REPLACE)
    }

    internal fun finishOrWait(id: String,generation: Long): LocalMediaDrainResult = tx { d ->
        if (!runnable(id,generation)) return@tx LocalMediaDrainResult.DONE
        val counts = progress(id)?.counts.orEmpty()
        val unfinished = (counts[LocalMediaItemState.PENDING] ?: 0)+(counts[LocalMediaItemState.RUNNING] ?: 0)
        if(unfinished>0) {
            val cooling = d.rawQuery("SELECT 1 FROM $ITEMS WHERE job_id=? AND state='PENDING' AND next_retry_at>? LIMIT 1",
                arrayOf(id,System.currentTimeMillis().toString())).use { it.moveToFirst() }
            updateJob(d,id,values("state" to if(cooling) "WAITING_NETWORK" else "QUEUED"))
            return@tx if(cooling) LocalMediaDrainResult.RETRY else LocalMediaDrainResult.CONTINUE
        }
        val partial = listOf(LocalMediaItemState.WAITING_CONFIRMATION,LocalMediaItemState.FAILED,
            LocalMediaItemState.PARTIAL_SUCCESS,LocalMediaItemState.CANCELLED).any { (counts[it] ?: 0)>0 }
        updateJob(d,id,values("state" to if(partial) "PARTIAL_COMPLETED" else "COMPLETED",
            "finished_at" to System.currentTimeMillis()))
        LocalMediaDrainResult.DONE
    }.also { changed() }

    fun pauseForStorage(id: String, generation: Long): Boolean = tx { d ->
        if (!runnable(id,generation)) return@tx false
        updateJob(d,id,values("state" to "PAUSED","generation" to generation+1,
            "last_error_code" to "STORAGE_FULL"))
        d.update(ITEMS,values("state" to "PENDING","lease_until" to null),
            "job_id=? AND state='RUNNING'",arrayOf(id))
        true
    }.also { if(it) changed() }

    fun pause(id: String): LocalMediaMatchJob? = transition(id,LocalMediaJobState.PAUSED)
    fun cancel(id: String): LocalMediaMatchJob? = transition(id,LocalMediaJobState.CANCELLED)
    private fun transition(id: String,state: LocalMediaJobState): LocalMediaMatchJob? = tx { d ->
        val job = getJob(id) ?: return@tx null
        if(!job.state.active || job.state == state) return@tx null
        val cancel = state == LocalMediaJobState.CANCELLED
        updateJob(d,id,values("state" to state.name,"generation" to job.generation+1,
            "finished_at" to if(cancel) System.currentTimeMillis() else null))
        d.update(ITEMS,values("state" to if(cancel) "CANCELLED" else "PENDING","lease_until" to null),
            "job_id=? AND state IN (" + (if(cancel) "'PENDING','RUNNING','WAITING_CONFIRMATION'" else "'RUNNING'") + ")",arrayOf(id))
        job
    }.also { if(it!=null) changed() }

    fun resume(id: String): LocalMediaMatchJob? = tx { d ->
        val job=getJob(id) ?: return@tx null
        if(job.state!=LocalMediaJobState.PAUSED) return@tx null
        updateJob(d,id,values("state" to "QUEUED","generation" to job.generation+1,"finished_at" to null,"last_error_code" to null))
        getJob(id)
    }.also { if(it!=null) changed() }

    fun retry(id: String, recordId: String? = null): LocalMediaMatchJob? =
        requeue(id,recordId,null)
    fun confirm(id: String, recordId: String, sourceType: String, sourceId: String,
        lyrics: Boolean = true, covers: Boolean = true): LocalMediaMatchJob? =
        requeue(id,recordId,sourceType to sourceId,lyrics,covers)

    private fun requeue(id: String,recordId: String?,selected: Pair<String,String>?,
        lyrics: Boolean = true,covers: Boolean = true): LocalMediaMatchJob? = tx { d ->
        val job=getJob(id) ?: return@tx null
        val active=activeJob()
        if(active!=null) return@tx null
        val args=mutableListOf(id)
        var where="job_id=?"
        if(recordId!=null){where+=" AND local_record_id=?";args+=recordId}
        where+=if(selected!=null) " AND state='WAITING_CONFIRMATION'" else " AND state IN ('FAILED','PARTIAL_SUCCESS')"
        if(selected!=null) {
            val item=getItem(id,requireNotNull(recordId)) ?: return@tx null
            if(item.state!=LocalMediaItemState.WAITING_CONFIRMATION) return@tx null
            if ((!lyrics || item.lyric.done) && (!covers || item.cover.done)) return@tx null
            val chosen = d.update(CANDIDATES,ContentValues().apply { put("rank",-1) },"job_id=? AND local_record_id=? AND source_type=? AND source_song_id=?",
                arrayOf(id,recordId,selected.first,selected.second))
            if(chosen!=1) return@tx null
            if(!lyrics && !item.lyric.done) d.update(ITEMS,values("lyric_status" to "SKIPPED"),
                "job_id=? AND local_record_id=?",arrayOf(id,recordId))
            if(!covers && !item.cover.done) d.update(ITEMS,values("cover_status" to "SKIPPED"),
                "job_id=? AND local_record_id=?",arrayOf(id,recordId))
        }
        val count=d.update(ITEMS,values("state" to "PENDING","attempt_count" to 0,"next_retry_at" to null,
            "last_error_code" to null,"lease_until" to null),where,args.toTypedArray())
        if(count==0) return@tx null
        // 清理后历史成功仍是历史快照；重试时必须重新检查已删除的匹配资源。
        if (selected == null) {
            for ((field, table) in listOf("lyric_status" to "local_lyric_match", "cover_status" to "cover_index")) {
                val matched = if (table == "cover_index") " AND match_method IS NOT NULL" else ""
                d.execSQL("UPDATE $ITEMS SET $field='PENDING' WHERE job_id=? AND state='PENDING' AND $field='SUCCESS' " +
                    "AND NOT EXISTS (SELECT 1 FROM $table WHERE $table.song_key=$ITEMS.song_key$matched)",
                    arrayOf(id))
            }
        }
        updateJob(d,id,values("state" to "QUEUED","generation" to job.generation+1,"finished_at" to null,"last_error_code" to null))
        getJob(id)
    }.also { if(it!=null) changed() }

    fun skipConfirmation(id: String,recordId: String): Boolean = tx { d ->
        val item=getItem(id,recordId) ?: return@tx false
        if(item.state!=LocalMediaItemState.WAITING_CONFIRMATION) return@tx false
        val lyric=if(item.lyric==LocalMediaResourceState.WAITING_CONFIRMATION) LocalMediaResourceState.SKIPPED else item.lyric
        val cover=if(item.cover==LocalMediaResourceState.WAITING_CONFIRMATION) LocalMediaResourceState.SKIPPED else item.cover
        d.update(ITEMS,values("state" to LocalMediaTaskPolicy.finalState(lyric,cover).name,
            "lyric_status" to lyric.name,"cover_status" to cover.name,"last_error_code" to null),
            "job_id=? AND local_record_id=?",arrayOf(id,recordId))
        val counts=progress(id)?.counts.orEmpty()
        if(getJob(id)?.state == LocalMediaJobState.PARTIAL_COMPLETED && listOf(LocalMediaItemState.FAILED,LocalMediaItemState.PARTIAL_SUCCESS,LocalMediaItemState.WAITING_CONFIRMATION,
                LocalMediaItemState.CANCELLED).all{(counts[it]?:0)==0})
            updateJob(d,id,values("state" to "COMPLETED"))
        true
    }.also { if(it) changed() }

    private fun updateJob(d: SQLiteDatabase,id: String,values: ContentValues) =
        d.update(JOBS,values,"job_id=?",arrayOf(id))

    private fun Cursor.str(name: String)=getString(getColumnIndexOrThrow(name))
    private fun Cursor.long(name: String)=getLong(getColumnIndexOrThrow(name))
    private fun Cursor.nullLong(name: String)=getColumnIndexOrThrow(name).let{if(isNull(it)) null else getLong(it)}
    private fun Cursor.job()=LocalMediaMatchJob(str("job_id"),str("scope_type"),str("scope_snapshot"),
        gson.fromJson(str("options_json"),LocalMediaMatchOptions::class.java),LocalMediaJobState.valueOf(str("state")),
        long("generation"),long("total").toInt(),long("created_at"),str("last_error_code"))
    private fun Cursor.item()=LocalMediaMatchItem(str("job_id"),str("local_record_id"),str("song_key"),str("file_signature"),
        LocalMediaItemState.valueOf(str("state")),LocalMediaResourceState.valueOf(str("lyric_status")),
        LocalMediaResourceState.valueOf(str("cover_status")),long("attempt_count").toInt(),nullLong("next_retry_at"),
        str("last_error_code"),long("generation"))

    private fun values(vararg pairs: Pair<String,Any?>)=ContentValues().apply {
        pairs.forEach { (key,value)-> when(value) {
            null -> putNull(key)
            is String -> put(key,value)
            is Long -> put(key,value)
            is Int -> put(key,value)
            is Double -> put(key,value)
            else -> error("unsupported column value")
        } }
        put("updated_at",System.currentTimeMillis())
    }
    companion object {
        private const val JOBS="local_media_match_jobs"
        private const val ITEMS="local_media_match_items"
        private const val MATCHES="local_media_match"
        private const val CANDIDATES="local_media_match_candidates"
    }
}
