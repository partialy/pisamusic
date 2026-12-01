package cn.partialy.pm.download.task

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.download.MetadataWriteResult
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.AudioFileTransaction
import cn.partialy.pm.utils.DownloadPathManager
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.miguPlaybackFields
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class DownloadTaskRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val helper = DownloadTaskDbOpenHelper(context)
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
    private val _tasks = MutableStateFlow(loadInitialTasks())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    internal var stopExecution: (String) -> Unit = {}
    internal var awaitExecution: suspend (String) -> Unit = {}

    fun find(taskId: String): DownloadTask? = tasks.value.firstOrNull { it.id == taskId }

    fun canEnqueue(song: SongInfo, qualityKey: String): Boolean = synchronized(stateLock) {
        _tasks.value.none {
            it.source == song.type && it.songId == song.id && it.qualityKey == qualityKey &&
                (it.status.isActive || (it.status == DownloadTaskStatus.COMPLETED && it.targetPath?.let(::File)?.isFile == true))
        }
    }

    /** 原子发布排队任务，避免重复点击创建双份。 */
    fun enqueueTask(song: SongInfo, qualityKey: String, taskId: String? = null, serverBatchId: String? = null): DownloadTask? = synchronized(stateLock) {
        if (!canEnqueue(song, qualityKey)) return@synchronized null
        createTask(song, qualityKey, taskId, serverBatchId)
    }

    private fun createTask(song: SongInfo, qualityKey: String, taskId: String?, serverBatchId: String?): DownloadTask {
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
            musicServiceExtra = song.musicServiceExtra?.miguPlaybackFields()?.takeIf { song.type == SongType.MIGU },
            serverDownloadBatchId = serverBatchId,
        )
        publish(task)
        persist(task)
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

    fun requeue(taskId: String): DownloadTask? = synchronized(stateLock) {
        val task = find(taskId) ?: return@synchronized null
        if (taskId in removingIds || taskId in removedIds || !cn.partialy.pm.download.DownloadResumePolicy.canRequeue(task.status.name, task.status == DownloadTaskStatus.COMPLETED && task.targetPath?.let { !File(it).exists() } == true)) return@synchronized null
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
        publish(changed)
        persist(changed)
        changed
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
    fun discardResolvedDuplicate(taskId: String, generation: Long): Boolean = synchronized(stateLock) {
        val current = find(taskId) ?: return@synchronized false
        if (!matches(taskId, generation) || current.targetPath != null || !current.status.hasUnfinishedIntent) return@synchronized false
        val duplicate = _tasks.value.any { other ->
            other.id != current.id && other.source == current.source && other.songId == current.songId && other.qualityKey == current.qualityKey &&
                (other.status.hasUnfinishedIntent || (other.status == DownloadTaskStatus.COMPLETED && other.targetPath?.let(::File)?.isFile == true)) && cn.partialy.pm.download.DownloadResumePolicy.resolvedDuplicateWins(false, other.targetPath != null, current.createdAt, current.id, other.createdAt, other.id)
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

    fun requestPause(taskId: String): Boolean = synchronized(stateLock) {
        val task = find(taskId) ?: return@synchronized false
        if (!task.status.canPause) return@synchronized false
        update(taskId) { it.copy(status = if (it.status == DownloadTaskStatus.QUEUED) DownloadTaskStatus.PAUSED else DownloadTaskStatus.PAUSING) }
        true
    }

    fun markPaused(taskId: String, generation: Long, reason: String? = null) {
        update(taskId, generation) { it.copy(status = DownloadTaskStatus.PAUSED, downloadedBytes = it.targetPath?.let { path -> File(path + ".part").length() } ?: 0L, pauseReason = reason) }
    }

    fun saveResume(taskId: String, generation: Long, etag: String?, modified: String?, total: Long, identity: String, fileModified: Long) {
        update(taskId, generation) { it.copy(resumeEtag = etag, resumeLastModified = modified, resumeTotalBytes = total, resumeQualityKey = it.qualityKey, resumeResourceIdentity = identity, resumeFileModified = fileModified, downloadedBytes = it.targetPath?.let { path -> File(path + ".part").length() } ?: it.downloadedBytes) }
    }

    fun updateServerBatch(taskId: String, generation: Long, batchId: String) {
        update(taskId, generation) { it.copy(serverDownloadBatchId = batchId) }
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

    fun markProcessing(taskId: String, targetPath: String) {
        update(taskId) {
            it.copy(
                status = DownloadTaskStatus.PROCESSING,
                targetPath = targetPath,
                progress = 100,
            )
        }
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
    ): DownloadTaskRemovalResult {
        if (ids.isEmpty()) return DownloadTaskRemovalResult(0, emptyList())
        val snapshot = tasks.value.filter { it.id in ids }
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
                                cn.partialy.pm.download.DownloadFileLocks.withFile(target) {
                                    if (group.any { item -> item.targetPath?.let { !File(it).isAbsolute || File(it).absolutePath != File(it).canonicalPath } != false }) {
                                        failedPaths += group.mapNotNull { it.targetPath }
                                        failures += group.size
                                        failedTaskIds += group.map { it.id }
                                    } else if (isFileInUse(target.canonicalPath)) {
                                        inUse += group.size
                                    } else {
                                        val shared = tasks.value.any { other ->
                                            other.id !in ids && other.targetPath?.let { runCatching { File(it).canonicalFile == target.canonicalFile }.getOrDefault(true) } == true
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
                                }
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

    private fun persist(task: DownloadTask) {
        scope.launch {
            if (task.id in removedIds || task.id in removingIds) return@launch
            helper.writableDatabase.insertWithOnConflict(
                "download_tasks",
                null,
                synchronized(stateLock) { find(task.id)?.toContentValues() ?: return@launch },
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    private fun recoverInterruptedTasks() {
        val now = System.currentTimeMillis()
        val db = helper.writableDatabase
        db.rawQuery("SELECT id, status, target_path FROM download_tasks WHERE status IN ('QUEUED','PREPARING','DOWNLOADING','PAUSING','PROCESSING')", null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val processing = cursor.getString(1) == DownloadTaskStatus.PROCESSING.name
                val file = cursor.getString(2)?.let(::File)
                val valid = processing && file != null && cn.partialy.pm.download.AudioMetadataVerifier.isReadable(file)
                val values = ContentValues().apply {
                    put("status", if (valid) DownloadTaskStatus.COMPLETED.name else DownloadTaskStatus.PAUSED.name)
                    put("pause_reason", if (valid) null as String? else "下载任务因应用重启中断")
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
        val recordedPaths = buildList {
            add(target.path)
            add(target.path + ".part")
            add(target.path + ".stage." + target.extension)
            task.sidecarPaths.forEach { rawPath ->
                val sidecar = runCatching { File(rawPath).canonicalFile }.getOrNull()
                if (sidecar == null || sidecar.parentFile != parent || File(rawPath).absolutePath != sidecar.path || sidecar.nameWithoutExtension != target.nameWithoutExtension || sidecar.extension.lowercase() !in setOf("lrc", "krc", "yrc")) {
                    failed += rawPath
                } else {
                    if (tasks.value.none { other -> other.id !in deletingIds && other.sidecarPaths.any { runCatching { File(it).canonicalFile == sidecar }.getOrDefault(true) } }) add(sidecar.path)
                }
            }
        }
        // 所有路径先验证再开始实体删除，拒绝相对路径、符号链接与越界 sidecar。
        if (failed.isNotEmpty()) return failed
        val invalid = recordedPaths.filter { !cn.partialy.pm.download.DownloadResumePolicy.safeRecordedPath(File(it), parent) }
        if (invalid.isNotEmpty()) return invalid
        recordedPaths.distinct().forEach { rawPath ->
            val file = File(rawPath)
            if (!cn.partialy.pm.download.DownloadResumePolicy.safeRecordedPath(file, parent)) {
                failed += rawPath
            } else if (file.exists() && !file.delete()) {
                failed += rawPath
            }
        }
        if (!target.exists()) {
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
        put("server_download_batch_id", serverDownloadBatchId)
        put("destination_snapshot_json", destinationSnapshotJson)
        put("staging_path", stagingPath)
        put("staging_manifest_json", stagingManifestJson)
        put("final_ref_json", finalRefJson)
        put("final_sidecar_refs_json", finalSidecarRefsJson)
        put("save_error", saveError)
        put("row_revision", rowRevision)
    }

    private fun Cursor.toDownloadTask(): DownloadTask {
        val sidecars = runCatching {
            val array = JSONArray(getString(getColumnIndexOrThrow("sidecar_paths_json")))
            buildList { repeat(array.length()) { add(array.getString(it)) } }
        }.getOrDefault(emptyList())
        return DownloadTask(
            id = getString(getColumnIndexOrThrow("id")),
            songId = getString(getColumnIndexOrThrow("song_id")),
            source = runCatching {
                SongType.valueOf(getString(getColumnIndexOrThrow("source")))
            }.getOrDefault(SongType.KG),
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
            destinationSnapshotJson = getNullableString("destination_snapshot_json"),
            stagingPath = getNullableString("staging_path"),
            stagingManifestJson = getNullableString("staging_manifest_json"),
            finalRefJson = getNullableString("final_ref_json"),
            finalSidecarRefsJson = getNullableString("final_sidecar_refs_json"),
            saveError = getNullableString("save_error"),
            rowRevision = getLong(getColumnIndexOrThrow("row_revision")),
            musicServiceExtra = getNullableString("music_service_extra")?.let { raw ->
                runCatching {
                    val data = JSONObject(raw)
                    data.keys().asSequence().associateWith { data.getString(it) }.miguPlaybackFields()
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
