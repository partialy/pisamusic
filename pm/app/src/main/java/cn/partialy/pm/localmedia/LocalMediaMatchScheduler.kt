package cn.partialy.pm.localmedia

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.utils.LocalLibraryTrack
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Singleton
class LocalMediaMatchScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val library: LocalMusicLibrarySource,
    private val store: LocalMediaMatchTaskStore,
) {
    private val manager get() = WorkManager.getInstance(context)
    private fun name(job: LocalMediaMatchJob) = "local-media-match-${job.id}-${job.generation}"

    private fun enqueue(job: LocalMediaMatchJob) {
        enqueueWork(context,job.id,job.generation,ExistingWorkPolicy.KEEP)
    }

    internal companion object {
        fun enqueueWork(context: Context, id: String,generation: Long,policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<LocalMediaMatchWorker>()
            .setInputData(workDataOf("jobId" to id, "generation" to generation))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("local-media-match-$id-$generation",policy,request)
            .result.get()
        }
    }

    suspend fun start(scopeType: String, scopeLabel: String, options: LocalMediaMatchOptions,
        recordIds: Set<String>? = null): LocalMediaMatchJob = withContext(Dispatchers.IO) {
        check(ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) { "批量词图暂未开放" }
        val tracks = if (recordIds == null) library.queryTracks()
            else library.queryTracksByIds(recordIds).values.toList()
        // Snapshot actual file identity before persisting the scope, not at first network request.
        val signatures = tracks.associate { track ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            track.recordId to LocalFileSignature.reference(context,track.reference)
        }
        store.create(scopeType,scopeLabel,options,tracks,signatures).also(::enqueue)
    }

    suspend fun startTracks(scopeType: String,scopeLabel: String,options: LocalMediaMatchOptions,
        tracks: List<LocalLibraryTrack>): LocalMediaMatchJob =
        start(scopeType,scopeLabel,options,tracks.mapTo(hashSetOf()) { it.recordId })

    suspend fun restore() = withContext(Dispatchers.IO) {
        if (ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) {
            store.activeJob()?.takeIf { it.state.runnable }?.let(::enqueue)
        }
    }

    suspend fun pause(id: String): Boolean = withContext(Dispatchers.IO) {
        val old = store.pause(id) ?: return@withContext false
        manager.cancelUniqueWork(name(old))
        true
    }
    suspend fun cancel(id: String): Boolean = withContext(Dispatchers.IO) {
        val old = store.cancel(id) ?: return@withContext false
        manager.cancelUniqueWork(name(old))
        true
    }
    suspend fun resume(id: String): Boolean = withContext(Dispatchers.IO) {
        store.resume(id)?.also(::enqueue) != null
    }
    suspend fun retry(id: String,recordId: String? = null): Boolean = withContext(Dispatchers.IO) {
        store.retry(id,recordId)?.also(::enqueue) != null
    }
    suspend fun confirm(id: String,recordId: String,sourceType: String,sourceId: String,
        lyrics: Boolean = true,covers: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        store.confirm(id,recordId,sourceType,sourceId,lyrics,covers)?.also(::enqueue) != null
    }
    suspend fun skipConfirmation(id: String, recordId: String): Boolean = withContext(Dispatchers.IO) {
        store.skipConfirmation(id,recordId)
    }

    @EntryPoint @InstallIn(SingletonComponent::class)
    interface Dependencies { fun localMediaMatchCoordinator(): LocalMediaMatchCoordinator }
}

/** Reuse the project's standard CoroutineWorker + Hilt EntryPoint pattern. */
class LocalMediaMatchWorker(context: Context, params: WorkerParameters): CoroutineWorker(context,params) {
    override suspend fun doWork(): Result {
        // 旧版本已经排队的任务也不执行，任务记录保留待后续恢复。
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) return Result.success()
        val id=inputData.getString("jobId") ?: return Result.failure()
        val generation=inputData.getLong("generation",-1)
        if(generation<0) return Result.failure()
        val coordinator=EntryPointAccessors.fromApplication(applicationContext,
            LocalMediaMatchScheduler.Dependencies::class.java).localMediaMatchCoordinator()
        return try {
            when(coordinator.drain(id,generation)) {
                LocalMediaDrainResult.DONE -> Result.success()
                LocalMediaDrainResult.RETRY -> Result.retry()
                LocalMediaDrainResult.CONTINUE -> {
                    withContext(Dispatchers.IO) {
                        LocalMediaMatchScheduler.enqueueWork(applicationContext,id,generation,ExistingWorkPolicy.APPEND_OR_REPLACE)
                    }
                    Result.success()
                }
            }
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) {
            android.util.Log.w("LocalMediaMatch","词图任务暂未完成: ${e.javaClass.simpleName}")
            Result.retry()
        }
    }
}
