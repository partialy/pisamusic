package cn.partialy.pm.download.task

import android.content.Context
import android.util.Log
import cn.partialy.pm.download.storage.*
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.AudioMediaScanner
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Executes only local I/O; no resolver, quota repository or network downloader is available here. */
internal class DownloadSaveExecutor(
    private val context: Context,
    private val repository: DownloadTaskRepository,
) {
    private val registry = DownloadStorageRegistry(context)
    private val publisher = DownloadArtifactPublisher(repository.saveJournal)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val taskCleanupLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun execute(taskId: String, generation: Long) = withContext(Dispatchers.IO) {
        val execution = currentCoroutineContext()
        fun checkActive() {
            execution.ensureActive()
            check(repository.matches(taskId, generation) &&
                repository.find(taskId)?.status == DownloadTaskStatus.SAVING) { "保存任务已变化" }
        }
        try {
            checkActive()
            val task = requireNotNull(repository.find(taskId))
            val destination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
            val manifest = DownloadStagingManifest.decode(requireNotNull(task.stagingManifestJson))
            val path = File(requireNotNull(task.stagingPath))
            val directory = DownloadStaging.requireOwnedDirectory(context, taskId, requireNotNull(path.parentFile))
            val lockKey = when (destination) {
                DownloadDestination.MediaStoreDefault -> "media:Download/Pisa Music"
                is DownloadDestination.SafTree -> "saf:${destination.treeUri}"
                is DownloadDestination.LegacyFile -> "file:${File(destination.directory).canonicalPath}"
            }
            locks.getOrPut(lockKey) { Mutex() }.withLock {
                checkActive()
                val artifacts = publisher.publish(taskId, generation, directory, manifest, registry.backend(destination),
                    task.fileName ?: manifest.audio.fileName, ::checkActive)
                checkActive()
                if (repository.completeSave(taskId, generation, artifacts)) {
                    // The output is now committed; index and work-file cleanup are replayable.
                    withContext(NonCancellable) { finishCommitted(taskId, generation) }
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { repository.failSave(taskId, generation, "保存任务中断") }
            throw cancelled
        } catch (error: Exception) {
            Log.w("DownloadSave", "stage=publish failed task=$taskId", error)
            val message = if (error is SecurityException) "文件夹权限不足，请重新授权"
                else error.message?.take(240) ?: "保存文件失败，请检查目录、权限和剩余空间"
            withContext(NonCancellable) { repository.failSave(taskId, generation, message) }
        }
    }

    /** Rebuild a missing manifest only from a durable completed-transfer boundary. */
    suspend fun prepareSaveRetry(taskId: String): DownloadTask? = withContext(Dispatchers.IO) {
        val task = repository.find(taskId) ?: return@withContext null
        if (task.status != DownloadTaskStatus.SAVE_FAILED || !task.usesStaging) return@withContext null
        if (task.stagingManifestJson != null) return@withContext task
        if (task.metadataStatus != cn.partialy.pm.download.MetadataWriteStatus.INTERRUPTED) return@withContext null
        val audio = File(task.stagingPath ?: return@withContext null)
        val directory = DownloadStaging.requireOwnedDirectory(context, taskId, requireNotNull(audio.parentFile))
        require(audio == DownloadStorageNames.directChild(directory, audio.name))
        val partial = DownloadStorageNames.directChild(directory, audio.name + ".part")
        val processing = DownloadStorageNames.directChild(directory, audio.name + ".stage." + audio.extension)
        // The PROCESSING row is durable before the kernel moves the complete transfer.
        // Recover only a single candidate, never an ambiguous mixture of files.
        cn.partialy.pm.download.AudioFileTransaction.recoverPending(directory)
        check(directory.listFiles()?.none { it.name.endsWith(".pm-repair-journal") } == true) {
            "歌曲标签处理仍需恢复，已保留本地文件"
        }
        if (!audio.isFile) {
            val candidate = listOf(partial, processing).filter { it.isFile }.singleOrNull()
                ?: error("歌曲处理文件无法确认，已保留")
            if (candidate == partial) {
                val expected = task.resumeTotalBytes ?: task.totalBytes
                check(expected > 0 && candidate.length() == expected && task.downloadedBytes == expected) { "断点文件完整性无法确认" }
                // Rename to a real extension so the audio parser can inspect the file.
                Files.move(partial.toPath(), processing.toPath())
            }
            check(cn.partialy.pm.download.AudioMetadataVerifier.isReadable(processing)) { "歌曲处理文件无法校验" }
            Files.move(processing.toPath(), audio.toPath())
        }
        check(!partial.exists() && !processing.exists()) { "歌曲处理文件仍需恢复，不重新取链" }
        val sidecars = listOf("lrc", "krc", "yrc", "txt").map {
            DownloadStorageNames.directChild(directory, "${audio.nameWithoutExtension}.$it")
        }.filter { it.isFile && it.length() > 0 }
        val manifest = DownloadStagingManifest.capture(directory, audio, sidecars)
        val word = sidecars.firstOrNull { it.extension in setOf("krc", "yrc") && it.length() <= 4 * 1024 * 1024 }
        repository.recordRecoveredManifest(task, manifest.copy(
            wordLyricText = word?.readText(), wordLyricExtension = word?.extension))
    }

    /** Change a failed task's target without touching its verified staging files. */
    suspend fun retryAtDestination(taskId: String, destination: DownloadDestination): Pair<DownloadTask?, Boolean> =
        withContext(Dispatchers.IO) {
            taskCleanupLocks.getOrPut(taskId) { Mutex() }.withLock {
                val task = prepareSaveRetry(taskId) ?: return@withLock null to false
                if (task.status != DownloadTaskStatus.SAVE_FAILED || task.stagingManifestJson == null ||
                    task.stagingPath == null || !repository.matches(taskId, task.attemptGeneration)) return@withLock null to false
                val old = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
                val probe = DownloadDirectoryProbe.run(registry.backend(destination), context)
                check(probe.usable) { probe.error ?: "目标目录检测失败" }
                val directory = DownloadStaging.requireOwnedDirectory(context, taskId, requireNotNull(File(task.stagingPath).parentFile))
                val manifest = DownloadStagingManifest.decode(task.stagingManifestJson)
                (manifest.sidecars + manifest.audio).forEach { it.verifiedFile(directory) }
                if (DownloadDestinationPreferences.sameTarget(old, destination)) {
                    return@withLock repository.queueSaveRetry(taskId, expectedGeneration = task.attemptGeneration) to false
                }

                // Unknown objects are kept in the old generation. Only a different destination
                // can start a fresh publication; selecting the old target again must not guess.
                var pending = false
                repository.saveJournal.entries(taskId, task.attemptGeneration).forEach { entry ->
                    if (!repository.matches(taskId, task.attemptGeneration) ||
                        repository.find(taskId)?.status != DownloadTaskStatus.SAVE_FAILED) return@withLock null to pending
                    try {
                        discardEntry(entry)
                    } catch (error: Exception) {
                        pending = true
                        Log.w("DownloadSave", "old destination cleanup deferred task=$taskId", error)
                    }
                }
                repository.queueSaveRetry(taskId, destination, task.attemptGeneration) to pending
            }
        }

    private fun discardEntry(entry: DownloadPublishEntry) {
        if (entry.state == DownloadPublishState.DISCARDED) return
        check(entry.state in setOf(DownloadPublishState.CREATED, DownloadPublishState.WRITTEN,
            DownloadPublishState.VERIFIED, DownloadPublishState.PUBLISHED)) { "存在归属不确定的保存文件，已保留待处理记录" }
        val backend = registry.backend(entry.destination)
        val ref = requireNotNull(entry.ref)
        val lease = DownloadReferenceLeases.exclusive(context, listOf(ref.reference)) ?: error("文件正在使用")
        lease.use {
        check(!UriRepairJournal.hasUnresolved(context, ref.reference))
        val stat = backend.stat(ref)
        if (stat.availability != DownloadArtifactAvailability.MISSING) {
            check(stat.availability == DownloadArtifactAvailability.AVAILABLE) { "未能确认待清理文件状态" }
            val name = if (entry.state == DownloadPublishState.PUBLISHED) entry.expectedName else entry.temporaryName
            check(stat.displayName == name) { "待清理文件名称已变化" }
            // A final object or a legacy path may have been modified/reused by an external app.
            if (entry.state == DownloadPublishState.PUBLISHED || ref.kind == DownloadArtifactKind.LEGACY_FILE ||
                entry.state in setOf(DownloadPublishState.WRITTEN, DownloadPublishState.VERIFIED)) {
                val digest = DownloadArtifactDigest.read(backend.openInput(ref))
                check(digest == DownloadArtifactDigest.Value(entry.expectedSize, entry.sha256)) {
                    "待清理文件内容无法确认，已保留"
                }
            }
            check(backend.delete(ref)) { "无法清理保存文件" }
        }
        repository.saveJournal.transition(entry, entry.copy(state = DownloadPublishState.DISCARDED, cleanupPending = false))
        }
    }

    /** Retry known retired objects after permission is restored. Unknown objects remain journaled. */
    suspend fun retryRetired(taskId: String): Boolean = withContext(Dispatchers.IO) {
        taskCleanupLocks.getOrPut(taskId) { Mutex() }.withLock {
            val task = repository.find(taskId) ?: return@withLock false
            if (!task.usesStaging || !task.status.isTerminal) return@withLock false
            repository.retiredSaveArtifacts(task).forEach { entry ->
                runCatching { discardEntry(entry) }.onFailure {
                    Log.w("DownloadSave", "retired cleanup deferred", it)
                }
            }
            val latest = repository.find(taskId) ?: return@withLock false
            // A migrated old copy cannot be deleted without its original digest. If the user
            // removed it manually, only clear the old path after an authoritative missing result.
            val source = latest.targetPath
            if (source != null && DownloadReadAccess.stat(context, "$source.part").availability == DownloadArtifactAvailability.MISSING) {
                repository.clearLegacyMigrationSource(latest)
            }
            repository.find(taskId)?.let { repository.retiredSaveArtifacts(it).isEmpty() && it.targetPath == null } == true
        }
    }

    /** Cancellation never sweeps a destination or deletes an object with uncertain ownership. */
    suspend fun discardCancelled(taskId: String, generation: Long) = withContext(Dispatchers.IO) {
        taskCleanupLocks.getOrPut(taskId) { Mutex() }.withLock {
            val task = repository.find(taskId) ?: return@withContext
            if (!repository.matches(taskId, generation) || task.status != DownloadTaskStatus.CANCELLED ||
                !task.usesStaging || task.stagingPath == null) return@withContext
            try {
                repository.saveJournal.entries(taskId, generation).forEach(::discardEntry)
                val target = File(task.stagingPath)
                val directory = DownloadStaging.requireOwnedDirectory(context, taskId, requireNotNull(target.parentFile))
                val manifest = task.stagingManifestJson?.let(DownloadStagingManifest::decode)
                val names = if (manifest != null) (manifest.sidecars + manifest.audio).map { it.fileName }
                    else listOf(target.name, target.name + ".part", target.name + ".stage." + target.extension)
                names.distinct().forEach { name ->
                    val file = DownloadStorageNames.directChild(directory, name)
                    if (file.exists()) {
                        check(file.isFile) { "临时文件类型异常" }
                        Files.delete(file.toPath())
                    }
                }
                Files.deleteIfExists(DownloadStorageNames.directChild(directory, ".nomedia").toPath())
                if (directory.exists()) {
                    check(directory.list()?.isEmpty() == true) { "临时目录存在未登记文件" }
                    Files.delete(directory.toPath())
                }
                repository.markCancelledStagingCleaned(taskId, generation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("DownloadSave", "stage=cancel-cleanup deferred task=$taskId", error)
                repository.recordCancelledCleanupError(taskId, generation, "取消后的文件清理尚未完成，请检查目录或权限")
            }
        }
    }

    /** A committed record is never published again, including after a process restart. */
    suspend fun finishCommitted(taskId: String, generation: Long) = withContext(Dispatchers.IO) {
        val task = repository.find(taskId) ?: return@withContext
        if (!repository.matches(taskId, generation) || task.status != DownloadTaskStatus.COMPLETED ||
            !task.usesStaging || task.stagingManifestJson == null || task.stagingPath == null) return@withContext
        try {
            val manifest = DownloadStagingManifest.decode(task.stagingManifestJson)
            val ref = DownloadArtifactRef.decode(requireNotNull(task.finalRefJson))
            val wordText = manifest.wordLyricText
            val wordExt = manifest.wordLyricExtension
            if (!wordText.isNullOrBlank() && wordExt != null) {
                val song = SongInfo(ref.reference, SongType.LOCAL, task.title, task.artist, "", album = task.album)
                LocalMediaIndexDbStore(context).upsertWordLyric(song, wordText, "download_$wordExt")
            }
            if (ref.kind == DownloadArtifactKind.LEGACY_FILE) {
                runCatching { AudioMediaScanner.refresh(context, File(ref.reference)) }
            }
            val directory = DownloadStaging.requireOwnedDirectory(context, taskId, requireNotNull(File(task.stagingPath).parentFile))
            (manifest.sidecars + manifest.audio).forEach { artifact ->
                val workFile = DownloadStorageNames.directChild(directory, artifact.fileName)
                if (workFile.exists()) {
                    artifact.verifiedFile(directory)
                    Files.delete(workFile.toPath())
                }
            }
            val marker = DownloadStorageNames.directChild(directory, ".nomedia")
            Files.deleteIfExists(marker.toPath())
            if (directory.exists()) {
                check(directory.list()?.isEmpty() == true) { "临时目录仍有未登记文件" }
                Files.delete(directory.toPath())
            }
            repository.markSaveCleaned(taskId, generation)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Keep the manifest and COMMITTED cleanup marker for replay. Never undo a final output.
            Log.w("DownloadSave", "stage=cleanup deferred task=$taskId", error)
        }
    }
}
