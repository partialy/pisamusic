package cn.partialy.pm.download.task

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import cn.partialy.pm.download.AudioMetadataVerifier
import cn.partialy.pm.download.AudioFileTransaction
import cn.partialy.pm.download.MetadataWriteResult
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.storage.*
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * In-place repair is intentionally restricted to app-owned MediaStore files
 * with a real, seekable regular file descriptor. Unknown providers stay read-only.
 */
internal class UriAudioRepairTransaction(
    private val context: Context,
    private val repository: DownloadTaskRepository,
) {
    private val journal = repository.repairJournal

    /** On restart only finalize a fully verified old or new file; never overwrite uncertain bytes. */
    fun recoverPending(reference: String? = null) {
        journal.unresolved().filter { reference == null || it.reference == reference }.forEach { record ->
            val lease = DownloadReferenceLeases.exclusive(context, listOf(record.reference)) ?: return@forEach
            lease.use {
                runCatching {
                    val root = File(context.filesDir, "download_repairs")
                    require(UUID.fromString(record.id).toString() == record.id)
                    val dir = DownloadStorageNames.directChild(root, record.id)
                    val backup = File(record.backup)
                    val stage = File(record.stage)
                    require(backup == DownloadStorageNames.directChild(dir, backup.name) &&
                        stage == DownloadStorageNames.directChild(dir, stage.name))
                    val original = digest(backup)
                    val repaired = digest(stage)
                    check(original.sha256 == record.originalHash && repaired.sha256 == record.repairedHash)
                    val actual = DownloadArtifactDigest.read(DownloadReadAccess.openInput(context, record.reference))
                    val state = when (actual) {
                        original -> "RESTORED"
                        repaired -> "VERIFIED"
                        else -> return@runCatching
                    }
                    repository.finishUriRepair(record, actual, state)
                    listOf(backup, stage, DownloadStorageNames.directChild(dir, ".nomedia")).forEach { it.delete() }
                    dir.delete()
                }.onFailure { android.util.Log.w("DownloadRepair", "repair recovery deferred", it) }
            }
        }
    }

    suspend fun run(task: DownloadTask, transform: suspend (File) -> MetadataWriteResult): MetadataWriteResult {
        val ref = task.finalArtifact ?: return skipped("没有可修复的文件引用")
        if (task.stagingManifestJson != null || task.stagingPath != null) return skipped("保存后的清理尚未完成，请稍后重试")
        if (ref.kind == DownloadArtifactKind.SAF_DOCUMENT) return skipped("当前存储提供方未验证安全写回能力")
        val uri = Uri.parse(ref.reference)
        val resolver = context.contentResolver
        val destination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
        val backend = DownloadStorageRegistry(context).backend(destination)
        if (backend.stat(ref).let { it.availability != DownloadArtifactAvailability.AVAILABLE || it.displayName != ref.displayName }) {
            return skipped("无法确认文件状态或名称")
        }
        if (ref.kind == DownloadArtifactKind.MEDIA_STORE) {
            val owned = resolver.query(uri, arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)
                ?.use { it.moveToFirst() && it.getString(0) == context.packageName } == true
            if (!owned) return skipped("无法确认媒体文件归属")
        } else {
            require(destination is DownloadDestination.LegacyFile)
            val original = DownloadStorageNames.directChild(File(destination.directory), ref.displayName)
            require(original.absolutePath == ref.reference) { "兼容模式文件路径越界" }
        }
        if (UriRepairJournal.hasUnresolved(context, ref.reference)) return skipped("文件存在待恢复的修复事务")
        val physical = DownloadReadAccess.physicalKey(context, ref.reference)
            ?: return skipped("当前文件不支持稳定读写")
        val ext = ref.displayName.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("mp3", "flac", "ogg", "wav", "m4a", "wma", "aiff")) return skipped("当前格式不支持标签修复")
        val entry = repository.saveJournal.entries(task.id, task.attemptGeneration).singleOrNull {
            it.artifactId == "audio" && it.ref == ref && it.state in setOf(DownloadPublishState.COMMITTED, DownloadPublishState.CLEANED)
        } ?: return skipped("缺少文件归属校验记录")
        val root = File(context.filesDir, "download_repairs")
        check(root.isDirectory || root.mkdirs())
        val directory = DownloadStorageNames.directChild(root, UUID.randomUUID().toString())
        check(directory.mkdir())
        File(directory, ".nomedia").createNewFile()
        val backup = File(directory, "original.$ext")
        val stage = File(directory, "repaired.$ext")
        var record: UriRepairRecord? = null
        var safeToClean = false
        try {
            DownloadReadAccess.openInput(context, ref.reference).use { input ->
                FileOutputStream(backup).use { output -> input.copyTo(output); output.fd.sync() }
            }
            val original = digest(backup)
            if (original != DownloadArtifactDigest.Value(entry.expectedSize, entry.sha256)) {
                safeToClean = true
                return skipped("文件内容已变化，无法确认归属")
            }
            check(AudioMetadataVerifier.isReadable(backup)) { "原音频无法校验" }
            backup.inputStream().use { input -> FileOutputStream(stage).use { output -> input.copyTo(output); output.fd.sync() } }
            val result = transform(stage)
            if (result.status == MetadataWriteStatus.SKIPPED || result.status == MetadataWriteStatus.FAILED) {
                safeToClean = true
                return result
            }
            check(AudioMetadataVerifier.isReadable(stage)) { "修复后的音频无法校验" }
            FileOutputStream(stage, true).use { it.fd.sync() }
            val repaired = digest(stage)
            if (repaired == original) { safeToClean = true; return result }

            return withContext(NonCancellable) {
                check(repository.matches(task.id, task.attemptGeneration) &&
                    repository.find(task.id)?.finalArtifact == ref) { "下载记录已变化" }
                if (ref.kind == DownloadArtifactKind.LEGACY_FILE) {
                    val file = File(ref.reference)
                    val pending = UriRepairRecord(directory.name, ref.reference, backup.absolutePath,
                        stage.absolutePath, original.sha256, repaired.sha256, "WRITING")
                    check(digest(file) == original && DownloadReadAccess.physicalKey(context, ref.reference) == physical) {
                        "原文件已被其他程序修改"
                    }
                    journal.insert(pending)
                    record = pending
                    try {
                        AudioFileTransaction.replace(file, { copy ->
                            stage.inputStream().use { input -> FileOutputStream(copy).use { output ->
                                input.copyTo(output)
                                output.fd.sync()
                            } }
                        }, { digest(it) == repaired })
                        check(digest(file) == repaired)
                        repository.finishUriRepair(pending, repaired, "VERIFIED")
                        safeToClean = true
                        runCatching { cn.partialy.pm.utils.AudioMediaScanner.refresh(context, file) }
                        return@withContext result
                    } catch (error: Exception) {
                        val restored = runCatching {
                            if (digest(file) != original) return@runCatching false
                            repository.finishUriRepair(pending, original, "RESTORED")
                            true
                        }.getOrDefault(false)
                        if (!restored) runCatching { journal.transition(pending, "RECOVERY") }
                        safeToClean = restored
                        return@withContext MetadataWriteResult(MetadataWriteStatus.FAILED,
                            if (restored) "修复失败，已恢复原文件" else "修复未完成，已保留原文件备份，暂不可播放")
                    }
                }
                resolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                    val fd = descriptor.fileDescriptor
                    val stat = Os.fstat(fd)
                    check(OsConstants.S_ISREG(stat.st_mode) && "inode:${stat.st_dev}:${stat.st_ino}" == physical) { "媒体文件身份变化" }
                    Os.lseek(fd, 0L, OsConstants.SEEK_SET)
                    check(DownloadArtifactDigest.read(DownloadReadAccess.openInput(context, ref.reference)) == original) {
                        "原文件已被其他程序修改"
                    }
                    val pending = UriRepairRecord(directory.name, ref.reference, backup.absolutePath,
                        stage.absolutePath, original.sha256, repaired.sha256, "WRITING")
                    journal.insert(pending)
                    record = pending
                    try {
                        write(fd, stage)
                        check(DownloadReadAccess.physicalKey(context, ref.reference) == physical &&
                            DownloadArtifactDigest.read(DownloadReadAccess.openInput(context, ref.reference)) == repaired) {
                            "写回后校验失败"
                        }
                        repository.finishUriRepair(pending, repaired, "VERIFIED")
                        safeToClean = true
                        result
                    } catch (error: Exception) {
                        // Only restore if the same object still contains our exact incomplete
                        // write (or the complete original). Never overwrite an unknown change.
                        val restored = runCatching {
                            check(DownloadReadAccess.physicalKey(context, ref.reference) == physical)
                            val actual = DownloadArtifactDigest.read(DownloadReadAccess.openInput(context, ref.reference))
                            if (actual != original) {
                                check(matchesPrefix(ref.reference, stage, actual.size))
                                write(fd, backup)
                                check(DownloadArtifactDigest.read(DownloadReadAccess.openInput(context, ref.reference)) == original)
                            }
                            repository.finishUriRepair(pending, original, "RESTORED")
                            true
                        }.getOrDefault(false)
                        if (!restored) runCatching { journal.transition(pending, "RECOVERY") }
                        safeToClean = restored
                        MetadataWriteResult(MetadataWriteStatus.FAILED,
                            if (restored) "修复失败，已恢复原文件" else "修复未完成，已保留原文件备份，暂不可播放")
                    }
                } ?: error("无法打开媒体文件进行修复")
            }
        } finally {
            if (safeToClean || record == null) {
                // Delete only the two private files created by this transaction.
                listOf(backup, stage, File(directory, ".nomedia")).forEach { runCatching { it.delete() } }
                runCatching { directory.delete() }
            }
        }
    }

    private fun write(fd: java.io.FileDescriptor, source: File) {
        Os.lseek(fd, 0L, OsConstants.SEEK_SET)
        Os.ftruncate(fd, 0L)
        val buffer = ByteArray(64 * 1024)
        source.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                var offset = 0
                while (offset < read) {
                    val written = Os.write(fd, buffer, offset, read - offset)
                    check(written > 0)
                    offset += written
                }
            }
        }
        Os.fsync(fd)
    }

    private fun matchesPrefix(reference: String, source: File, length: Long): Boolean {
        if (length < 0 || length > source.length()) return false
        return DownloadReadAccess.openInput(context, reference).buffered().use { actual ->
            source.inputStream().buffered().use { expected ->
                val a = ByteArray(64 * 1024); val b = ByteArray(a.size)
                var left = length
                while (left > 0) {
                    val n = minOf(left, a.size.toLong()).toInt()
                    java.io.DataInputStream(actual).readFully(a, 0, n)
                    java.io.DataInputStream(expected).readFully(b, 0, n)
                    if ((0 until n).any { a[it] != b[it] }) return false
                    left -= n
                }
                actual.read() == -1
            }
        }
    }

    private fun digest(file: File) = DownloadArtifactDigest.read(file.inputStream())
    private fun skipped(reason: String) = MetadataWriteResult(MetadataWriteStatus.SKIPPED, reason)
}
