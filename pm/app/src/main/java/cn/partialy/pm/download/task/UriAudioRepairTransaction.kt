package cn.partialy.pm.download.task

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.util.Log
import cn.partialy.pm.download.AudioFileTransaction
import cn.partialy.pm.download.AudioMetadataVerifier
import cn.partialy.pm.download.MetadataWriteResult
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadArtifactDigest
import cn.partialy.pm.download.storage.DownloadArtifactKind
import cn.partialy.pm.download.storage.DownloadDestination
import cn.partialy.pm.download.storage.DownloadPublishState
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.storage.DownloadStorageNames
import cn.partialy.pm.download.storage.DownloadStorageRegistry
import java.io.DataInputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** URI 写回仅支持可核验身份、可回读的普通文件；保存备份后才允许修改原件。 */
internal class UriAudioRepairTransaction(
    private val context: Context,
    private val repository: DownloadTaskRepository,
) {
    private val journal = repository.repairJournal
    private val root = File(context.filesDir, "download_repairs")

    fun recoverPending(reference: String? = null) {
        journal.unresolved().filter {
            reference == null || DownloadReferenceLeases.overlaps(context, reference, it.reference)
        }.forEach { record ->
            val lease = DownloadReferenceLeases.exclusive(context, listOf(record.reference)) ?: return@forEach
            lease.use {
                runCatching {
                    require(UUID.fromString(record.id).toString() == record.id)
                    val dir = DownloadStorageNames.directChild(root, record.id)
                    val backup = File(record.backup)
                    val stage = File(record.stage)
                    require(backup == DownloadStorageNames.directChild(dir, backup.name) &&
                        stage == DownloadStorageNames.directChild(dir, stage.name))
                    val original = digest(backup)
                    val repaired = digest(stage)
                    check(original.sha256 == record.originalHash && repaired.sha256 == record.repairedHash)

                    val physical = record.physicalKey
                    if (physical != null) check(DownloadReadAccess.physicalKey(context, record.reference) == physical)
                    val actual = digestReference(record.reference)
                    when {
                        actual == original -> finish(record, original, "RESTORED")
                        actual == repaired -> finish(record, repaired, "VERIFIED")
                        physical != null && matchesStagedPrefix(record.reference, stage, backup, actual.size) -> {
                            restoreUri(record.reference, physical, backup, stage, original)
                            finish(record, original, "RESTORED")
                        }
                        else -> return@runCatching
                    }
                    clean(dir, backup, stage)
                }.onFailure { Log.w(TAG, "repair recovery deferred", it) }
            }
        }
    }

    /** 下载页的自动修复仍只处理满足原有归属限制的文件。 */
    suspend fun run(task: DownloadTask, transform: suspend (File) -> MetadataWriteResult): MetadataWriteResult {
        val ref = task.finalArtifact ?: return skipped("没有可修复的文件引用")
        if (ref.kind == DownloadArtifactKind.SAF_DOCUMENT) return skipped("当前存储提供方未验证安全写回能力")
        val destination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
        val backend = DownloadStorageRegistry(context).backend(destination)
        if (backend.stat(ref).let { it.availability != DownloadArtifactAvailability.AVAILABLE || it.displayName != ref.displayName }) {
            return skipped("无法确认文件状态或名称")
        }
        if (ref.kind == DownloadArtifactKind.MEDIA_STORE) {
            val owned = context.contentResolver.query(
                Uri.parse(ref.reference), arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null,
            )?.use { it.moveToFirst() && it.getString(0) == context.packageName } == true
            if (!owned) return skipped("无法确认媒体文件归属")
        } else {
            require(destination is DownloadDestination.LegacyFile)
            require(DownloadStorageNames.directChild(File(destination.directory), ref.displayName).absolutePath == ref.reference)
        }
        val ext = ref.displayName.substringAfterLast('.', "").lowercase()
        if (ext !in REPAIR_EXTENSIONS) return skipped("当前格式不支持标签修复")
        return runEdit(ref.reference, ext, listOf(task), transform)
    }

    /** 调用者持有覆盖原件及别名的独占租约。 */
    suspend fun runEdit(
        reference: String,
        extension: String,
        managedDownloads: List<DownloadTask>,
        transform: suspend (File) -> MetadataWriteResult,
    ): MetadataWriteResult {
        if (UriRepairJournal.hasUnresolved(context, reference)) return skipped("文件存在待恢复的修复事务")
        val physical = DownloadReadAccess.physicalKey(context, reference)
            ?: return skipped("当前文件不支持稳定读写")
        val expected = managedDownloads.map { task ->
            if (task.stagingManifestJson != null || task.stagingPath != null) return skipped("保存后的清理尚未完成")
            val entry = repository.saveJournal.entries(task.id, task.attemptGeneration).singleOrNull {
                it.artifactId == "audio" && it.ref == task.finalArtifact && it.ref?.reference == reference &&
                    it.state in setOf(DownloadPublishState.COMMITTED, DownloadPublishState.CLEANED)
            } ?: return skipped("缺少文件归属校验记录")
            DownloadArtifactDigest.Value(entry.expectedSize, entry.sha256)
        }
        check(root.isDirectory || root.mkdirs())
        val dir = DownloadStorageNames.directChild(root, UUID.randomUUID().toString())
        check(dir.mkdir())
        val backup = File(dir, "original.$extension")
        val stage = File(dir, "repaired.$extension")
        var pending: UriRepairRecord? = null
        var finished = false
        try {
            File(dir, ".nomedia").createNewFile()
            DownloadReadAccess.openInput(context, reference).use { input ->
                FileOutputStream(backup).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            val original = digest(backup)
            if (expected.any { it != original }) return skipped("文件内容已变化，无法确认归属")
            check(AudioMetadataVerifier.isReadable(backup)) { "原音频无法校验" }
            backup.copyTo(stage)
            val result = transform(stage)
            if (result.status == MetadataWriteStatus.SKIPPED || result.status == MetadataWriteStatus.FAILED) return result
            check(AudioMetadataVerifier.isReadable(stage)) { "修改后的音频无法校验" }
            FileOutputStream(stage, true).use { it.fd.sync() }
            val repaired = digest(stage)
            if (repaired == original) return result

            return withContext(NonCancellable) {
                check(managedDownloads.all { task ->
                    repository.matches(task.id, task.attemptGeneration) &&
                        repository.find(task.id)?.finalArtifact == task.finalArtifact
                }) { "下载记录已变化" }
                val isUri = DownloadReadAccess.isContent(reference)
                val record = UriRepairRecord(
                    dir.name, reference, backup.absolutePath, stage.absolutePath, original.sha256, repaired.sha256,
                    "WRITING", managedDownloads.isNotEmpty(), physical.takeIf { isUri },
                )
                fun beginWrite() {
                    check(DownloadReadAccess.physicalKey(context, reference) == physical &&
                        digestReference(reference) == original) { "原文件已被其他程序修改" }
                    journal.insert(record)
                    pending = record
                }
                try {
                    beginWrite()
                    if (isUri) {
                        withWritableDescriptor(reference, physical) { fd ->
                            check(digestReference(reference) == original) { "原文件已被其他程序修改" }
                            write(fd, stage)
                        }
                        check(DownloadReadAccess.physicalKey(context, reference) == physical)
                    } else {
                        replaceFile(File(reference), stage, repaired)
                    }
                    check(digestReference(reference) == repaired) { "写回后校验失败" }
                    finish(record, repaired, "VERIFIED")
                    finished = true
                    if (!isUri) runCatching { cn.partialy.pm.utils.AudioMediaScanner.refresh(context, File(reference)) }
                    result
                } catch (error: Exception) {
                    if (pending == null) throw error
                    finished = runCatching {
                        if (isUri) {
                            restoreUri(reference, physical, backup, stage, original)
                        } else {
                            val actual = digestReference(reference)
                            if (actual != original) {
                                check(actual == repaired)
                                replaceFile(File(reference), backup, original)
                            }
                        }
                        finish(record, original, "RESTORED")
                    }.isSuccess
                    if (!finished) runCatching { journal.transition(record, "RECOVERY") }
                    Log.w(TAG, "audio edit write failed", error)
                    MetadataWriteResult(
                        MetadataWriteStatus.FAILED,
                        if (finished) "写回失败，已恢复原文件" else "写回未完成，已保留原文件备份",
                    )
                }
            }
        } finally {
            if (pending == null || finished) clean(dir, backup, stage)
        }
    }

    private fun finish(record: UriRepairRecord, digest: DownloadArtifactDigest.Value, state: String) {
        if (record.updatesDownload) repository.finishUriRepair(record, digest, state)
        else journal.transition(record, state)
    }

    private fun clean(dir: File, backup: File, stage: File) {
        listOf(backup, stage, File(dir, ".nomedia")).forEach { runCatching { it.delete() } }
        runCatching { dir.delete() }
    }

    private fun replaceFile(file: File, source: File, expected: DownloadArtifactDigest.Value) {
        AudioFileTransaction.replace(file, { copy ->
            FileOutputStream(copy).use { output ->
                source.inputStream().use { it.copyTo(output) }
                output.fd.sync()
            }
        }, { digest(it) == expected })
    }

    private fun withWritableDescriptor(reference: String, physical: String, action: (FileDescriptor) -> Unit) {
        val descriptor = context.contentResolver.openFileDescriptor(Uri.parse(reference), "rw")
            ?: error("无法打开文件进行写回")
        descriptor.use {
            val fd = it.fileDescriptor
            val stat = Os.fstat(fd)
            check(OsConstants.S_ISREG(stat.st_mode) && "inode:${stat.st_dev}:${stat.st_ino}" == physical) {
                "存储提供方未返回可安全修改的文件"
            }
            Os.lseek(fd, 0L, OsConstants.SEEK_SET)
            action(fd)
        }
    }

    private fun restoreUri(
        reference: String, physical: String, backup: File, stage: File, original: DownloadArtifactDigest.Value,
    ) {
        check(DownloadReadAccess.physicalKey(context, reference) == physical)
        if (digestReference(reference) == original) return
        withWritableDescriptor(reference, physical) { fd ->
            val actual = digestReference(reference)
            if (actual != original) {
                check(matchesStagedPrefix(reference, stage, backup, actual.size))
                write(fd, backup)
            }
        }
        check(DownloadReadAccess.physicalKey(context, reference) == physical && digestReference(reference) == original)
    }

    private fun write(fd: FileDescriptor, source: File) {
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
        return DataInputStream(DownloadReadAccess.openInput(context, reference).buffered()).use { actual ->
            DataInputStream(source.inputStream().buffered()).use { expected ->
                val received = ByteArray(64 * 1024)
                val wanted = ByteArray(received.size)
                var remaining = length
                while (remaining > 0) {
                    val count = minOf(remaining, received.size.toLong()).toInt()
                    actual.readFully(received, 0, count)
                    expected.readFully(wanted, 0, count)
                    if ((0 until count).any { received[it] != wanted[it] }) return false
                    remaining -= count
                }
                actual.read() == -1
            }
        }
    }

    private fun digestReference(reference: String) = DownloadArtifactDigest.read(DownloadReadAccess.openInput(context, reference))
    private fun matchesStagedPrefix(reference: String, stage: File, backup: File, length: Long): Boolean =
        matchesPrefix(reference, stage, length) || matchesPrefix(reference, backup, length)

    private fun digest(file: File) = DownloadArtifactDigest.read(file.inputStream())
    private fun skipped(reason: String) = MetadataWriteResult(MetadataWriteStatus.SKIPPED, reason)

    private companion object {
        const val TAG = "DownloadRepair"
        val REPAIR_EXTENSIONS = setOf("mp3", "flac", "ogg", "wav", "m4a", "wma", "aiff")
    }
}
