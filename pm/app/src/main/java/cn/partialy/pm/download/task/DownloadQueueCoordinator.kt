package cn.partialy.pm.download.task

import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.config.ConfigManager
import android.content.Context
import android.util.Log
import cn.partialy.pm.download.*
import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.customsource.model.ResourcePurpose
import cn.partialy.pm.customsource.resolver.*
import cn.partialy.pm.download.storage.*
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.download.quota.SongDownloadQuotaSnapshot
import cn.partialy.pm.download.quota.DAILY_DOWNLOAD_LIMIT_EXCEEDED
import cn.partialy.pm.download.quota.DAILY_DOWNLOAD_LIMIT_MESSAGE
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.trace.TraceContext
import cn.partialy.pm.logging.trace.diagnosticScope
import cn.partialy.pm.logging.trace.RequestTraceContext
import cn.partialy.pm.model.*
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.utils.DownloadManager
import cn.partialy.pm.utils.DownloadPathManager
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class DownloadEnqueueSummary(
    val enqueuedKeys: Set<String>,
    val skippedKeys: Set<String>,
    val failedKeys: Set<String>,
    val completedSkippedKeys: Set<String> = emptySet(),
    val quotaExceeded: SongDownloadQuotaSnapshot? = null,
    val inaccessibleSkippedKeys: Set<String> = emptySet(),
)

enum class SaveTargetRetryResult { QUEUED, QUEUED_WITH_PENDING_CLEANUP, FAILED }

