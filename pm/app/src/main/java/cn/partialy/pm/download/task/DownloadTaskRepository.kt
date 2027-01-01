package cn.partialy.pm.download.task

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.download.MetadataWriteResult
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.AudioFileTransaction
import cn.partialy.pm.download.storage.*
import cn.partialy.pm.utils.DownloadPathManager
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.miguPlaybackFields
import cn.partialy.pm.network.qq.qqPlaybackFields
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class DownloadTaskRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val helper = DownloadTaskDbOpenHelper(context).apply { setWriteAheadLoggingEnabled(true) }
    internal val saveJournal = SqliteDownloadSaveJournal(helper)
    internal val repairJournal = UriRepairJournal(helper)
    internal fun uncommittedDownloadArtifacts() = saveJournal.uncommittedEntries()
    internal fun retiredSaveArtifacts(task: DownloadTask) = saveJournal.uncommittedEntries().filter { it.taskId == task.id && it.generation != task.attemptGeneration }
    private val databaseDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + databaseDispatcher)
    private val stateLock = Any()
    private val removingIds = ConcurrentHashMap.newKeySet<String>()
    private val removedIds = ConcurrentHashMap.newKeySet<String>()
    private val taskOrder = Comparator<DownloadTask> { a, b ->
        when {
            !a.status.isTerminal && !b.status.isTerminal -> compareValuesBy(a, b, { it.createdAt }, { it.id })
            a.status.isTerminal && b.status.isTerminal -> compareValuesBy(b, a, { it.completedAt ?: it.updatedAt }, { it.id })
            a.status.isTerminal -> 1
            else -> -1
        }
    }
    private val taskSnapshot = MutableStateFlow<List<DownloadTask>>(emptyList())
    private val publishedTasks = taskSnapshot.asStateFlow()
    @Volatile internal var hasTaskSnapshot = false
        private set
    private val initialization = scope.async {
        taskSnapshot.value = loadInitialTasks()
        hasTaskSnapshot = true
    }
    private val _tasks: MutableStateFlow<List<DownloadTask>>
        get() {
            ensureTaskSnapshot()
            return taskSnapshot
        }
    val tasks: StateFlow<List<DownloadTask>>
        get() {
            ensureTaskSnapshot()
            return publishedTasks
        }

    private fun ensureTaskSnapshot() {
        // Synchronous queue callers must not mutate a partially restored task list.
        if (!hasTaskSnapshot) runBlocking { awaitTaskSnapshot() }
    }

    internal suspend fun awaitTaskSnapshot() = initialization.await()

    internal fun currentTaskSnapshot(): List<DownloadTask>? =
        if (hasTaskSnapshot) publishedTasks.value else null

    internal fun observeTaskSnapshot() = flow {
        awaitTaskSnapshot()
        emitAll(publishedTasks)
    }

    internal suspend fun readCompletedPreview(limit: Int, after: DownloadTask?): List<DownloadTask> =
        withContext(Dispatchers.IO) {
            if (after == null && hasTaskSnapshot) {
                return@withContext taskSnapshot.value.asSequence().filter { it.status.isTerminal }.take(limit).toList()
            }
            val time = after?.let { (it.completedAt ?: it.updatedAt).toString() }
            val condition = if (after == null) DOWNLOAD_HISTORY_WHERE else
                "$DOWNLOAD_HISTORY_WHERE AND ($DOWNLOAD_HISTORY_TIME, id) < (CAST(? AS INTEGER), ?)"
            val args = if (after == null) null else arrayOf(requireNotNull(time), after.id)
            helper.readableDatabase.query(
                "download_tasks", null, condition, args, null, null, DOWNLOAD_HISTORY_ORDER, limit.toString(),
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.toDownloadTask()) }
            }
        }

    internal var stopExecution: (String) -> Unit = {}
    internal var awaitExecution: suspend (String) -> Unit = {}
    internal var cleanupCancelledStaging: suspend (String, Long) -> Unit = { _, _ -> }

    fun find(taskId: String): DownloadTask? = tasks.value.firstOrNull { it.id == taskId }

    internal fun updateLocalMetadata(
        expected: List<DownloadTask>, title: String, artist: String, album: String,
    ): Boolean = synchronized(stateLock) {
        if (expected.isEmpty()) return@synchronized false
        val changed = expected.map { previous ->
            val current = find(previous.id)?.takeIf {
                it.status == DownloadTaskStatus.COMPLETED && it.attemptGeneration == previous.attemptGeneration &&
                    it.finalReference == previous.finalReference && it.id !in removingIds && it.id !in removedIds
            } ?: return@synchronized false
            val localMetadata = JSONObject().apply {
                put("generation", current.attemptGeneration)
                put("reference", requireNotNull(current.finalReference))
                put("title", title)
                put("artist", artist)
                put("album", album)
            }.toString()
            current.copy(localMetadataJson = localMetadata, rowRevision = current.rowRevision + 1)
        }
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            changed.forEach(::writeRowLocked)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed.forEach(::publish)
        true
    }

    fun canEnqueue(song: SongInfo, qualityKey: String, confirmedMissing: Map<String, DownloadTask> = emptyMap()): Boolean = synchronized(stateLock) {
        _tasks.value.none {
            it.source == song.type && it.songId == song.id && it.qualityKey == qualityKey &&
                (it.status.isActive || (it.status == DownloadTaskStatus.COMPLETED && confirmedMissing[it.id] != it))
        }
    }

    /** 原子发布排队任务，避免重复点击创建双份。 */
    fun enqueueTask(song: SongInfo, qualityKey: String, taskId: String? = null, serverBatchId: String? = null, destination: DownloadDestination? = null, confirmedMissing: Map<String, DownloadTask> = emptyMap(), downloadProtocolVersion: Int = 2): DownloadTask? = synchronized(stateLock) {
        if (!canEnqueue(song, qualityKey, confirmedMissing)) return@synchronized null
        createTask(song, qualityKey, taskId, serverBatchId, destination, downloadProtocolVersion)
    }

    private fun createTask(song: SongInfo, qualityKey: String, taskId: String?, serverBatchId: String?, destination: DownloadDestination?, downloadProtocolVersion: Int): DownloadTask {
        val now = System.currentTimeMillis()
        val task = DownloadTask(
            id = taskId ?: UUID.randomUUID().toString(),
            songId = song.id,
            source = song.type,
            title = song.name,
            artist = song.artist,
            album = song.album,
            coverUrl = song.coverUrl,
            qualityKey = qualityKey,
            fileName = null,
            targetPath = null,
            sidecarPaths = emptyList(),
            status = DownloadTaskStatus.QUEUED,
            progress = 0,
            downloadedBytes = 0L,
            totalBytes = 0L,
            errorMessage = null,
            createdAt = now,
            updatedAt = now,
            completedAt = null,
            musicServiceExtra = when (song.type) {
                SongType.KGL -> song.musicServiceExtra?.kglPlaybackFields()
                SongType.QQ -> song.musicServiceExtra?.qqPlaybackFields()
                SongType.MIGU -> song.musicServiceExtra?.miguPlaybackFields()
                else -> null
            },
            durationMs = song.durationMs?.takeIf { it > 0 }
                ?: song.duration?.takeIf { it > 0 }?.toLong()?.times(1000L),
            serverDownloadBatchId = serverBatchId,
            downloadProtocolVersion = downloadProtocolVersion,
            destinationSnapshotJson = destination?.encode(),
        )
        // 入队前先落盘，再发布状态。
        writeRowLocked(task)
        publish(task)
        return task
    }

    fun claim(taskId: String, generation: Long = find(taskId)?.attemptGeneration ?: -1): Boolean = synchronized(stateLock) {
        if (find(taskId)?.attemptGeneration != generation || find(taskId)?.status != DownloadTaskStatus.QUEUED || taskId in removingIds || taskId in removedIds) return@synchronized false
        update(taskId) { it.copy(status = DownloadTaskStatus.PREPARING) }
        true
    }

    fun withAttempt(taskId: String, generation: Long, block: () -> Unit) = synchronized(stateLock) {
        if (matches(taskId, generation)) block()
    }

    fun matches(taskId: String, generation: Long): Boolean = synchronized(stateLock) {
        cn.partialy.pm.download.DownloadResumePolicy.acceptsGeneration(generation, find(taskId)?.attemptGeneration ?: -1, taskId in removingIds || taskId in removedIds)
    }

    fun requeue(taskId: String, confirmedMissing: DownloadTask? = null): DownloadTask? = synchronized(stateLock) {
        val task = find(taskId) ?: return@synchronized null
        if (taskId in removingIds || taskId in removedIds || !cn.partialy.pm.download.DownloadResumePolicy.canRequeue(task.status.name, task.status == DownloadTaskStatus.COMPLETED && task == confirmedMissing)) return@synchronized null
        // Saving work is retried by the separate save queue. Do not re-fetch a complete local file.
        if (task.usesStaging && (task.stagingManifestJson != null || task.finalRefJson != null ||
                (task.status == DownloadTaskStatus.CANCELLED && task.stagingPath != null))) return@synchronized null
        val restartFromZero = task.status == DownloadTaskStatus.COMPLETED || task.status == DownloadTaskStatus.CANCELLED
        val changed = task.copy(
            status = DownloadTaskStatus.QUEUED,
            attemptGeneration = task.attemptGeneration + 1,
            errorMessage = null,
            pauseReason = null,
            completedAt = null,
            progress = if (restartFromZero) 0 else task.progress,
            downloadedBytes = if (restartFromZero) 0 else task.downloadedBytes,
            totalBytes = if (restartFromZero) 0 else task.totalBytes,
            resumeEtag = if (restartFromZero) null else task.resumeEtag,
            resumeLastModified = if (restartFromZero) null else task.resumeLastModified,
            resumeTotalBytes = if (restartFromZero) null else task.resumeTotalBytes,
            resumeQualityKey = if (restartFromZero) null else task.resumeQualityKey,
            resumeResourceIdentity = if (restartFromZero) null else task.resumeResourceIdentity,
            resumeFileModified = if (restartFromZero) null else task.resumeFileModified,
            metadataStatus = if (restartFromZero) MetadataWriteStatus.UNKNOWN else task.metadataStatus,
            metadataWarning = if (restartFromZero) null else task.metadataWarning,
            updatedAt = System.currentTimeMillis(),
        )
        val committed = changed.copy(rowRevision = task.rowRevision + 1)
        writeRowLocked(committed)
        publish(committed)
        committed
    }

    /** 内核已经停止时，按最后接受的用户意图收敛；取消优先于暂停。 */
    fun settleStoppedFailure(taskId: String, generation: Long, message: String?) = synchronized(stateLock) {
        if (!matches(taskId, generation)) return@synchronized
        when (cn.partialy.pm.download.DownloadResumePolicy.stoppedFailureStatus(find(taskId)?.status?.name)) {
            "PAUSED" -> markPaused(taskId, generation, message)
            "CANCELLED" -> Unit
            else -> markFailed(taskId, message)
        }
    }

    /** 仅移除尚未取得文件所有权的重复占位行，不触碰已有任务/文件及暂停意图。 */
    fun discardResolvedDuplicate(taskId: String, generation: Long, confirmedMissing: Map<String, DownloadTask> = emptyMap()): Boolean = synchronized(stateLock) {
        val current = find(taskId) ?: return@synchronized false
        if (!matches(taskId, generation) || current.workPath != null || !current.status.hasUnfinishedIntent) return@synchronized false
        val duplicate = _tasks.value.any { other ->
            other.id != current.id && other.source == current.source && other.songId == current.songId && other.qualityKey == current.qualityKey &&
                (other.status.hasUnfinishedIntent || (other.status == DownloadTaskStatus.COMPLETED && confirmedMissing[other.id] != other)) && cn.partialy.pm.download.DownloadResumePolicy.resolvedDuplicateWins(false, other.workPath != null || other.finalRefJson != null, current.createdAt, current.id, other.createdAt, other.id)
        }
        if (!duplicate) return@synchronized false
        removedIds += taskId
        _tasks.value = _tasks.value.filterNot { it.id == taskId }
        scope.launch { helper.writableDatabase.delete("download_tasks", "id=?", arrayOf(taskId)) }
        true
    }

    fun setPauseReason(taskId: String, reason: String) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return
            if (taskId in removingIds || taskId in removedIds) return
            val changed = task.copy(pauseReason = reason, errorMessage = reason)
            publish(changed)
            persist(changed)
        }
    }

    /** 限额只暂停尚未取链的任务，已开始传输或本地保存不受影响。 */
    fun pauseQueuedForDailyLimit(reason: String, serverOnly:(DownloadTask)->Boolean={true}) = synchronized(stateLock) {
        _tasks.value.filter { it.status == DownloadTaskStatus.QUEUED && serverOnly(it) }.forEach { task ->
            update(task.id, task.attemptGeneration) {
                it.copy(status = DownloadTaskStatus.PAUSED, pauseReason = reason)
            }
        }
    }

    fun requestPause(taskId: String): Boolean = synchronized(stateLock) {
        val task = find(taskId) ?: return@synchronized false
        if (!task.status.canPause) return@synchronized false
        update(taskId) { it.copy(status = if (it.status == DownloadTaskStatus.QUEUED) DownloadTaskStatus.PAUSED else DownloadTaskStatus.PAUSING) }
        true
    }

    fun markPaused(taskId: String, generation: Long, reason: String? = null) {
        update(taskId, generation) { it.copy(status = DownloadTaskStatus.PAUSED, downloadedBytes = it.workPath?.let { path -> File(path + ".part").length() } ?: 0L, pauseReason = reason) }
    }

    fun saveResume(taskId: String, generation: Long, etag: String?, modified: String?, total: Long, identity: String, fileModified: Long) {
        update(taskId, generation) { it.copy(resumeEtag = etag, resumeLastModified = modified, resumeTotalBytes = total, resumeQualityKey = it.qualityKey, resumeResourceIdentity = identity, resumeFileModified = fileModified, downloadedBytes = it.workPath?.let { path -> File(path + ".part").length() } ?: it.downloadedBytes) }
    }

    fun updateServerBatch(taskId: String, generation: Long, batchId: String) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return
            if (!matches(taskId, generation) || task.status != DownloadTaskStatus.PREPARING) return
            commitDurableLocked(task, task.copy(serverDownloadBatchId = batchId))
        }
    }

    fun lockDownloadResolution(taskId: String, generation: Long, resource: cn.partialy.pm.download.ResolvedDownloadUrl): Boolean = synchronized(stateLock) {
        val task = find(taskId) ?: return@synchronized false
        if (!matches(taskId, generation) || task.status !in setOf(DownloadTaskStatus.PREPARING, DownloadTaskStatus.DOWNLOADING)) return@synchronized false
        val identity = resource.resourceIdentity ?: return@synchronized false
        if (task.downloadResourceIdentity != null && task.downloadResourceIdentity != identity) return@synchronized false
        val first = task.downloadResourceIdentity == null
        commitDurableLocked(task, task.copy(
            actualDownloadSource = resource.actualSource,
            actualDownloadSongId = resource.actualSongId,
            actualDownloadQualityKey = resource.choice.toPlaybackQualityKey(),
            downloadResourceIdentity = identity,
            serverDownloadBatchId = if(resource.localAllowed!=null)null else task.serverDownloadBatchId,
            downloadDowngraded = resource.downgraded,
            resumeEtag = if (first || resource.localAllowed != null) null else task.resumeEtag,
            resumeLastModified = if (first || resource.localAllowed != null) null else task.resumeLastModified,
            resumeTotalBytes = if (first || resource.localAllowed != null) null else task.resumeTotalBytes,
            resumeQualityKey = if (first || resource.localAllowed != null) null else task.resumeQualityKey,
            resumeResourceIdentity = if (first || resource.localAllowed != null) null else task.resumeResourceIdentity,
            resumeFileModified = if (first || resource.localAllowed != null) null else task.resumeFileModified,
        ))
        true
    }

    fun updateQuality(taskId: String, qualityKey: String) {
        update(taskId) { it.copy(qualityKey = qualityKey) }
    }

    fun updateTarget(taskId: String, fileName: String, targetPath: String) {
        update(taskId) { it.copy(fileName = fileName, targetPath = targetPath) }
    }

    /** 内核结束前补记真实产物；仅更新路径，不允许取消任务恢复为成功。 */
    fun recordProducedFiles(taskId: String, targetPath: String, sidecarPaths: List<String>) {
        synchronized(stateLock) {
            if (taskId in removedIds) return
            val current = find(taskId) ?: return
            val changed = current.copy(targetPath = targetPath, sidecarPaths = sidecarPaths.distinct(), updatedAt = System.currentTimeMillis())
            _tasks.value = _tasks.value.map { if (it.id == taskId) changed else it }
            persist(changed)
        }
    }

    fun markDownloading(taskId: String) {
        update(taskId) { it.copy(status = DownloadTaskStatus.DOWNLOADING, errorMessage = null) }
    }

    fun updateProgress(taskId: String, progress: Int, downloadedBytes: Long, totalBytes: Long) {
        update(taskId) {
            it.copy(
                status = DownloadTaskStatus.DOWNLOADING,
                progress = progress.coerceIn(0, 100),
                downloadedBytes = downloadedBytes.coerceAtLeast(0L),
                totalBytes = totalBytes.coerceAtLeast(0L),
            )
        }
    }

    fun markProcessing(taskId: String, targetPath: String, correctedTargetPath: String? = null) {
        val effectiveTarget = correctedTargetPath?.takeIf { it.isNotBlank() } ?: targetPath
        synchronized(stateLock) {
            val task = find(taskId) ?: return
            if (task.usesStaging) {
                if (taskId in removingIds || taskId in removedIds ||
                    task.status != DownloadTaskStatus.DOWNLOADING || task.stagingPath != targetPath) return
                val nextTarget = resolveValidatedExtensionCorrection(taskId, targetPath, effectiveTarget, usesStaging = true)
                    ?: return
                // Record the completed-transfer boundary (and any verified extension correction) atomically.
                commitDurableLocked(task, task.copy(
                    status = DownloadTaskStatus.PROCESSING,
                    stagingPath = nextTarget.absolutePath,
                    fileName = nextTarget.name,
                    progress = 100,
                    metadataStatus = MetadataWriteStatus.PENDING,
                ))
                return
            }
        }
        val legacyNext = resolveValidatedExtensionCorrection(taskId, targetPath, effectiveTarget, usesStaging = false)
            ?: File(targetPath)
        update(taskId) {
            it.copy(
                status = DownloadTaskStatus.PROCESSING,
                targetPath = if (it.usesStaging) it.targetPath else legacyNext.absolutePath,
                stagingPath = if (it.usesStaging) legacyNext.absolutePath else it.stagingPath,
                fileName = if (it.usesStaging) it.fileName else legacyNext.name,
                progress = 100,
            )
        }
    }

    private fun resolveValidatedExtensionCorrection(
        taskId: String,
        originalPath: String,
        effectivePath: String,
        usesStaging: Boolean,
    ): File? {
        val original = File(originalPath)
        val effective = File(effectivePath)
        if (effective.absolutePath == original.absolutePath) return original
        return runCatching {
            val parent = requireNotNull(original.parentFile)
            val validated = if (usesStaging) {
                val ownedDir = DownloadStaging.requireOwnedDirectory(context, taskId, parent)
                DownloadStorageNames.directChild(ownedDir, effective.name)
            } else {
                DownloadStorageNames.directChild(parent, effective.name)
            }
            require(validated.absolutePath == effective.absolutePath)
            require(validated.nameWithoutExtension == original.nameWithoutExtension)
            require(validated.extension.lowercase() in cn.partialy.pm.download.AudioContainerSniffer.CORRECTABLE_AUDIO_EXTENSIONS)
            validated
        }.getOrNull()
    }

    fun markCompleted(taskId: String, targetPath: String, sidecarPaths: List<String>) {
        val now = System.currentTimeMillis()
        update(taskId) {
            it.copy(
                status = DownloadTaskStatus.COMPLETED,
                progress = 100,
                downloadedBytes = File(targetPath).length().coerceAtLeast(it.downloadedBytes),
                totalBytes = File(targetPath).length().coerceAtLeast(it.totalBytes),
                targetPath = targetPath,
                sidecarPaths = sidecarPaths.distinct(),
                errorMessage = null,
                completedAt = now,
            )
        }
    }

    /** 元数据状态独立于主下载状态，允许在 COMPLETED 之后更新。 */
    fun updateMetadata(taskId: String, result: MetadataWriteResult) {
        synchronized(stateLock) {
            if (taskId in removingIds || taskId in removedIds) return
            val task = find(taskId) ?: return
            val changed = task.copy(
                metadataStatus = result.status,
                metadataWarning = result.warning?.take(500),
                updatedAt = System.currentTimeMillis(),
            )
            _tasks.value = (_tasks.value.filterNot { it.id == taskId } + changed)
                .sortedWith(taskOrder)
            persist(changed)
        }
    }

    /** 历史失败任务的音频已存在，修复后无需重新下载。 */
    fun recoverAsCompleted(taskId: String, targetPath: String, sidecarPaths: List<String>) {
        synchronized(stateLock) {
            if (taskId in removedIds || taskId in removingIds) return
            val current = find(taskId) ?: return
            if (current.status != DownloadTaskStatus.FAILED || !File(targetPath).isFile) return
            val changed = current.copy(
                status = DownloadTaskStatus.COMPLETED,
                targetPath = targetPath,
                sidecarPaths = sidecarPaths,
                progress = 100,
                errorMessage = null,
                completedAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
            )
            _tasks.value = (_tasks.value.filterNot { it.id == taskId } + changed)
                .sortedWith(taskOrder)
            persist(changed)
        }
    }

    fun markFailed(taskId: String, errorMessage: String?) {
        update(taskId) {
            if (it.status == DownloadTaskStatus.CANCELLED) it else it.copy(
                status = DownloadTaskStatus.FAILED,
                errorMessage = errorMessage?.take(500),
            )
        }
    }

    fun markCancelled(taskId: String) {
        update(taskId) {
            it.copy(status = DownloadTaskStatus.CANCELLED, errorMessage = null)
        }
    }

    fun cancelTask(taskId: String) {
        val current = find(taskId) ?: return
        if (!current.status.isActive || current.status == DownloadTaskStatus.PROCESSING) return
        if (current.usesStaging) {
            scope.launch {
                val cancelled = synchronized(stateLock) {
                    val latest = find(taskId) ?: return@synchronized null
                    if (!matches(taskId, current.attemptGeneration) || !latest.status.isActive || latest.status == DownloadTaskStatus.PROCESSING) return@synchronized null
                    commitDurableLocked(latest, latest.copy(status = DownloadTaskStatus.CANCELLED, errorMessage = null))
                } ?: return@launch
                stopExecution(taskId)
                awaitExecution(taskId)
                cleanupCancelledStaging(taskId, cancelled.attemptGeneration)
            }
            return
        }
        markCancelled(taskId)
        stopExecution(taskId)
        scope.launch {
            awaitExecution(taskId)
            current.targetPath?.let { path ->
                cn.partialy.pm.download.DownloadFileLocks.withFile(File(path)) {
                    if (find(taskId)?.status != DownloadTaskStatus.CANCELLED || find(taskId)?.attemptGeneration != current.attemptGeneration) return@withFile
                    listOf(File(path + ".part"), File(path + ".stage." + File(path).extension)).forEach { temporary ->
                        if (temporary.canonicalPath == temporary.absolutePath && temporary.isFile) temporary.delete()
                    }
                }
            }
        }
    }

    suspend fun removeTasks(
        ids: Set<String>,
        deleteFiles: Boolean,
        isFileInUse: (String) -> Boolean = { false },
    ): DownloadTaskRemovalResult = withContext(NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
        val staged = tasks.value.filter { it.id in ids && it.usesStaging }.map { it.id }.toSet()
        val first = removeStagedTasks(staged, deleteFiles, isFileInUse)
        val second = removeLegacyTasks(ids - staged, deleteFiles, isFileInUse)
        DownloadTaskRemovalResult(first.removedCount + second.removedCount,
            (first.failedPaths + second.failedPaths).distinct(),
            first.deletedFileCount + second.deletedFileCount, first.sharedFileCount + second.sharedFileCount,
            first.skippedInUseCount + second.skippedInUseCount, first.failedCount + second.failedCount)
    }

    private suspend fun removeStagedTasks(
        ids: Set<String>, deleteFiles: Boolean, isFileInUse: (String) -> Boolean,
    ): DownloadTaskRemovalResult {
        var removed = 0
        var deleted = 0
        var shared = 0
        var inUse = 0
        var failures = 0
        val failedPaths = mutableListOf<String>()
        for (id in ids) {
            val initial = find(id) ?: continue
            // Active work must be stopped by the cancel flow, never hidden by history removal.
            if (!initial.status.isTerminal) {
                failures++
                failedPaths += initial.finalReference ?: initial.fileName ?: id
                continue
            }
            awaitExecution(id)
            if (initial.status == DownloadTaskStatus.FAILED && initial.stagingPath != null) {
                // Explicit history removal also discards private work, but never public artifacts
                // without the same cancellation journal and ownership checks.
                synchronized(stateLock) {
                    val latest = find(id)
                    if (latest == initial && id !in removingIds && id !in removedIds) {
                        commitDurableLocked(latest, latest.copy(status = DownloadTaskStatus.CANCELLED))
                    }
                }
            }
            if (find(id)?.let { it.status == DownloadTaskStatus.CANCELLED && it.stagingPath != null } == true) {
                cleanupCancelledStaging(id, initial.attemptGeneration)
            }
            val task = synchronized(stateLock) {
                val current = find(id) ?: return@synchronized null
                if (!current.status.isTerminal || id in removingIds || id in removedIds) return@synchronized null
                removingIds += id
                current
            } ?: continue
            val reference = task.finalReference
            val refs = listOfNotNull(reference) + task.finalSidecars.map { it.reference }
            var lease: java.io.Closeable? = null
            try {
                check(task.stagingPath == null && task.stagingManifestJson == null && task.targetPath == null) {
                    "仍有待清理的下载文件"
                }
                val retired = retiredSaveArtifacts(task)
                check(retired.isEmpty()) { "原保存目录仍有待处理文件" }
                check(refs.none { UriRepairJournal.hasUnresolved(context, it) }) { "文件存在未恢复的修复事务" }
                val entries = saveJournal.entries(id, task.attemptGeneration)
                check(entries.all { it.state in setOf(DownloadPublishState.CLEANED, DownloadPublishState.DELETING,
                    DownloadPublishState.DELETED, DownloadPublishState.DISCARDED) }) { "保存事务尚未完成清理" }
                if (!deleteFiles) {
                    // A deletion already in flight cannot be hidden by removing its history.
                    check(entries.none { it.state == DownloadPublishState.DELETING }) { "仍有未确认的删除事务" }
                } else if (reference != null) {
                    lease = DownloadReferenceLeases.exclusive(context, refs)
                    if (lease == null || refs.any(isFileInUse)) {
                        inUse++
                        continue
                    }
                    fun sharedWithOther(ref: String): Boolean {
                        val keys = DownloadReferenceLeases.keys(context, ref)
                        return tasks.value.any { other ->
                            other.id != id && (listOfNotNull(other.finalReference) +
                                (if (other.usesStaging) other.finalSidecars.map { it.reference } else other.sidecarPaths))
                                .any { keys.any { key -> key in DownloadReferenceLeases.keys(context, it) } }
                        }
                    }
                    val destination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
                    val backend = DownloadStorageRegistry(context).backend(destination)
                    val artifacts = listOf(requireNotNull(task.finalArtifact)) + task.finalSidecars
                    check(artifacts.size == entries.count { it.state != DownloadPublishState.DISCARDED })
                    val planned = artifacts.map { artifact ->
                        entries.single { it.ref == artifact && it.destination == destination &&
                            it.state != DownloadPublishState.DISCARDED }
                    }
                    val sharedAudio = sharedWithOther(reference)
                    if (sharedAudio) shared++
                    else {
                        // Preflight every owned artifact before deleting anything; later failures retain the record.
                        val owned = planned.filterNot { sharedWithOther(requireNotNull(it.ref).reference) }
                        for (entry in owned) {
                            if (entry.state == DownloadPublishState.DELETED) continue
                            val ref = requireNotNull(entry.ref)
                            val stat = backend.stat(ref)
                            if (stat.availability != DownloadArtifactAvailability.MISSING) {
                                check(stat.availability == DownloadArtifactAvailability.AVAILABLE &&
                                    stat.displayName == entry.expectedName) { "无法确认文件状态或名称" }
                                check(DownloadArtifactDigest.read(backend.openInput(ref)) ==
                                    DownloadArtifactDigest.Value(entry.expectedSize, entry.sha256)) { "文件内容已变化，已保留" }
                            }
                        }
                        // Audio last: partial sidecar deletion still leaves the playable file.
                        for (entry in owned.sortedBy { it.artifactId == "audio" }) {
                            if (entry.state == DownloadPublishState.DELETED) continue
                            val ref = requireNotNull(entry.ref)
                            check(!isFileInUse(ref.reference) && !sharedWithOther(ref.reference))
                            val stat = backend.stat(ref)
                            val deleting = if (entry.state == DownloadPublishState.CLEANED) {
                                entry.copy(state = DownloadPublishState.DELETING).also { saveJournal.transition(entry, it) }
                            } else entry
                            if (stat.availability != DownloadArtifactAvailability.MISSING) {
                                check(stat.availability == DownloadArtifactAvailability.AVAILABLE && stat.displayName == entry.expectedName)
                                check(DownloadArtifactDigest.read(backend.openInput(ref)) ==
                                    DownloadArtifactDigest.Value(entry.expectedSize, entry.sha256))
                                check(backend.delete(ref)) { "文件删除失败" }
                                if (entry.artifactId == "audio") deleted++
                            }
                            saveJournal.transition(deleting, deleting.copy(state = DownloadPublishState.DELETED))
                            if (entry.artifactId == "audio") {
                                runCatching { LocalMediaIndexDbStore(context).removeWordLyric(
                                    SongInfo(ref.reference, SongType.LOCAL, task.title, task.artist, "")) }
                            }
                        }
                    }
                }
                synchronized(stateLock) {
                    check(find(id)?.attemptGeneration == task.attemptGeneration)
                    check(helper.writableDatabase.delete("download_tasks", "id=?", arrayOf(id)) == 1)
                    removedIds += id
                    _tasks.value = _tasks.value.filterNot { it.id == id }
                    removed++
                }
            } catch (error: Exception) {
                failures++
                failedPaths += reference ?: task.fileName ?: id
                synchronized(stateLock) {
                    find(id)?.let { latest ->
                        commitDurableLocked(latest, latest.copy(errorMessage = error.message?.take(500) ?: "文件删除失败"))
                    }
                }
            } finally {
                lease?.close()
                removingIds.remove(id)
            }
        }
        return DownloadTaskRemovalResult(removed, failedPaths, deleted, shared, inUse, failures)
    }

    private suspend fun removeLegacyTasks(
        ids: Set<String>,
        deleteFiles: Boolean,
        isFileInUse: (String) -> Boolean,
    ): DownloadTaskRemovalResult {
        if (ids.isEmpty()) return DownloadTaskRemovalResult(0, emptyList())
        val snapshot = tasks.value.filter { it.id in ids }
        check(snapshot.none { it.usesStaging })
        snapshot.filter { it.status.isActive }.forEach { cancelTask(it.id) }
        // PROCESSING 不可取消，先让同代次提交及 metadata 回调完整结束。
        synchronized(stateLock) { removingIds += ids.filter { find(it)?.status != DownloadTaskStatus.PROCESSING } }
        // 等待下载内核及 sidecar 停止写入后再删文件。
        return withContext(NonCancellable) {
            snapshot.forEach { awaitExecution(it.id) }
            synchronized(stateLock) { removingIds += ids }
            withContext(databaseDispatcher) {
                try {
                    val finalSnapshot = tasks.value.filter { it.id in ids }
                    val failedPaths = mutableListOf<String>()
                    var deletedFiles = 0
                    var sharedFiles = 0
                    var inUse = 0
                    var failures = 0
                    val removableIds = mutableSetOf<String>()
                    val failedTaskIds = mutableSetOf<String>()
                    // 按实体音频分组，选中集合共享文件只删除一次；保留失败组的全部历史记录。
                    val groups = finalSnapshot.groupBy { task ->
                        task.targetPath?.let { runCatching { File(it).canonicalPath }.getOrDefault(it) } ?: "id:${task.id}"
                    }
                    groups.values.forEach { group ->
                        if (!deleteFiles || group.first().targetPath == null) {
                            val errors = group.filter { it.status == DownloadTaskStatus.CANCELLED || it.status == DownloadTaskStatus.FAILED }
                                .flatMap { cleanupTaskTemporary(it, ids) }.distinct()
                            if (errors.isEmpty()) removableIds += group.map { it.id }
                            else {
                                failedPaths += errors
                                failures += group.size
                                failedTaskIds += group.map { it.id }
                            }
                        } else {
                            val representative = group.first().copy(sidecarPaths = group.flatMap { it.sidecarPaths }.distinct())
                            val target = File(representative.targetPath!!)
                            try {
                                val lease = DownloadReferenceLeases.exclusive(context, listOf(target.path) + representative.sidecarPaths)
                                if (lease == null) { inUse += group.size; return@forEach }
                                lease.use { cn.partialy.pm.download.DownloadFileLocks.withFile(target) {
                                    if (group.any { item -> item.targetPath?.let { !File(it).isAbsolute || File(it).absolutePath != File(it).canonicalPath } != false }) {
                                        failedPaths += group.mapNotNull { it.targetPath }
                                        failures += group.size
                                        failedTaskIds += group.map { it.id }
                                    } else if (isFileInUse(target.canonicalPath)) {
                                        inUse += group.size
                                    } else {
                                        val shared = tasks.value.any { other ->
                                            other.id !in ids && other.finalReference?.let { DownloadReferenceLeases.overlaps(context, it, target.path) } == true
                                        }
                                        if (shared) {
                                            sharedFiles++
                                            removableIds += group.map { it.id }
                                        } else {
                                            val existed = target.isFile
                                            val errors = deleteRecordedFiles(representative, ids)
                                            failedPaths += errors
                                            if (existed && !target.exists()) deletedFiles++
                                            if (errors.isEmpty()) removableIds += group.map { it.id }
                                            else { failures += group.size; failedTaskIds += group.map { it.id } }
                                        }
                                    }
                                } }
                            } catch (_: Exception) {
                                failedPaths += group.mapNotNull { it.targetPath }
                                failures += group.size
                                failedTaskIds += group.map { it.id }
                            }
                        }
                    }
                    val removed = if (removableIds.isEmpty()) {
                        0
                    } else {
                        val placeholders = removableIds.joinToString(",") { "?" }
                        helper.writableDatabase.delete(
                            "download_tasks",
                            "id IN ($placeholders)",
                            removableIds.toTypedArray(),
                        )
                    }
                    removedIds += removableIds
                    synchronized(stateLock) {
                        _tasks.value = _tasks.value.filterNot { it.id in removableIds }.map {
                            if (it.id in failedTaskIds) it.copy(errorMessage = listOfNotNull(it.errorMessage, context.getString(cn.partialy.pm.R.string.download_management_delete_partial_failed)).distinct().joinToString("; ").take(500)) else it
                        }
                    }
                    removingIds.removeAll(ids)
                    tasks.value.filter { it.id in ids && it.id !in removableIds }
                        .forEach { persist(it) }
                    DownloadTaskRemovalResult(removed, failedPaths.distinct(), deletedFiles, sharedFiles, inUse, failures)
                } finally {
                    removingIds.removeAll(ids)
                }
            }
        }
    }

    private fun update(taskId: String, generation: Long? = null, transform: (DownloadTask) -> DownloadTask) {
        synchronized(stateLock) {
            if (taskId in removingIds || taskId in removedIds) return
            val current = _tasks.value.firstOrNull { it.id == taskId } ?: return
            if (generation != null && current.attemptGeneration != generation) return
            if (!current.status.isActive) return
            val changed = transform(current).copy(updatedAt = System.currentTimeMillis())
            val legal = when (current.status) {
                DownloadTaskStatus.QUEUED -> setOf(DownloadTaskStatus.QUEUED, DownloadTaskStatus.PAUSED, DownloadTaskStatus.PREPARING, DownloadTaskStatus.FAILED, DownloadTaskStatus.CANCELLED)
                DownloadTaskStatus.PREPARING -> setOf(DownloadTaskStatus.PREPARING, DownloadTaskStatus.PAUSING, DownloadTaskStatus.DOWNLOADING, DownloadTaskStatus.COMPLETED, DownloadTaskStatus.FAILED, DownloadTaskStatus.CANCELLED)
                DownloadTaskStatus.DOWNLOADING -> setOf(DownloadTaskStatus.DOWNLOADING, DownloadTaskStatus.PAUSING, DownloadTaskStatus.PROCESSING, DownloadTaskStatus.COMPLETED, DownloadTaskStatus.FAILED, DownloadTaskStatus.CANCELLED)
                DownloadTaskStatus.PROCESSING -> setOf(DownloadTaskStatus.PROCESSING, DownloadTaskStatus.COMPLETED, DownloadTaskStatus.FAILED)
                DownloadTaskStatus.SAVE_QUEUED -> setOf(DownloadTaskStatus.CANCELLED)
                DownloadTaskStatus.SAVING -> setOf(DownloadTaskStatus.CANCELLED)
                DownloadTaskStatus.SAVE_FAILED -> setOf(DownloadTaskStatus.CANCELLED)
                DownloadTaskStatus.PAUSING -> setOf(DownloadTaskStatus.PAUSING, DownloadTaskStatus.PAUSED, DownloadTaskStatus.CANCELLED)
                DownloadTaskStatus.PAUSED -> setOf(DownloadTaskStatus.PAUSED, DownloadTaskStatus.QUEUED, DownloadTaskStatus.CANCELLED)
                else -> emptySet()
            }
            if (changed.status !in legal) return
            _tasks.value = (_tasks.value.filterNot { it.id == taskId } + changed)
                .sortedWith(taskOrder)
            persist(changed)
        }
    }

    private fun publish(task: DownloadTask) {
        synchronized(stateLock) {
            _tasks.value = (_tasks.value.filterNot { it.id == task.id } + task)
                .sortedWith(taskOrder)
        }
    }

    // Progress writes and durable transitions share the same serialization lock.
    private fun writeRowLocked(task: DownloadTask) {
        val db = helper.writableDatabase
        val values = task.toContentValues()
        val updated = db.update("download_tasks", values, "id=?", arrayOf(task.id))
        if (updated == 0) db.insertOrThrow("download_tasks", null, values)
    }

    private fun persist(task: DownloadTask) {
        scope.launch {
            synchronized(stateLock) {
                if (task.id in removedIds || task.id in removingIds) return@synchronized
                val latest = find(task.id) ?: return@synchronized
                writeRowLocked(latest)
            }
        }
    }

    /** Complete the repair and refresh the ownership fingerprint in the same transaction. */
    internal fun finishUriRepair(record: UriRepairRecord, digest: DownloadArtifactDigest.Value, state: String) = synchronized(stateLock) {
        val changed = tasks.value.filter { it.finalReference == record.reference && it.usesStaging }.map { task ->
            check(task.id !in removingIds && task.id !in removedIds)
            task.copy(downloadedBytes = digest.size, totalBytes = digest.size,
                metadataStatus = if (state == "RESTORED") MetadataWriteStatus.INTERRUPTED else MetadataWriteStatus.SUCCESS,
                metadataWarning = if (state == "RESTORED") "修复中断，已恢复原文件" else null,
                rowRevision = task.rowRevision + 1, updatedAt = System.currentTimeMillis())
        }
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val oldHash = record.originalHash
            val values = ContentValues().apply {
                put("sha256", digest.sha256)
                put("expected_size", digest.size)
                put("updated_at", System.currentTimeMillis())
            }
            val entries = tasks.value.flatMap { task ->
                if (task.finalReference == record.reference) saveJournal.entries(task.id, task.attemptGeneration) else emptyList()
            }.filter { it.artifactId == "audio" && it.ref?.reference == record.reference &&
                it.state in setOf(DownloadPublishState.COMMITTED, DownloadPublishState.CLEANED) }
            check(entries.isNotEmpty()) { "修复记录的文件归属无法确认" }
            for (entry in entries) {
                check(entry.sha256 == oldHash || entry.sha256 == digest.sha256)
                check(db.update("download_artifact_journal", values,
                    "task_id=? AND generation=? AND artifact_id=? AND sha256=?",
                    arrayOf(entry.taskId, entry.generation.toString(), entry.artifactId, entry.sha256)) == 1)
            }
            changed.forEach(::writeRowLocked)
            repairJournal.transition(record, state)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed.forEach(::publish)
    }

    /** Caller holds the legacy file lock, and has validated any copied partial file. */
    internal fun commitLegacyMigration(expected: DownloadTask, destination: DownloadDestination, target: File?, bytes: Long?, modified: Long?): DownloadTask? =
        synchronized(stateLock) {
            val current = find(expected.id) ?: return@synchronized null
            if (current != expected || current.usesStaging || current.id in removingIds || current.id in removedIds ||
                current.status !in setOf(DownloadTaskStatus.PAUSED, DownloadTaskStatus.FAILED, DownloadTaskStatus.CANCELLED)) return@synchronized null
            require((bytes == null && modified == null && target == null) ||
                (bytes != null && bytes > 0 && modified != null && target != null))
            if (current.status == DownloadTaskStatus.CANCELLED && bytes != null) return@synchronized null
            commitDurableLocked(current, current.copy(
                destinationSnapshotJson = destination.encode(),
                // Retain the old source until its exact copy has been safely removed.
                targetPath = if (bytes != null) current.targetPath else null,
                stagingPath = target?.absolutePath,
                fileName = target?.name ?: current.fileName,
                downloadedBytes = bytes ?: 0,
                resumeFileModified = modified,
                resumeEtag = if (bytes == null) null else current.resumeEtag,
                resumeLastModified = if (bytes == null) null else current.resumeLastModified,
                resumeTotalBytes = if (bytes == null) null else current.resumeTotalBytes,
                resumeQualityKey = if (bytes == null) null else current.resumeQualityKey,
                resumeResourceIdentity = if (bytes == null) null else current.resumeResourceIdentity,
            ))
        }

    internal fun clearLegacyMigrationSource(expected: DownloadTask): DownloadTask? = synchronized(stateLock) {
        val current = find(expected.id) ?: return@synchronized null
        if (current != expected || !current.usesStaging || current.id in removingIds || current.id in removedIds) return@synchronized null
        commitDurableLocked(current, current.copy(targetPath = null))
    }

    /** New storage flow: critical transitions commit before StateFlow publication. */
    private fun commitDurableLocked(current: DownloadTask, next: DownloadTask): DownloadTask {
        require(current.id == next.id)
        val committed = next.copy(rowRevision = current.rowRevision + 1, updatedAt = System.currentTimeMillis())
        writeRowLocked(committed)
        publish(committed)
        return committed
    }

    suspend fun reserveStagingTarget(taskId: String, generation: Long, target: File): Boolean =
        withContext(databaseDispatcher) {
            val directory = DownloadStaging.requireOwnedDirectory(context, taskId, requireNotNull(target.parentFile))
            require(DownloadStorageNames.directChild(directory, target.name) == target.absoluteFile)
            synchronized(stateLock) {
                val task = find(taskId) ?: return@synchronized false
                if (!matches(taskId, generation) || !task.usesStaging ||
                    task.status != DownloadTaskStatus.PREPARING || task.stagingManifestJson != null) return@synchronized false
                if (task.stagingPath != null && task.stagingPath != target.absolutePath) return@synchronized false
                commitDurableLocked(task, task.copy(stagingPath = target.absolutePath, fileName = target.name))
                true
            }
        }

    suspend fun beginSaving(
        taskId: String,
        generation: Long,
        manifest: DownloadStagingManifest,
        metadata: MetadataWriteResult,
    ): Boolean = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return@synchronized false
            if (!matches(taskId, generation) || !task.usesStaging ||
                task.status != DownloadTaskStatus.PROCESSING ||
                task.stagingPath?.let { File(it).name } != manifest.audio.fileName) return@synchronized false
            commitDurableLocked(task, task.copy(
                status = DownloadTaskStatus.SAVING,
                stagingManifestJson = manifest.encode(),
                metadataStatus = metadata.status,
                metadataWarning = metadata.warning,
                progress = 100,
                saveError = null,
            ))
            true
        }
    }

    /** Retry transfers only the known journal entries; it never invokes a network operation. */
    suspend fun recordRecoveredManifest(expected: DownloadTask, manifest: DownloadStagingManifest): DownloadTask? = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(expected.id) ?: return@synchronized null
            if (task != expected || !matches(task.id, task.attemptGeneration) ||
                task.status != DownloadTaskStatus.SAVE_FAILED || task.stagingManifestJson != null ||
                task.metadataStatus != MetadataWriteStatus.INTERRUPTED ||
                task.stagingPath?.let { File(it).name } != manifest.audio.fileName) return@synchronized null
            commitDurableLocked(task, task.copy(stagingManifestJson = manifest.encode(),
                metadataWarning = "歌曲处理曾中断，已校验音频及现有独立歌词", progress = 100))
        }
    }

    suspend fun markStagingRecoveryNeeded(taskId: String, generation: Long) = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return@synchronized
            if (!matches(taskId, generation) || !task.usesStaging || task.status != DownloadTaskStatus.PROCESSING) return@synchronized
            commitDurableLocked(task, task.copy(status = DownloadTaskStatus.SAVE_FAILED,
                metadataStatus = MetadataWriteStatus.INTERRUPTED, saveError = "歌曲处理已完成但校验未完成，请重试保存"))
        }
    }

    suspend fun queueSaveRetry(taskId: String, newDestination: DownloadDestination? = null, expectedGeneration: Long? = null): DownloadTask? = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return@synchronized null
            if (task.status != DownloadTaskStatus.SAVE_FAILED || !task.usesStaging ||
                task.stagingManifestJson == null || task.stagingPath == null ||
                taskId in removingIds || taskId in removedIds) return@synchronized null
            if (expectedGeneration != null && task.attemptGeneration != expectedGeneration) return@synchronized null
            val oldDestination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
            val retarget = newDestination != null && newDestination != oldDestination
            val next = task.copy(status = DownloadTaskStatus.SAVE_QUEUED,
                destinationSnapshotJson = if (retarget) requireNotNull(newDestination).encode() else task.destinationSnapshotJson,
                attemptGeneration = task.attemptGeneration + 1, saveError = null,
                rowRevision = task.rowRevision + 1, updatedAt = System.currentTimeMillis())
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                // Changing target starts a new publication journal. Keep previous records for
                // cleanup and diagnostics; never reassign their objects to another destination.
                if (!retarget) db.execSQL("UPDATE download_artifact_journal SET generation=? WHERE task_id=? AND generation=?",
                    arrayOf<Any>(next.attemptGeneration, task.id, task.attemptGeneration))
                writeRowLocked(next)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            publish(next)
            next
        }
    }

    suspend fun claimSave(taskId: String, generation: Long): Boolean = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return@synchronized false
            if (!matches(taskId, generation) || task.status != DownloadTaskStatus.SAVE_QUEUED) return@synchronized false
            commitDurableLocked(task, task.copy(status = DownloadTaskStatus.SAVING))
            true
        }
    }

    suspend fun failSave(taskId: String, generation: Long, message: String) = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return@synchronized
            if (!matches(taskId, generation) || task.status != DownloadTaskStatus.SAVING) return@synchronized
            commitDurableLocked(task, task.copy(status = DownloadTaskStatus.SAVE_FAILED, saveError = message.take(500)))
        }
    }

    /** All final refs and journal states are committed in the same SQLite transaction. */
    suspend fun completeSave(taskId: String, generation: Long, artifacts: PublishedDownloadArtifacts): Boolean =
        withContext(databaseDispatcher) {
            synchronized(stateLock) {
                val task = find(taskId) ?: return@synchronized false
                if (!matches(taskId, generation) || task.status != DownloadTaskStatus.SAVING) return@synchronized false
                val manifest = DownloadStagingManifest.decode(requireNotNull(task.stagingManifestJson))
                val planned = (manifest.sidecars + manifest.audio).associateBy { it.id }
                val refs = (manifest.sidecars.map { it.id }.zip(artifacts.sidecars) + ("audio" to artifacts.audio)).toMap()
                check(refs.keys == planned.keys && artifacts.sidecars.size == manifest.sidecars.size) { "保存产物不完整" }
                val entries = saveJournal.entries(taskId, generation)
                val destination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
                check(entries.size == planned.size && entries.all {
                    val artifact = planned[it.artifactId]
                    it.destination == destination && it.state == DownloadPublishState.PUBLISHED &&
                        it.ref == refs[it.artifactId] && artifact != null &&
                        it.expectedSize == artifact.size && it.sha256 == artifact.sha256
                }) { "保存事务尚未完成校验" }
                val now = System.currentTimeMillis()
                val completed = task.copy(
                    status = DownloadTaskStatus.COMPLETED,
                    finalRefJson = artifacts.audio.encode(),
                    finalSidecarRefsJson = JSONArray(artifacts.sidecars.map { JSONObject(it.encode()) }).toString(),
                    fileName = artifacts.audio.displayName,
                    // A legacy migration source may remain pending cleanup; it is not a playback reference.
                    targetPath = task.targetPath,
                    sidecarPaths = emptyList(),
                    progress = 100,
                    downloadedBytes = manifest.audio.size,
                    totalBytes = manifest.audio.size,
                    saveError = null,
                    errorMessage = null,
                    completedAt = now,
                    updatedAt = now,
                    rowRevision = task.rowRevision + 1,
                )
                val db = helper.writableDatabase
                db.beginTransaction()
                try {
                    entries.forEach { entry ->
                        saveJournal.transition(entry, entry.copy(state = DownloadPublishState.COMMITTED, cleanupPending = true))
                    }
                    writeRowLocked(completed)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                publish(completed)
                true
            }
        }

    /** Clear staging references only after local-index replay and exact work-file cleanup. */
    suspend fun markSaveCleaned(taskId: String, generation: Long): Boolean = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return@synchronized false
            if (!matches(taskId, generation) || task.status != DownloadTaskStatus.COMPLETED ||
                !task.usesStaging || task.finalRefJson == null) return@synchronized false
            val entries = saveJournal.entries(taskId, generation)
            check(entries.isNotEmpty() && entries.all { it.state == DownloadPublishState.COMMITTED || it.state == DownloadPublishState.CLEANED })
            val next = task.copy(stagingPath = null, stagingManifestJson = null,
                rowRevision = task.rowRevision + 1, updatedAt = System.currentTimeMillis())
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                entries.filter { it.state == DownloadPublishState.COMMITTED }.forEach {
                    saveJournal.transition(it, it.copy(state = DownloadPublishState.CLEANED, cleanupPending = false))
                }
                writeRowLocked(next)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            publish(next)
            true
        }
    }

    suspend fun markCancelledStagingCleaned(taskId: String, generation: Long): Boolean =
        withContext(databaseDispatcher) {
            synchronized(stateLock) {
                val task = find(taskId) ?: return@synchronized false
                if (!matches(taskId, generation) || task.status != DownloadTaskStatus.CANCELLED || !task.usesStaging) return@synchronized false
                check(saveJournal.entries(taskId, generation).all { it.state == DownloadPublishState.DISCARDED })
                commitDurableLocked(task, task.copy(stagingPath = null, stagingManifestJson = null, saveError = null))
                true
            }
        }

    suspend fun recordCancelledCleanupError(taskId: String, generation: Long, message: String) = withContext(databaseDispatcher) {
        synchronized(stateLock) {
            val task = find(taskId) ?: return@synchronized
            if (!matches(taskId, generation) || task.status != DownloadTaskStatus.CANCELLED || !task.usesStaging) return@synchronized
            commitDurableLocked(task, task.copy(saveError = message.take(500)))
        }
    }

    private fun recoverInterruptedTasks() {
        val now = System.currentTimeMillis()
        val db = helper.writableDatabase
        db.execSQL("UPDATE download_tasks SET status='SAVE_FAILED', save_error='保存任务因应用重启中断', updated_at=? WHERE status IN ('SAVE_QUEUED','SAVING')", arrayOf<Any>(now))
        db.rawQuery("SELECT id, status, target_path, destination_snapshot_json, staging_manifest_json, staging_path FROM download_tasks WHERE status IN ('QUEUED','PREPARING','DOWNLOADING','PAUSING','PROCESSING')", null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val processing = cursor.getString(1) == DownloadTaskStatus.PROCESSING.name
                val file = cursor.getString(2)?.let(::File)
                val usesStaging = !cursor.isNull(3)
                val saveReady = usesStaging && (!cursor.isNull(4) || processing && !cursor.isNull(5))
                val valid = !usesStaging && processing && file != null && cn.partialy.pm.download.AudioMetadataVerifier.isReadable(file)
                val values = ContentValues().apply {
                    put("status", when {
                        saveReady -> DownloadTaskStatus.SAVE_FAILED.name
                        valid -> DownloadTaskStatus.COMPLETED.name
                        else -> DownloadTaskStatus.PAUSED.name
                    })
                    if (saveReady) put("save_error", if (cursor.isNull(4)) "歌曲处理被中断，需先校验本地音频" else "保存任务因应用重启中断")
                    put("pause_reason", if (valid || saveReady) null as String? else "下载任务因应用重启中断")
                    put("updated_at", now)
                    if (valid) { put("completed_at", now); put("progress", 100) }
                }
                db.update("download_tasks", values, "id=?", arrayOf(id))
            }
        }
        helper.writableDatabase.execSQL(
            "UPDATE download_tasks SET metadata_status = 'INTERRUPTED' WHERE metadata_status = 'PENDING'",
        )
    }

    private fun loadInitialTasks(): List<DownloadTask> {
        // 包括历史下载目录，避免修改下载路径后遗漏未结束的文件事务。
        val recoveryDirectories = linkedSetOf(File(DownloadPathManager.getDownloadPath(context)))
        runCatching {
            helper.readableDatabase.rawQuery(
                "SELECT DISTINCT target_path FROM download_tasks WHERE target_path IS NOT NULL",
                emptyArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    File(cursor.getString(0)).parentFile?.let(recoveryDirectories::add)
                }
            }
        }
        helper.readableDatabase.rawQuery("SELECT final_ref_json FROM download_tasks WHERE final_ref_json IS NOT NULL", null).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching { DownloadArtifactRef.decode(cursor.getString(0)) }.getOrNull()
                    ?.takeIf { it.kind == DownloadArtifactKind.LEGACY_FILE }
                    ?.let { File(it.reference).parentFile?.let(recoveryDirectories::add) }
            }
        }
        recoveryDirectories.forEach { directory ->
            runCatching { AudioFileTransaction.recoverPending(directory) }
        }
        recoverInterruptedTasks()
        return helper.readableDatabase.query(
            "download_tasks",
            null,
            null,
            null,
            null,
            null,
            "updated_at DESC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toDownloadTask())
            }.sortedWith(taskOrder)
        }
    }

    private fun cleanupTaskTemporary(task: DownloadTask, deletingIds: Set<String>): List<String> {
        val target = task.targetPath?.let(::File) ?: return emptyList()
        return try {
            cn.partialy.pm.download.DownloadFileLocks.withFile(target) {
                if (tasks.value.any { other -> other.id !in deletingIds && other.targetPath?.let { File(it).canonicalFile == target.canonicalFile } == true }) return@withFile emptyList()
                val parent = target.parentFile ?: return@withFile listOf(target.path)
                if (!cn.partialy.pm.download.DownloadResumePolicy.safeRecordedPath(target, parent)) return@withFile listOf(target.path)
                listOf(File(target.path + ".part"), File(target.path + ".stage." + target.extension)).mapNotNull { file ->
                    file.path.takeIf { !cn.partialy.pm.download.DownloadResumePolicy.safeRecordedPath(file, parent) || file.exists() && !file.delete() }
                }
            }
        } catch (_: Exception) { listOf(target.path) }
    }

    private fun deleteRecordedFiles(task: DownloadTask, deletingIds: Set<String>): List<String> {
        val target = task.targetPath?.let { runCatching { File(it).canonicalFile }.getOrNull() }
            ?: return emptyList()
        if (File(task.targetPath!!).absolutePath != target.path) return listOf(task.targetPath)
        val parent = target.parentFile ?: return listOfNotNull(task.targetPath)
        val failed = mutableListOf<String>()
        if (UriRepairJournal.hasUnresolved(context, target.path)) return listOf(target.path)
        // Historical paths have no durable digest. Require the embedded PM source tag
        // before physically deleting an existing audio file at a possibly reused path.
        val status = DownloadReadAccess.stat(context, target.path).availability
        if (status != DownloadArtifactAvailability.MISSING) {
            if (status != DownloadArtifactAvailability.AVAILABLE) return listOf(target.path)
            val expected = cn.partialy.pm.utils.AudioSourceTag.value(task.source, task.songId)
            val actual = runCatching { cn.partialy.pm.utils.AudioSourceTag.read(org.jaudiotagger.audio.AudioFileIO.read(target).tag) }.getOrNull()
            if (expected == null || actual != expected) return listOf(target.path)
        }
        val recordedPaths = buildList {
            add(target.path)
            // Completed historical records own their recorded audio/sidecars, not new
            // temporary files that another app might have placed at a reused name.
            if (task.status != DownloadTaskStatus.COMPLETED) {
                add(target.path + ".part")
                add(target.path + ".stage." + target.extension)
            }
            task.sidecarPaths.forEach { rawPath ->
                val sidecar = runCatching { File(rawPath).canonicalFile }.getOrNull()
                if (sidecar == null || sidecar.parentFile != parent || File(rawPath).absolutePath != sidecar.path || sidecar.nameWithoutExtension != target.nameWithoutExtension || sidecar.extension.lowercase() !in setOf("lrc", "krc", "yrc")) {
                    failed += rawPath
                } else {
                    if (tasks.value.none { other -> other.id !in deletingIds &&
                        (other.sidecarPaths + other.finalSidecars.map { it.reference }).any {
                            DownloadReferenceLeases.overlaps(context, it, sidecar.path)
                        } }) add(sidecar.path)
                }
            }
        }
        // 所有路径先验证再开始实体删除，拒绝相对路径、符号链接与越界 sidecar。
        if (failed.isNotEmpty()) return failed
        val invalid = recordedPaths.filter { !cn.partialy.pm.download.DownloadResumePolicy.safeRecordedPath(File(it), parent) }
        if (invalid.isNotEmpty()) return invalid
        recordedPaths.distinct().sortedBy { it == target.path }.forEach { rawPath ->
            val file = File(rawPath)
            if (!cn.partialy.pm.download.DownloadResumePolicy.safeRecordedPath(file, parent)) {
                failed += rawPath
            } else if (file.exists() && !file.delete()) {
                failed += rawPath
            }
        }
        if (DownloadReadAccess.stat(context, target.path).availability == DownloadArtifactAvailability.MISSING) {
            runCatching {
                LocalMediaIndexDbStore(context).removeWordLyric(
                    SongInfo(target.absolutePath, SongType.LOCAL, task.title, task.artist, ""),
                )
            }
        }
        return failed
    }

    private fun DownloadTask.toContentValues() = ContentValues().apply {
        put("id", id)
        put("song_id", songId)
        put("source", source.name)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("cover_url", coverUrl)
        put("quality_key", qualityKey)
        put("file_name", fileName)
        put("target_path", targetPath)
        put("sidecar_paths_json", JSONArray(sidecarPaths).toString())
        put("status", status.name)
        put("progress", progress)
        put("downloaded_bytes", downloadedBytes)
        put("total_bytes", totalBytes)
        put("error_message", errorMessage)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
        put("completed_at", completedAt)
        put("metadata_status", metadataStatus.name)
        put("metadata_warning", metadataWarning)
        put("attempt_generation", attemptGeneration)
        put("resume_etag", resumeEtag)
        put("resume_last_modified", resumeLastModified)
        put("resume_total_bytes", resumeTotalBytes)
        put("resume_quality_key", resumeQualityKey)
        put("resume_resource_identity", resumeResourceIdentity)
        put("resume_file_modified", resumeFileModified)
        put("pause_reason", pauseReason)
        put("music_service_extra", musicServiceExtra?.let { JSONObject(it).toString() })
        put("duration_ms", durationMs)
        put("server_download_batch_id", serverDownloadBatchId)
        put("download_protocol_version", downloadProtocolVersion)
        put("actual_download_source", actualDownloadSource?.name)
        put("actual_download_song_id", actualDownloadSongId)
        put("actual_download_quality_key", actualDownloadQualityKey)
        put("download_resource_identity", downloadResourceIdentity)
        put("download_downgraded", if (downloadDowngraded) 1 else 0)
        put("destination_snapshot_json", destinationSnapshotJson)
        put("staging_path", stagingPath)
        put("staging_manifest_json", stagingManifestJson)
        put("final_ref_json", finalRefJson)
        put("final_sidecar_refs_json", finalSidecarRefsJson)
        put("save_error", saveError)
        put("row_revision", rowRevision)
        put("local_metadata_json", localMetadataJson)
    }

    private fun Cursor.toDownloadTask(): DownloadTask {
        val sidecars = runCatching {
            val array = JSONArray(getString(getColumnIndexOrThrow("sidecar_paths_json")))
            buildList { repeat(array.length()) { add(array.getString(it)) } }
        }.getOrDefault(emptyList())
        val taskSource = runCatching {
            SongType.valueOf(getString(getColumnIndexOrThrow("source")))
        }.getOrDefault(SongType.KG)
        return DownloadTask(
            id = getString(getColumnIndexOrThrow("id")),
            songId = getString(getColumnIndexOrThrow("song_id")),
            source = taskSource,
            title = getString(getColumnIndexOrThrow("title")),
            artist = getString(getColumnIndexOrThrow("artist")),
            album = getNullableString("album"),
            coverUrl = getString(getColumnIndexOrThrow("cover_url")),
            qualityKey = getString(getColumnIndexOrThrow("quality_key")),
            fileName = getNullableString("file_name"),
            targetPath = getNullableString("target_path"),
            sidecarPaths = sidecars,
            status = runCatching {
                DownloadTaskStatus.valueOf(getString(getColumnIndexOrThrow("status")))
            }.getOrDefault(DownloadTaskStatus.FAILED),
            progress = getInt(getColumnIndexOrThrow("progress")),
            downloadedBytes = getLong(getColumnIndexOrThrow("downloaded_bytes")),
            totalBytes = getLong(getColumnIndexOrThrow("total_bytes")),
            errorMessage = getNullableString("error_message"),
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            updatedAt = getLong(getColumnIndexOrThrow("updated_at")),
            completedAt = getNullableLong("completed_at"),
            metadataStatus = runCatching {
                MetadataWriteStatus.valueOf(getString(getColumnIndexOrThrow("metadata_status")))
            }.getOrDefault(MetadataWriteStatus.UNKNOWN),
            metadataWarning = getNullableString("metadata_warning"),
            attemptGeneration = getLong(getColumnIndexOrThrow("attempt_generation")),
            resumeEtag = getNullableString("resume_etag"),
            resumeLastModified = getNullableString("resume_last_modified"),
            resumeTotalBytes = getNullableLong("resume_total_bytes"),
            resumeQualityKey = getNullableString("resume_quality_key"),
            resumeResourceIdentity = getNullableString("resume_resource_identity"),
            resumeFileModified = getNullableLong("resume_file_modified"),
            pauseReason = getNullableString("pause_reason"),
            serverDownloadBatchId = getNullableString("server_download_batch_id"),
            downloadProtocolVersion = getInt(getColumnIndexOrThrow("download_protocol_version")),
            actualDownloadSource = getNullableString("actual_download_source")?.let { runCatching { SongType.valueOf(it) }.getOrNull() },
            actualDownloadSongId = getNullableString("actual_download_song_id"),
            actualDownloadQualityKey = getNullableString("actual_download_quality_key"),
            downloadResourceIdentity = getNullableString("download_resource_identity"),
            downloadDowngraded = getInt(getColumnIndexOrThrow("download_downgraded")) != 0,
            destinationSnapshotJson = getNullableString("destination_snapshot_json"),
            stagingPath = getNullableString("staging_path"),
            stagingManifestJson = getNullableString("staging_manifest_json"),
            finalRefJson = getNullableString("final_ref_json"),
            finalSidecarRefsJson = getNullableString("final_sidecar_refs_json"),
            saveError = getNullableString("save_error"),
            rowRevision = getLong(getColumnIndexOrThrow("row_revision")),
            durationMs = getNullableLong("duration_ms"),
            localMetadataJson = getNullableString("local_metadata_json"),
            musicServiceExtra = getNullableString("music_service_extra")?.let { raw ->
                runCatching {
                    val data = JSONObject(raw)
                    val map = data.keys().asSequence().associateWith { data.getString(it) }
                    when (taskSource) {
                        SongType.KGL -> map.kglPlaybackFields()
                        SongType.QQ -> map.qqPlaybackFields()
                        SongType.MIGU -> map.miguPlaybackFields()
                        else -> null
                    }
                }.getOrNull()
            },
        )
    }

    private fun Cursor.getNullableString(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun Cursor.getNullableLong(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }
}
