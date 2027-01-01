package cn.partialy.pm.ui.local

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import cn.partialy.pm.download.DownloadFileLocks
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.UriRepairJournal
import cn.partialy.pm.player.MusicController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

internal enum class LocalSongRemovalResult { REMOVED, FILES_REMOVED, FILES_PARTIAL, CANCELLED, FILES_FAILED, FAILED }

/** 处理导入的音频，已有下载归属的文件由下载删除事务处理。 */
class LocalSongFileDeletion @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val downloadTasks: DownloadTaskRepository,
    private val musicController: MusicController,
) {
    internal fun isAvailable(reference: String): Boolean =
        DownloadReadAccess.stat(context, reference).availability == DownloadArtifactAvailability.AVAILABLE

    internal suspend fun removeImported(
        reference: String,
        confirm: suspend (IntentSender) -> Boolean,
    ): LocalSongRemovalResult {
        val lease = DownloadReferenceLeases.exclusive(context, listOf(reference))
            ?: return LocalSongRemovalResult.FILES_FAILED
        return lease.use {
            val keys = DownloadReferenceLeases.keys(context, reference)
            val inUse = musicController.currentLocalPlaybackReference?.let {
                DownloadReferenceLeases.keys(context, it).any(keys::contains)
            } == true
            if (inUse || UriRepairJournal.hasUnresolved(context, reference) || hasDownloadOwner(keys)) {
                return@use LocalSongRemovalResult.FILES_FAILED
            }
            if (DownloadReadAccess.isContent(reference)) removeUri(Uri.parse(reference), confirm)
            else removePath(reference)
        }
    }

    private fun hasDownloadOwner(keys: Set<String>): Boolean {
        val references = downloadTasks.tasks.value.asSequence().flatMap { task ->
            (listOfNotNull(task.finalReference, task.workPath) + task.sidecarPaths +
                task.finalSidecars.map { it.reference }).asSequence()
        } + downloadTasks.uncommittedDownloadArtifacts().asSequence().mapNotNull { it.ref?.reference }
        return references.any { DownloadReferenceLeases.keys(context, it).any(keys::contains) }
    }

    private fun removePath(reference: String): LocalSongRemovalResult {
        val file = File(reference)
        val parent = file.parentFile?.takeIf { file.isAbsolute } ?: return LocalSongRemovalResult.FILES_FAILED
        val target = File(parent.canonicalFile, file.name)
        return DownloadFileLocks.withFile(target) {
            if (target.canonicalFile != target || !target.isFile || DownloadFileLocks.isPlaybackReserved(target)) {
                LocalSongRemovalResult.FILES_FAILED
            } else {
                fileResult(target.delete())
            }
        }
    }

    private suspend fun removeUri(uri: Uri, confirm: suspend (IntentSender) -> Boolean): LocalSongRemovalResult {
        val resolver = context.contentResolver
        val mediaUri = when {
            uri.authority == MediaStore.AUTHORITY -> uri
            DocumentsContract.isDocumentUri(context, uri) -> {
                if (runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)) {
                    return LocalSongRemovalResult.FILES_REMOVED
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.getMediaUri(context, uri) else null
            }
            else -> null
        } ?: return LocalSongRemovalResult.FILES_FAILED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sender = MediaStore.createDeleteRequest(resolver, listOf(mediaUri)).intentSender
            return if (confirm(sender)) LocalSongRemovalResult.FILES_REMOVED else LocalSongRemovalResult.CANCELLED
        }
        return try {
            fileResult(resolver.delete(mediaUri, null, null) > 0)
        } catch (error: RecoverableSecurityException) {
            if (!confirm(error.userAction.actionIntent.intentSender)) LocalSongRemovalResult.CANCELLED
            else fileResult(resolver.delete(mediaUri, null, null) > 0)
        }
    }

    private fun fileResult(deleted: Boolean) =
        if (deleted) LocalSongRemovalResult.FILES_REMOVED else LocalSongRemovalResult.FILES_FAILED
}