/** 仅保证进程存活期间执行；两个 FIFO worker 的槽位涵盖取链到文件处理全流程。 */
@Singleton
class DownloadQueueCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: DownloadTaskRepository,
    private val urlResolver: DownloadUrlResolver,
    private val lyricResolver: DownloadLyricResolver,
    private val repairer: javax.inject.Provider<AudioMetadataRepairer>,
    private val quotaRepository: SongDownloadQuotaRepository,
    private val customRouting: BusinessResourceRouting,
) {
    private sealed interface QueueRequest {
        val taskId: String
        val generation: Long
    }
    private data class Request(override val taskId: String, val song: SongInfo, val choice: DownloadQualityChoice, override val generation: Long = 0, val exactQuality: Boolean = false) : QueueRequest
    private data class SaveRequest(override val taskId: String, override val generation: Long) : QueueRequest
    private data class FinishedStaging(val audio: File, val lyrics: LyricSidecarWriteResult, val metadata: MetadataWriteResult)
    private val saveExecutor = DownloadSaveExecutor(context, repository)
    private val legacyMigration = LegacyDownloadMigration(context, repository)
    // Enable together with URI readers, settings, repair and deletion in the final rollout commit.
    private val stagedDownloadsEnabled get() = DownloadStorageRollout.enabled
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<QueueRequest>(Channel.UNLIMITED)
    private val enqueueLock = Mutex()
    private val pathLock = Any()
    private val requests = ConcurrentHashMap<String, Request>()
    private val executions = ConcurrentHashMap<String, Job>()
    private val kernelTokens = ConcurrentHashMap<String, String>()
    private val identityLocks = ConcurrentHashMap<String, Mutex>()
    private val progressSampleMarks = ConcurrentHashMap<String, Pair<Int, Long>>()

    private fun downloadTrace(taskId: String, generation: Long) = TraceContext(
        traceId = "dl_${taskId}_g${generation}",
        spanId = "g$generation",
        sessionId = taskId,
    )

    private fun logDownload(
        taskId: String,
        generation: Long,
        eventName: String,
        level: LogLevel = LogLevel.INFO,
        outcome: String? = null,
        source: String? = null,
        fields: Map<String, Any?> = emptyMap(),
        errorCode: String? = null,
        error: Throwable? = null,
    ) {
        PmLoggerRuntime.getOrNull()?.log(
            category = LogCategory.DOWNLOAD,
            level = level,
            eventName = eventName,
            fields = fields + mapOf("task_id" to taskId, "generation" to generation),
            trace = downloadTrace(taskId, generation),
            outcome = outcome,
            source = source,
            errorCode = errorCode ?: error?.javaClass?.simpleName,
            accountScope = RequestTraceContext.snapshot()?.accountScope ?: PmLoggerRuntime.currentAccountScope(context),
            throwable = error,
        )
    }

    init {
        repository.stopExecution = { id ->
            executions[id]?.cancel()
            kernelTokens[id]?.let { DownloadManager.getInstance(context).cancel(it) }
        }
        repository.awaitExecution = { id -> executions[id]?.join(); Unit }
        repository.cleanupCancelledStaging = { id, generation -> saveExecutor.discardCancelled(id, generation) }
        // Replay local repair and committed index/cleanup only; never start a network request.
        scope.launch {
            repository.awaitTaskSnapshot()
            UriAudioRepairTransaction(context, repository).recoverPending()
            repository.tasks.value.filter { it.usesStaging && it.stagingPath != null }.forEach {
                when (it.status) {
                    DownloadTaskStatus.COMPLETED -> saveExecutor.finishCommitted(it.id, it.attemptGeneration)
                    DownloadTaskStatus.CANCELLED -> saveExecutor.discardCancelled(it.id, it.attemptGeneration)
                    else -> Unit
                }
            }
        }
        repeat(2) {
            scope.launch {
                for (request in queue) {
                    val claimed = when (request) {
                        is Request -> repository.claim(request.taskId, request.generation)
                        is SaveRequest -> repository.claimSave(request.taskId, request.generation)
                    }
                    if (!claimed) {
                        // 暂停/取消/重试后的旧请求不可再占用请求索引或参与重复判定。
                        if (request is Request) requests.remove(request.taskId, request)
                        continue
                    }
                    val traceScope = diagnosticScope(downloadTrace(request.taskId, request.generation), LogCategory.DOWNLOAD,
                        (request as? Request)?.song?.type?.name, PmLoggerRuntime.currentAccountScope(context))
                    val job = scope.launch(traceScope, start = CoroutineStart.LAZY) {
                        when (request) {
                            is Request -> execute(request)
                            is SaveRequest -> saveExecutor.execute(request.taskId, request.generation)
                        }
                    }
                    executions[request.taskId] = job
                    try {
                        // claim 后才发布 job；暂停可能已在登记前命中，先核对已有意图。
                        val expectedStatus = if (request is SaveRequest) DownloadTaskStatus.SAVING else DownloadTaskStatus.PREPARING
                        if (!repository.matches(request.taskId, request.generation) || repository.find(request.taskId)?.status != expectedStatus) job.cancel()
                        else job.start()
                        job.join()
                    } finally {
                        // 包括 LAZY job 启动前取消及 execute 正常早退，实际执行结束才确认暂停。
                        if (job.isCompleted) repository.withAttempt(request.taskId, request.generation) {
                            if (repository.find(request.taskId)?.status == DownloadTaskStatus.PAUSING) {
                                repository.markPaused(request.taskId, request.generation)
                            }
                        }
                        executions.remove(request.taskId, job)
                        if (request is Request) requests.remove(request.taskId, request)
                    }
                }
            }
        }
    }

    suspend fun enqueue(songs: List<SongInfo>, choice: DownloadQualityChoice): DownloadEnqueueSummary =
        scope.async {
            enqueueLock.withLock {
                val enqueued = linkedSetOf<String>()
                val skipped = linkedSetOf<String>()
                val completedSkipped = linkedSetOf<String>()
                val inaccessibleSkipped = linkedSetOf<String>()
                val failed = linkedSetOf<String>()
                val pendingSongs = mutableListOf<SongInfo>()
                val missingEvidence = mutableMapOf<String, DownloadTask>()
                val qualityKey = choice.toPlaybackQualityKey()
                val session = AccountSessionStore.read(context)
                val access = MusicQualityAccessState(session.loggedIn, session.vipActive)

                for (song in songs.distinctBy { "${it.type}:${it.id}" }) {
                    val key = "${song.type}:${song.id}"
                    if (song.id.isBlank() || !song.playable || !MusicSourceRuntime.can(song.type, MusicCapability.DOWNLOAD) ||
                        !MusicQualityAccessPolicy.isChoiceAllowed(song.type, choice, access)
                    ) {
                        failed += key
                        continue
                    }
                    val duplicate = requests.values.any {
                        it.song.type == song.type && it.song.id == song.id && it.choice == choice &&
                            repository.find(it.taskId)?.status?.isActive == true
                    }
                    missingEvidence.putAll(confirmedMissing(song, qualityKey))
                    if (duplicate || !repository.canEnqueue(song, qualityKey, missingEvidence)) {
                        skipped += key
                        val completed = repository.tasks.value.filter { existing ->
                            existing.source == song.type && existing.songId == song.id &&
                                existing.qualityKey == qualityKey && existing.status == DownloadTaskStatus.COMPLETED &&
                                missingEvidence[existing.id] != existing
                        }
                        if (completed.any { DownloadTaskAvailability.stat(context, it).availability == DownloadArtifactAvailability.AVAILABLE }) {
                            completedSkipped += key
                        } else if (completed.isNotEmpty()) inaccessibleSkipped += key
                    } else {
                        pendingSongs += song
                    }
                    yield()
                }

                if (pendingSongs.isEmpty()) {
                    return@withLock DownloadEnqueueSummary(enqueued, skipped, failed, completedSkipped, inaccessibleSkippedKeys = inaccessibleSkipped)
                }

                val destination = if (stagedDownloadsEnabled) {
                    try {
                        DownloadPathManager.getDestination(context).also {
                            val probe = DownloadDirectoryProbe.run(DownloadStorageRegistry(context).backend(it), context)
                            check(probe.usable) { probe.error ?: "下载目录检测失败" }
                            check(listOfNotNull(context.getExternalFilesDir(null), context.filesDir).any { root ->
                                root.isDirectory && root.canWrite() && root.usableSpace > 0
                            }) { "下载临时空间不可用" }
                        }
                    } catch (_: Exception) {
                        failed += pendingSongs.map { "${it.type}:${it.id}" }
                        return@withLock DownloadEnqueueSummary(enqueued, skipped, failed, completedSkipped, inaccessibleSkippedKeys = inaccessibleSkipped)
                    }
                } else null

                // Only Server-only tasks participate in batch preflight. Mixed tasks choose per song in the worker.
                val batchId = java.util.UUID.randomUUID().toString()
                val taskIds = pendingSongs.map { java.util.UUID.randomUUID().toString() }
                val serverIndices = if(pendingSongs.any{customRouting.mode(it,ResourcePurpose.DOWNLOAD)!=ProviderMode.builtin})emptySet() else pendingSongs.indices.toSet()
                val acquireResult = if(serverIndices.isEmpty())null else quotaRepository.acquire(
                    clientBatchId=batchId,
                    songs=serverIndices.map{pendingSongs[it]},
                    choice=choice,
                    preparedTaskIds=serverIndices.map{taskIds[it]},
                )
                val quotaExceeded=acquireResult?.takeUnless{it.allowed}?.let{it.quota.copy(reason=it.reason)}

                for ((index, song) in pendingSongs.withIndex()) {
                    val key = "${song.type}:${song.id}"
                    val serverOnly=index in serverIndices
                    if(serverOnly&&acquireResult?.allowed!=true)continue
                    val task = repository.enqueueTask(song, qualityKey, taskIds[index], if(serverOnly)batchId else null, destination, missingEvidence, acquireResult?.downloadProtocolVersion?:MusicSourceRuntime.downloadProtocolVersion())
                    if (task == null) {
                        skipped += key
                    } else {
                        val request = Request(task.id, song.copy(embeddedCoverArt = null, lyric = null), choice)
                        requests[task.id] = request
                        queue.send(request)
                        enqueued += key
                        logDownload(
                            taskId = task.id,
                            generation = task.attemptGeneration,
                            eventName = "download_enqueue",
                            source = song.type.name,
                            fields = mapOf("quality_key" to qualityKey),
                        )
                    }
                }
                DownloadEnqueueSummary(enqueued, skipped, failed, completedSkipped, quotaExceeded=quotaExceeded, inaccessibleSkippedKeys = inaccessibleSkipped)
            }
        }.await()

    fun pause(taskId: String): Boolean {
        if (!repository.requestPause(taskId)) return false
        if (repository.find(taskId)?.status == DownloadTaskStatus.PAUSING) {
            if (kernelTokens.containsKey(taskId)) DownloadManager.getInstance(context).pause(kernelTokens.getValue(taskId))
            else executions[taskId]?.cancel()
        }
        return true
    }

    fun pauseAll(): Int = repository.tasks.value.filter { it.status.canPause }.map { it.id }.count(::pause)

    suspend fun resume(taskId: String): Boolean = enqueueLock.withLock {
        val task = repository.find(taskId) ?: return@withLock false
        if (!task.status.canResume) return@withLock false
        resumeTask(task)
    }

    suspend fun resumeAll(): Int {
        val ids = repository.tasks.value.filter { it.status.canResume }.sortedWith(compareBy<DownloadTask> { it.createdAt }.thenBy { it.id }).map { it.id }
        var count = 0
        ids.forEach { if (resume(it)) count++ }
        return count
    }

    private suspend fun resumeTask(original: DownloadTask, missing: DownloadTask? = null): Boolean {
        executions[original.id]?.join()
        val task = try {
            withContext(Dispatchers.IO) {
                val latest = repository.find(original.id) ?: return@withContext null
                if (latest.status != original.status || latest.attemptGeneration != original.attemptGeneration) return@withContext null
                if (stagedDownloadsEnabled && !latest.usesStaging && latest.status != DownloadTaskStatus.COMPLETED) legacyMigration.migrate(latest)
                else latest
            }
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            repository.setPauseReason(original.id, error.message ?: "旧下载任务迁移失败，请检查原目录")
            return false
        } ?: return false
        val choice = playbackQualityChoiceFromKey(task.qualityKey) ?: return false
        if (!choice.canDownload(task.source)) {
            repository.setPauseReason(task.id, DownloadFailureKind.ACCESS.description)
            return false
        }
        val target = task.workPath?.let(::File)
        if (task.usesStaging && target != null && (target.isFile || File(target.path + ".stage." + target.extension).exists())) {
            repository.setPauseReason(task.id, "本地音频尚需校验或恢复，已保留文件，不重新取链")
            return false
        }
        if (target != null && (!target.isAbsolute || target.canonicalPath != target.absolutePath || target.parentFile?.let { !it.isDirectory || !it.canWrite() } != false)) {
            repository.setPauseReason(task.id, "原下载目录不可用")
            return false
        }
        val queued = repository.requeue(task.id, missing) ?: return false
        val song = SongInfo(
            task.songId, task.source, task.title, task.artist, task.coverUrl, album = task.album,
            musicServiceExtra = task.musicServiceExtra, durationMs = task.durationMs,
        )
        val request = Request(task.id, song, choice, queued.attemptGeneration, exactQuality = true)
        requests[task.id] = request
        queue.send(request)
        return true
    }

    suspend fun retry(task: DownloadTask): DownloadEnqueueSummary = enqueueLock.withLock {
        val current = repository.find(task.id)
        val key = "${task.source}:${task.songId}"
        if (current?.status == DownloadTaskStatus.SAVE_FAILED) {
            // Only local save work. No online source or quality gating and no quota call.
            executions[current.id]?.join()
            val ready = try { saveExecutor.prepareSaveRetry(current.id) }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                Log.w("DownloadQueue", "local staging recovery deferred task=${current.id}", error)
                null
            }
            val queued = ready?.let { repository.queueSaveRetry(it.id, expectedGeneration = it.attemptGeneration) }
            if (queued != null) queue.send(SaveRequest(queued.id, queued.attemptGeneration))
            return@withLock DownloadEnqueueSummary(if (queued != null) setOf(key) else emptySet(), emptySet(), if (queued == null) setOf(key) else emptySet())
        }
        if (current?.status == DownloadTaskStatus.FAILED && !current.usesStaging && current.targetPath?.let { AudioMetadataVerifier.isReadable(File(it)) } == true) {
            repairer.get().repairSelected(setOf(current.id))
            val restored = repository.find(current.id)?.status == DownloadTaskStatus.COMPLETED
            return@withLock DownloadEnqueueSummary(if (restored) setOf(key) else emptySet(), emptySet(), if (restored) emptySet() else setOf(key))
        }
        val missing = current?.takeIf { it.status == DownloadTaskStatus.COMPLETED &&
            DownloadTaskAvailability.stat(context, it).availability == DownloadArtifactAvailability.MISSING }
        val success = if (missing != null && stagedDownloadsEnabled) enqueueReplacement(missing)
        else current != null && current.status.isTerminal &&
            DownloadResumePolicy.canRequeue(current.status.name, missing != null) && resumeTask(current, missing)
        DownloadEnqueueSummary(if (success) setOf(key) else emptySet(), emptySet(), if (success) emptySet() else setOf(key))
    }

    /** A confirmed missing final object starts a new download, preserving the old ownership journal. */
    private suspend fun enqueueReplacement(missing: DownloadTask): Boolean = withContext(Dispatchers.IO) {
        try {
            if (repository.find(missing.id) != missing ||
                DownloadTaskAvailability.stat(context, missing).availability != DownloadArtifactAvailability.MISSING) return@withContext false
            val choice = playbackQualityChoiceFromKey(missing.qualityKey) ?: return@withContext false
            if (!choice.canDownload(missing.source) || !MusicSourceRuntime.can(missing.source, MusicCapability.DOWNLOAD)) return@withContext false
            val song = SongInfo(missing.songId, missing.source, missing.title, missing.artist, missing.coverUrl,
                album = missing.album, musicServiceExtra = missing.musicServiceExtra, durationMs = missing.durationMs)
            val destination = DownloadPathManager.getDestination(context)
            check(DownloadDirectoryProbe.run(DownloadStorageRegistry(context).backend(destination), context).usable)
            val evidence = confirmedMissing(song, missing.qualityKey)
            if (evidence[missing.id] != missing) return@withContext false
            val task = repository.enqueueTask(song, missing.qualityKey, destination = destination, confirmedMissing = evidence)
                ?: return@withContext false
            val request = Request(task.id, song, choice, task.attemptGeneration, exactQuality = true)
            requests[task.id] = request
            queue.send(request)
            true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w("DownloadQueue", "replacement download preflight failed", e)
            false
        }
    }

    suspend fun retryCleanup(taskId: String): Boolean = withContext(Dispatchers.IO) {
        executions[taskId]?.join()
        val task = repository.find(taskId) ?: return@withContext false
        if (!task.usesStaging || !task.status.isTerminal) return@withContext false
        if (task.status == DownloadTaskStatus.COMPLETED) saveExecutor.finishCommitted(taskId, task.attemptGeneration)
        if (task.status == DownloadTaskStatus.CANCELLED) saveExecutor.discardCancelled(taskId, task.attemptGeneration)
        val retiredCleaned = saveExecutor.retryRetired(taskId)
        repository.find(taskId)?.let { retiredCleaned && it.stagingPath == null && it.stagingManifestJson == null } == true
    }

    /** No network path is reachable from this operation. */
    suspend fun retrySaveAt(taskId: String, destination: DownloadDestination): SaveTargetRetryResult =
        scope.async {
            enqueueLock.withLock {
                executions[taskId]?.join()
                try {
                    val (queued, pending) = saveExecutor.retryAtDestination(taskId, destination)
                    if (queued == null) return@withLock SaveTargetRetryResult.FAILED
                    queue.send(SaveRequest(queued.id, queued.attemptGeneration))
                    if (pending) SaveTargetRetryResult.QUEUED_WITH_PENDING_CLEANUP else SaveTargetRetryResult.QUEUED
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    Log.w("DownloadQueue", "save target unavailable task=$taskId", e)
                    SaveTargetRetryResult.FAILED
                }
            }
        }.await()

    /** Provider I/O happens outside repository stateLock; evidence is tied to exact row snapshots. */
    private fun confirmedMissing(song: SongInfo, qualityKey: String): Map<String, DownloadTask> =
        repository.tasks.value.filter {
            it.status == DownloadTaskStatus.COMPLETED && it.source == song.type &&
                it.songId == song.id && it.qualityKey == qualityKey &&
                DownloadTaskAvailability.stat(context, it).availability == DownloadArtifactAvailability.MISSING
        }.associateBy { it.id }

    private suspend fun resolveByProvider(request: Request): ResolvedDownloadUrl {
        val task=repository.find(request.taskId)?:throw CancellationException("下载任务已移除")
        val lockedLocal=isLocalResourceIdentity(task.downloadResourceIdentity)
        val mode=when{
            lockedLocal->ProviderMode.custom_only
            task.downloadResourceIdentity!=null||task.serverDownloadBatchId!=null->ProviderMode.builtin
            else->customRouting.mode(request.song,ResourcePurpose.DOWNLOAD)
        }
        val chosen=executeProviderOrder(mode,
            local={customRouting.local(request.song,request.choice,ResourcePurpose.DOWNLOAD,task.downloadResourceIdentity.takeIf{lockedLocal})},
            builtin={resolveViaServer(request)},canFallback=::canFallbackFromServer)
        return when(chosen){
            is ProviderResult.Builtin->chosen.value
            is ProviderResult.Local->{
                val local=chosen.value
                val url=local.url.toHttpUrlOrNull()?:throw DownloadResolutionException(DownloadFailureKind.INVALID_URL)
                val resource=ResolvedDownloadUrl(local.url,request.choice,resolveAudioExtension(null,url,request.choice),
                    request.song.type,request.song.id,local.identity,localAllowed=local.allowed)
                if(!repository.lockDownloadResolution(task.id,request.generation,resource))throw DownloadResolutionException(DownloadFailureKind.INVALID_SONG)
                resource
            }
        }
    }
    private suspend fun resolveViaServer(request: Request): ResolvedDownloadUrl {
        val task = repository.find(request.taskId) ?: throw CancellationException("下载任务已移除")
        val batchId = task.serverDownloadBatchId ?: run {
            // 旧本地任务首次恢复时重新预检，不使用旧协议或免扣授权。
            val newBatchId = java.util.UUID.randomUUID().toString()
            val prepared = quotaRepository.acquire(newBatchId, listOf(request.song), request.choice, listOf(request.taskId), task.downloadProtocolVersion)
            if (!prepared.allowed) {
                val hard = prepared.reason == DAILY_DOWNLOAD_LIMIT_EXCEEDED
                throw ConfigManager.ApiException(409, if (hard) DAILY_DOWNLOAD_LIMIT_MESSAGE else "下载配额不足",
                    errorKey = prepared.reason ?: "DOWNLOAD_QUOTA_EXCEEDED")
            }
            currentCoroutineContext().ensureActive()
            repository.updateServerBatch(request.taskId, request.generation, newBatchId)
            if (repository.find(request.taskId)?.serverDownloadBatchId != newBatchId) throw CancellationException("下载任务已变化")
            newBatchId
        }
        return urlResolver.resolvePrepared(request.song, batchId, request.taskId, task.downloadProtocolVersion, task.qualityKey).also { resource ->
            if (task.downloadProtocolVersion == 3 && !repository.lockDownloadResolution(task.id, request.generation, resource)) {
                throw DownloadResolutionException(DownloadFailureKind.INVALID_SONG)
            }
        }
    }

    private suspend fun execute(request: Request) {
        val executingUserId = AccountSessionStore.read(context).user.id
        try {
            repository.find(request.taskId)?.takeIf { it.usesStaging }?.let { task ->
                val backend = DownloadStorageRegistry(context).backend(DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson)))
                if (request.exactQuality || task.serverDownloadBatchId == null) {
                    val probe = DownloadDirectoryProbe.run(backend, context)
                    check(probe.usable) { probe.error ?: "下载目录检测失败" }
                } else backend.checkDirectory()
                val existing = task.stagingPath?.let(::File)
                val directory = if (existing != null) DownloadStaging.requireOwnedDirectory(context, task.id, requireNotNull(existing.parentFile))
                    else DownloadStaging.directory(context, task.id)
                check(directory.isDirectory && directory.canWrite() && directory.usableSpace > 0) { "下载临时空间不可用" }
            }
            val lyrics = try {
                lyricResolver.resolve(request.song, SettingsPrefs.isWriteLyricsEnabled(context), SettingsPrefs.getDownloadLyricMode(context))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                Log.w("DownloadQueue", "source=${request.song.type} id=${request.song.id} stage=lyrics status=warning")
                ResolvedDownloadLyrics.NONE
            }
            currentCoroutineContext().ensureActive()
            val resource = resolveByProvider(request)
            // 取链可能晚于用户暂停/取消或新一代重试完成；旧执行不得修改新任务。
            currentCoroutineContext().ensureActive()
            if (!repository.matches(request.taskId, request.generation) ||
                repository.find(request.taskId)?.status != DownloadTaskStatus.PREPARING) return
            repository.withAttempt(request.taskId, request.generation) {
                if (resource.resourceIdentity == null) repository.updateQuality(request.taskId, resource.choice.toPlaybackQualityKey())
            }
            logDownload(
                taskId = request.taskId,
                generation = request.generation,
                eventName = "url_resolve",
                outcome = "resolved",
                source = request.song.type.name,
                fields = mapOf(
                    "requested_quality" to request.choice.toPlaybackQualityKey(),
                    "actual_quality" to resource.choice.toPlaybackQualityKey(),
                    "extension" to resource.extension,
                ),
            )
            val identity = resource.resourceIdentity ?: "${request.song.type}:${request.song.id}:${resource.choice.toPlaybackQualityKey()}"
            // 两个不同请求档位回退为同一真实档位时，共享文件也必须串行核查。
            identityLocks.getOrPut(identity) { Mutex() }.withLock {
                currentCoroutineContext().ensureActive()
                if (!repository.matches(request.taskId, request.generation) ||
                    repository.find(request.taskId)?.status != DownloadTaskStatus.PREPARING) return@withLock
                val missing = confirmedMissing(request.song, resource.choice.toPlaybackQualityKey())
                if (resource.resourceIdentity == null && repository.discardResolvedDuplicate(request.taskId, request.generation, missing)) return@withLock
                val existing = repository.tasks.value.firstOrNull {
                    it.id != request.taskId && it.source == request.song.type && it.songId == request.song.id &&
                        it.qualityKey == resource.choice.toPlaybackQualityKey() && it.status == DownloadTaskStatus.COMPLETED &&
                        missing[it.id] != it
                }
                if (existing != null && resource.resourceIdentity == null) {
                    // Never substitute another task's URI or private staging path. Retain a
                    // resumable record if the resolved duplicate cannot be safely adopted.
                    val current = repository.find(request.taskId) ?: return@withLock
                    val existingPath = existing.targetPath
                    val readableLegacy = existingPath != null && !existing.usesStaging &&
                        DownloadReadAccess.stat(context, existingPath).availability == DownloadArtifactAvailability.AVAILABLE
                    repository.withAttempt(request.taskId, request.generation) {
                        if (repository.find(request.taskId)?.status == DownloadTaskStatus.PREPARING) {
                            if (!current.usesStaging && readableLegacy && existingPath != null && current.workPath == null) {
                                repository.updateTarget(request.taskId, existing.fileName.orEmpty(), existingPath)
                                repository.markCompleted(request.taskId, existingPath, existing.sidecarPaths)
                            } else {
                                repository.requestPause(request.taskId)
                                repository.markPaused(request.taskId, request.generation, "相同音质已有下载记录，请检查文件或访问权限")
                            }
                        }
                    }
                    return@withLock
                }
                val current = repository.find(request.taskId) ?: return@withLock
                val target = current.workPath?.let(::File) ?: if (current.usesStaging) {
                    val directory = DownloadStaging.directory(context, request.taskId)
                    DownloadStorageNames.directChild(directory, "${safeBaseName(request.song)}.${resource.extension}")
                } else reserveTarget(request, resource.extension)
                if (current.usesStaging) {
                    if (!repository.reserveStagingTarget(request.taskId, request.generation, target)) return@withLock
                } else repository.withAttempt(request.taskId, request.generation) {
                    if (repository.find(request.taskId)?.status == DownloadTaskStatus.PREPARING) {
                        repository.updateTarget(request.taskId, target.name, target.absolutePath)
                    }
                }
                download(request, resource, target, lyrics)
            }
        } catch (error: CancellationException) {
            if (repository.find(request.taskId)?.status == DownloadTaskStatus.PAUSING) repository.markPaused(request.taskId, request.generation)
            else repository.withAttempt(request.taskId, request.generation) { repository.markCancelled(request.taskId) }
        } catch (error: Exception) {
            val kind = when (error) {
                is DownloadResolutionException -> error.kind
                is retrofit2.HttpException -> when (error.code()) {
                    401, 403 -> DownloadFailureKind.AUTH
                    404 -> DownloadFailureKind.UNAVAILABLE
                    else -> DownloadFailureKind.NETWORK
                }
                else -> DownloadFailureKind.STORAGE
            }
            val detail = (error as? ConfigManager.ApiException)?.takeIf { it.code == 409 }?.message ?: kind.description
            repository.withAttempt(request.taskId, request.generation) {
                if (error is ConfigManager.ApiException && error.errorKey == DAILY_DOWNLOAD_LIMIT_EXCEEDED) {
                    repository.requestPause(request.taskId)
                    repository.markPaused(request.taskId, request.generation, detail)
                    if (AccountSessionStore.read(context).user.id == executingUserId) {
                        repository.pauseQueuedForDailyLimit(detail) { pending ->
                            !isLocalResourceIdentity(pending.downloadResourceIdentity) &&
                            (pending.serverDownloadBatchId!=null || customRouting.mode(SongInfo(pending.songId,pending.source,pending.title,pending.artist,pending.coverUrl),ResourcePurpose.DOWNLOAD)==ProviderMode.builtin)
                        }
                    }
                } else if (request.exactQuality) { repository.requestPause(request.taskId); repository.markPaused(request.taskId, request.generation, detail) }
                else repository.settleStoppedFailure(request.taskId, request.generation, detail)
            }
            Log.w("DownloadQueue", "source=${request.song.type} id=${request.song.id} quality=${request.choice.toPlaybackQualityKey()} stage=execute errorKind=$kind")
        }
    }

    private fun safeBaseName(song: SongInfo): String {
        val rawBase = when (SettingsPrefs.getFileNamingRule(context)) {
            SettingsPrefs.FileNamingRule.TitleDashArtist -> "${song.name} - ${song.artist}"
            SettingsPrefs.FileNamingRule.ArtistDashTitle -> "${song.artist} - ${song.name}"
        }
        return rawBase.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimEnd('.').take(140).ifBlank { "music" }
    }

    private fun reserveTarget(request: Request, extension: String): File = synchronized(pathLock) {
        val song = request.song
        val base = safeBaseName(song)
        val directory = File(DownloadPathManager.getDownloadPath(context))
        // 歌词按音频 basename 命名，MP3/FLAC 也不能共享同一命名域。
        val occupiedBases = directory.listFiles().orEmpty().filter { it.isFile }
            .mapTo(hashSetOf()) { downloadTargetBasename(it.name) }
        repository.tasks.value.filter { it.id != request.taskId }.forEach { task ->
            task.targetPath?.let(::File)?.takeIf { it.parentFile?.absolutePath == directory.absolutePath }
                ?.let { occupiedBases += downloadTargetBasename(it.name) }
        }
        fun occupied(file: File) = downloadTargetBasename(file.name) in occupiedBases
        var target = File(directory, "$base.$extension")
        if (occupied(target)) {
            val hash = MessageDigest.getInstance("SHA-256").digest(song.id.toByteArray()).take(5).joinToString("") { "%02x".format(it) }
            val suffix = "${song.type.name.lowercase()}-$hash"
            target = File(directory, "$base [$suffix].$extension")
            var index = 2
            while (occupied(target)) target = File(directory, "$base [$suffix-${index++}].$extension")
        }
        // 锁内写入路径保留；旧执行代次不可覆盖恢复/重试后新代次的路径。
        repository.withAttempt(request.taskId, request.generation) {
            if (repository.find(request.taskId)?.status == DownloadTaskStatus.PREPARING) {
                repository.updateTarget(request.taskId, target.name, target.absolutePath)
            }
        }
        target
    }

    private suspend fun download(request: Request, resource: ResolvedDownloadUrl, target: File, lyrics: ResolvedDownloadLyrics) {
        val id = request.taskId
        currentCoroutineContext().ensureActive()
        if (!resource.choice.canDownload(resource.actualSource ?: request.song.type)) {
            throw DownloadResolutionException(DownloadFailureKind.ACCESS)
        }
        var kernelToken = "$id:${request.generation}:0"
        kernelTokens[id] = kernelToken
        try {
            // 取消后仍等待内核最终回调，不能提前释放并发槽位或删除正在处理的文件。
            withContext(NonCancellable) {
                if (!repository.matches(id, request.generation) || repository.find(id)?.status !in setOf(DownloadTaskStatus.PREPARING, DownloadTaskStatus.DOWNLOADING)) {
                    if (repository.find(id)?.status == DownloadTaskStatus.PAUSING) repository.markPaused(id, request.generation)
                    return@withContext
                }
                var currentResource = resource
                for (urlAttempt in 0..1) {
                kernelToken = "$id:${request.generation}:$urlAttempt"
                kernelTokens[id] = kernelToken
                var refreshUrl = false
                val finished = CompletableDeferred<Unit>()
                repository.markDownloading(id)
                val task = repository.find(id)!!
                var stagedResult: FinishedStaging? = null
                val identity = currentResource.resourceIdentity ?: "${task.source}:${task.songId}:${task.qualityKey}"
                val resumeInfo = if (currentResource.localAllowed == null && task.resumeQualityKey == task.qualityKey && task.resumeResourceIdentity == identity) DownloadResumeInfo(task.resumeEtag, task.resumeLastModified, task.resumeTotalBytes ?: -1, task.downloadedBytes, task.resumeFileModified ?: -1) else null
                logDownload(
                    taskId = id,
                    generation = request.generation,
                    eventName = "download_started",
                    source = request.song.type.name,
                    fields = mapOf("quality_key" to currentResource.choice.toPlaybackQualityKey(), "url_attempt" to urlAttempt, "resumed" to (resumeInfo != null)),
                )
                DownloadManager.getInstance(context).startDownload(
                    taskId = kernelToken, url = currentResource.url, fileName = target.name, songInfo = request.song,
                    resolvedLyrics = lyrics, targetDirectory = target.parentFile!!.absolutePath,
                    resumeInfo = resumeInfo,
                    localAllowed = currentResource.localAllowed,
                    downloadSource = currentResource.actualSource ?: request.song.type,
                    callback = object : DownloadManager.DownloadCallback {
                        override fun beginProcessing(originalFile: File, effectiveFile: File): Boolean {
                            repository.withAttempt(id, request.generation) {
                                if (repository.find(id)?.status == DownloadTaskStatus.DOWNLOADING) {
                                    repository.markProcessing(id, originalFile.absolutePath, effectiveFile.absolutePath)
                                }
                            }
                            val updated = repository.find(id)
                            return repository.matches(id, request.generation) &&
                                updated?.status == DownloadTaskStatus.PROCESSING &&
                                (!task.usesStaging || updated.stagingPath == effectiveFile.absolutePath)
                        }
                        override fun onExtensionCorrected(expectedExt: String, sniffedExt: String, fileBytes: Long) {
                            logDownload(
                                taskId = id,
                                generation = request.generation,
                                eventName = "download_extension_corrected",
                                outcome = "corrected",
                                source = request.song.type.name,
                                fields = mapOf(
                                    "expected_ext" to expectedExt,
                                    "sniffed_ext" to sniffedExt,
                                    "file_bytes" to fileBytes,
                                ),
                            )
                        }
                        override fun onCheckpoint(etag: String?, modified: String?, total: Long, fileModified: Long) {
                            if (currentResource.localAllowed == null) repository.saveResume(id, request.generation, etag, modified, total, identity, fileModified)
                        }
                        override fun onPaused(downloadedBytes: Long) {
                            repository.markPaused(id, request.generation)
                            progressSampleMarks.remove(id)
                            logDownload(
                                taskId = id,
                                generation = request.generation,
                                eventName = "download_paused",
                                outcome = "paused",
                                source = request.song.type.name,
                                fields = mapOf("downloaded_bytes" to downloadedBytes),
                            )
                            finished.complete(Unit)
                        }
                        override fun onProgress(progress: Int, downloadedSize: Long, totalSize: Long) {
                            repository.withAttempt(id, request.generation) { repository.updateProgress(id, progress, downloadedSize, totalSize) }
                            val now = android.os.SystemClock.elapsedRealtime()
                            val prev = progressSampleMarks[id]
                            if (prev == null || (progress - prev.first) >= 10 || (now - prev.second) >= 10_000L) {
                                progressSampleMarks[id] = progress to now
                                logDownload(
                                    taskId = id,
                                    generation = request.generation,
                                    eventName = "download_progress",
                                    source = request.song.type.name,
                                    fields = mapOf("progress" to progress, "downloaded_bytes" to downloadedSize, "total_bytes" to totalSize),
                                )
                            }
                        }
                        override fun onProcessing(file: File) = Unit
                        override fun onProducedFiles(file: File, sidecarPaths: List<String>) = repository.withAttempt(id, request.generation) {
                            if (!task.usesStaging) repository.recordProducedFiles(id, file.absolutePath, sidecarPaths)
                        }
                        override fun onSuccess(file: File, lyricResult: LyricSidecarWriteResult, metadataResult: MetadataWriteResult) {
                            if (task.usesStaging) {
                                stagedResult = FinishedStaging(file, lyricResult, metadataResult)
                                finished.complete(Unit)
                                return
                            }
                            lyrics.originalWordAsset?.let { asset ->
                                runCatching {
                                    val song = request.song.copy(id = file.absolutePath, type = SongType.LOCAL)
                                    cn.partialy.pm.utils.LocalMediaIndexDbStore(context)
                                        .upsertWordLyric(song, asset.text, "download_${asset.extension}")
                                }.onFailure { Log.w("DownloadQueue", "word lyric index failed", it) }
                            }
                            repository.withAttempt(id, request.generation) {
                                repository.markCompleted(id, file.absolutePath, lyricResult.savedPaths)
                                repository.updateMetadata(id, metadataResult)
                            }
                            progressSampleMarks.remove(id)
                            logDownload(
                                taskId = id,
                                generation = request.generation,
                                eventName = "download_completed",
                                outcome = "completed",
                                source = request.song.type.name,
                                fields = mapOf("sidecar_count" to lyricResult.savedPaths.size),
                            )
                            finished.complete(Unit)
                        }
                        override fun onCancelled() {
                            repository.withAttempt(id, request.generation) { repository.markCancelled(id) }
                            progressSampleMarks.remove(id)
                            logDownload(
                                taskId = id,
                                generation = request.generation,
                                eventName = "download_cancelled",
                                outcome = "cancelled",
                                source = request.song.type.name,
                            )
                            finished.complete(Unit)
                        }
                        override fun onFailure(e: Exception) {
                            val kernelError = e as? DownloadKernelException
                            refreshUrl = urlAttempt == 0 && (
                                kernelError?.httpCode in setOf(401, 403, 404) ||
                                    kernelError?.errorCode in setOf(
                                        DownloadErrorCode.NON_AUDIO_CONTENT_TYPE,
                                        DownloadErrorCode.NON_AUDIO_PAYLOAD,
                                    ) ||
                                    listOf("HTTP 401", "HTTP 403", "HTTP 404").any { e.message?.contains(it) == true }
                                )
                            if (!refreshUrl && !(task.usesStaging && repository.find(id)?.status == DownloadTaskStatus.PROCESSING)) repository.settleStoppedFailure(id, request.generation, DownloadFailureKind.STORAGE.description)
                            progressSampleMarks.remove(id)
                            logDownload(
                                taskId = id,
                                generation = request.generation,
                                eventName = "download_failed",
                                level = LogLevel.ERROR,
                                outcome = "failed",
                                source = request.song.type.name,
                                fields = mapOf("refresh_url" to refreshUrl) + (kernelError?.diagnostics ?: emptyMap()),
                                errorCode = kernelError?.errorCode?.name,
                                error = e,
                            )
                            finished.complete(Unit)
                        }
                    },
                )
                finished.await()
                val staged = stagedResult
                if (staged != null) {
                    // Still occupying the original worker: do not enqueue and wait for another slot.
                    val directory = DownloadStaging.requireOwnedDirectory(context, id, requireNotNull(staged.audio.parentFile))
                    val word = lyrics.originalWordAsset
                    try {
                        val manifest = DownloadStagingManifest.capture(directory, staged.audio, staged.lyrics.savedPaths.map(::File))
                            .copy(wordLyricText = word?.text, wordLyricExtension = word?.extension)
                        if (repository.beginSaving(id, request.generation, manifest, staged.metadata)) {
                            saveExecutor.execute(id, request.generation)
                        }
                    } catch (error: CancellationException) { throw error }
                    catch (error: Exception) {
                        repository.markStagingRecoveryNeeded(id, request.generation)
                        Log.w("DownloadQueue", "local staging verification deferred task=$id", error)
                    }
                    break
                }
                if (!refreshUrl) {
                    if (task.usesStaging && repository.find(id)?.status == DownloadTaskStatus.PROCESSING) repository.markStagingRecoveryNeeded(id, request.generation)
                    break
                }
                if (repository.find(id)?.status != DownloadTaskStatus.DOWNLOADING) {
                    if (repository.find(id)?.status == DownloadTaskStatus.PAUSING) repository.markPaused(id, request.generation)
                    break
                }
                currentResource = resolveByProvider(request)
                }
            }
        } finally {
            kernelTokens.remove(id, kernelToken)
        }
    }
}
