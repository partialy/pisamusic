package cn.partialy.pm.download.task

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import cn.partialy.pm.download.storage.*
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.download.DownloadTaskFileReader
import cn.partialy.pm.utils.DownloadPathManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Shared source for local downloaded music and the player's downloaded fallback list. IO only. */
@Singleton
class DownloadedMusicCatalog @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: DownloadTaskRepository,
) {
    internal val completedChanges = repository.observeTaskSnapshot().map { tasks ->
        tasks.filter { it.status == DownloadTaskStatus.COMPLETED }
    }.distinctUntilChanged()

    internal fun currentTaskSnapshot() = repository.currentTaskSnapshot()

    internal fun currentCompletedSignature(): List<Pair<String, String?>>? {
        val tasks = repository.currentTaskSnapshot() ?: return null
        return tasks.asSequence()
            .filter { it.status == DownloadTaskStatus.COMPLETED && it.finalReference != null }
            .sortedBy { it.createdAt }
            .map { it.id to it.finalReference }
            .toList()
    }

    internal suspend fun completedTasks(taskIds: Set<String>? = null): List<DownloadTask> {
        repository.awaitTaskSnapshot()
        return repository.tasks.value.filter { task ->
            task.status == DownloadTaskStatus.COMPLETED && task.finalReference != null &&
                (taskIds == null || task.id in taskIds)
        }
    }

    internal fun isCurrentFile(taskId: String, reference: String): Boolean =
        repository.find(taskId)?.let { task ->
            task.status == DownloadTaskStatus.COMPLETED && task.finalReference == reference
        } == true && !UriRepairJournal.hasUnresolved(context, reference)

    fun load(): List<SongInfo> {
        val tasks = repository.tasks.value
        val result = mutableListOf<SongInfo>()
        val keys = hashSetOf<String>()
        val physicalKeys = hashSetOf<String>()
        val unfinished = hashSetOf<String>()
        val unfinishedPhysical = hashSetOf<String>()
        fun hide(reference: String) {
            unfinished += DownloadReadAccess.referenceKey(context, reference)
            DownloadReadAccess.physicalKey(context, reference)?.let(unfinishedPhysical::add)
        }
        tasks.filter { !it.status.isTerminal }.forEach { task ->
            task.workPath?.let {
                hide(it)
                if (!DownloadReadAccess.isContent(it)) hide(it + ".stage." + File(it).extension)
            }
        }
        // Includes published audio of an incomplete group, even if the process was killed.
        val pending = repository.uncommittedDownloadArtifacts()
        pending.mapNotNull { it.ref?.reference }.forEach(::hide)
        val blockedNames = pending.map { it.destination to it.temporaryName }.toSet()
        val blockedFinalNames = pending.filter {
            it.state in setOf(DownloadPublishState.PUBLISHING, DownloadPublishState.PUBLISHED, DownloadPublishState.UNKNOWN)
        }.map { it.destination to it.expectedName }.toSet()
        fun add(reference: String, read: () -> SongInfo?) {
            val key = DownloadReadAccess.referenceKey(context, reference)
            if (key in keys || key in unfinished) return
            val physical = DownloadReadAccess.physicalKey(context, reference)
            if (physical != null && (physical in physicalKeys || physical in unfinishedPhysical)) return
            val song = read() ?: return
            keys += key
            physical?.let(physicalKeys::add)
            result += song
        }

        // Historic completed tasks remain visible when the configured directory changes.
        tasks.filter { it.status == DownloadTaskStatus.COMPLETED }.forEach { task ->
            val reference = task.finalReference ?: return@forEach
            add(reference) { DownloadTaskFileReader.readBlocking(context, task).takeIf { it.readable }?.song }
        }
        val destination = runCatching { DownloadPathManager.getDestination(context) }.getOrNull()
        if (destination != null) {
            scan(destination).forEach { item ->
                if ((destination to item.name) in blockedNames || (destination to item.name) in blockedFinalNames) return@forEach
                if (item.name.matches(Regex("pm-(stage|probe)-[0-9a-fA-F-]{36}(-verified)?\\..+"))) return@forEach
                add(item.reference) { DownloadTaskFileReader.readScanned(context, item.reference, item.name) }
            }
        }
        return result.sortedBy { it.name }
    }

    private data class Entry(val reference: String, val name: String)
    private val audioExtensions = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "ape", "wma", "aiff", "aif")
    private fun isAudio(name: String) = name.substringAfterLast('.', "").lowercase() in audioExtensions

    private fun scan(destination: DownloadDestination): List<Entry> = when (destination) {
        DownloadDestination.MediaStoreDefault -> {
            // File scan preserves currently readable older unindexed/manual files; the media
            // collections cover scoped-storage-visible files. Identity checks remove real aliases.
            scanFile(File(DownloadPathManager.getDefaultPath())) +
                scanMedia(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)) +
                scanMedia(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY))
        }
        is DownloadDestination.LegacyFile -> scanFile(File(destination.directory))
        is DownloadDestination.SafTree -> scanSaf(Uri.parse(destination.treeUri))
    }

    private fun scanFile(directory: File): List<Entry> = runCatching {
        if (!directory.isAbsolute) return@runCatching emptyList()
        directory.listFiles().orEmpty().filter { it.isFile && it.canRead() && isAudio(it.name) }
            .map { Entry(it.absolutePath, it.name) }
    }.getOrDefault(emptyList())

    private fun scanMedia(collection: Uri): List<Entry> = runCatching {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        context.contentResolver.query(collection, columns,
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.IS_PENDING}=0",
            arrayOf("Download/Pisa Music/"), null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (isAudio(name)) add(Entry(ContentUris.withAppendedId(collection, cursor.getLong(0)).toString(), name))
                }
            }
        }.orEmpty()
    }.getOrDefault(emptyList())

    private fun scanSaf(tree: Uri): List<Entry> = runCatching {
        val parent = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS)
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (!isAudio(name) || cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR ||
                        cursor.getInt(3) and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT != 0) continue
                    add(Entry(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)).toString(), name))
                }
            }
        }.orEmpty()
    }.getOrDefault(emptyList())
}
