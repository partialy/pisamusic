package cn.partialy.pm.download.task

import android.content.Context
import cn.partialy.pm.download.DownloadFileLocks
import cn.partialy.pm.download.DownloadResumePolicy
import cn.partialy.pm.download.storage.*
import cn.partialy.pm.utils.DownloadPathManager
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/**
 * Migrate only when resuming a stopped legacy task. Never move a completed
 * download or assume an old path points to a SAF document.
 */
internal class LegacyDownloadMigration(
    private val context: Context,
    private val repository: DownloadTaskRepository,
) {
    fun migrate(task: DownloadTask): DownloadTask? {
        if (task.usesStaging || task.status !in setOf(DownloadTaskStatus.PAUSED, DownloadTaskStatus.FAILED, DownloadTaskStatus.CANCELLED)) return task
        if (task.targetPath == null) {
            val destination = DownloadPathManager.getDestination(context)
            return repository.commitLegacyMigration(task, destination, null, null, null)
        }
        val target = File(task.targetPath)
        val parent = requireNotNull(target.parentFile)
        check(DownloadResumePolicy.safeRecordedPath(target, parent) && parent.isDirectory && parent.canRead()) { "原下载目录不可访问，请先恢复文件夹权限" }
        return DownloadFileLocks.withFile(target) {
            check(repository.find(task.id) == task && repository.matches(task.id, task.attemptGeneration)) { "下载任务已变化" }
            check(repository.tasks.value.none { other ->
                other.id != task.id && other.targetPath?.let { path ->
                    runCatching { File(path).canonicalFile == target.canonicalFile }.getOrDefault(true)
                } == true
            }) { "原文件被其他下载记录引用，暂不能迁移" }

            val destination = if (parent.canonicalFile == File(DownloadPathManager.getDefaultPath()).canonicalFile) {
                DownloadDestination.MediaStoreDefault
            } else DownloadDestination.LegacyFile(parent.canonicalPath)
            // The old final file and metadata staging file may contain a complete
            // song. Do not replace them with a network request or infer completion.
            val finalStat = DownloadReadAccess.stat(context, target.absolutePath).availability
            check(finalStat == DownloadArtifactAvailability.MISSING) { "原目录存在音频或无法确认文件状态，请先检查原文件" }
            val oldProcessing = DownloadStorageNames.directChild(parent, target.name + ".stage." + target.extension)
            check(DownloadReadAccess.stat(context, oldProcessing.absolutePath).availability == DownloadArtifactAvailability.MISSING) {
                "原目录存在未确认的歌曲处理文件，请先检查原文件"
            }

            val part = DownloadStorageNames.directChild(parent, target.name + ".part")
            val partStat = DownloadReadAccess.stat(context, part.absolutePath)
            val directory = DownloadStaging.directory(context, task.id)
            val newTarget = DownloadStorageNames.directChild(directory, target.name)
            val newPart = DownloadStorageNames.directChild(directory, target.name + ".part")
            check(!newTarget.exists()) { "临时目录存在未确认音频" }

            if (partStat.availability == DownloadArtifactAvailability.MISSING) {
                check(task.downloadedBytes == 0L && !newPart.exists()) { "原断点文件无法确认，请检查下载目录" }
                return@withFile repository.commitLegacyMigration(task, destination, null, null, null)
            }
            check(partStat.availability == DownloadArtifactAvailability.AVAILABLE && part.isFile) { "原断点文件不可访问" }
            check(task.status != DownloadTaskStatus.CANCELLED) { "取消任务仍有旧断点文件，请先检查原目录" }
            val length = part.length()
            val modified = part.lastModified()
            check(length > 0 && task.downloadedBytes == length && task.resumeFileModified == modified &&
                (task.resumeTotalBytes ?: -1L) >= length && task.resumeQualityKey == task.qualityKey &&
                task.resumeResourceIdentity == "${task.source}:${task.songId}:${task.qualityKey}" &&
                DownloadResumePolicy.ifRangeValidator(task.resumeEtag, task.resumeLastModified) != null) {
                "原断点校验信息不完整，已保留文件，请检查原任务"
            }
            val digest = DownloadArtifactDigest.read(part.inputStream())
            check(digest.size == length && part.length() == length && part.lastModified() == modified)
            if (!newPart.exists()) {
                val temporary = Files.createTempFile(directory.toPath(), "pm-migrate-", ".tmp").toFile()
                try {
                    part.inputStream().use { input ->
                        FileOutputStream(temporary).use { output -> input.copyTo(output); output.fd.sync() }
                    }
                    check(DownloadArtifactDigest.read(temporary.inputStream()) == digest) { "断点迁移校验失败" }
                    Files.move(temporary.toPath(), newPart.toPath())
                } finally {
                    Files.deleteIfExists(temporary.toPath())
                }
            }
            check(newPart.isFile && DownloadArtifactDigest.read(newPart.inputStream()) == digest) { "私有断点文件与原记录不一致" }
            check(part.length() == length && part.lastModified() == modified &&
                DownloadArtifactDigest.read(part.inputStream()) == digest) { "原断点迁移期间发生变化" }
            val committed = repository.commitLegacyMigration(task, destination, newTarget, length, newPart.lastModified())
                ?: return@withFile null
            // Only after committing the new reference, remove the exact old copy.
            // If the old directory is revoked or changed, keep it and the old path as evidence.
            val removed = runCatching {
                check(part.length() == length && part.lastModified() == modified &&
                    DownloadArtifactDigest.read(part.inputStream()) == digest)
                Files.delete(part.toPath())
                true
            }.getOrDefault(false)
            if (removed) repository.clearLegacyMigrationSource(committed) ?: committed
            else committed
        }
    }
}
