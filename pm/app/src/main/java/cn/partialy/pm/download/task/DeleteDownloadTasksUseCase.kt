package cn.partialy.pm.download.task

import android.content.Context
import cn.partialy.pm.model.SongType
import cn.partialy.pm.download.DownloadFileLocks
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.player.MusicController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DownloadDeletionPreview(val count: Int, val totalBytes: Long)

/** 单项、多选和清除全部共享确认统计与文件占用保护。 */
@Singleton
class DeleteDownloadTasksUseCase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: DownloadTaskRepository,
    private val musicController: MusicController,
) {
    private val deletion = Mutex()

    suspend fun preview(ids: Set<String>): DownloadDeletionPreview = withContext(Dispatchers.IO) {
        val tasks = repository.tasks.value.filter { it.id in ids }
        val seen = hashSetOf<String>()
        val bytes = tasks.mapNotNull { it.finalReference }.sumOf { ref ->
            val keys = DownloadReferenceLeases.keys(context, ref)
            if (keys.any { it in seen }) 0L else {
                seen += keys
                DownloadReadAccess.stat(context, ref).takeIf { it.availability == DownloadArtifactAvailability.AVAILABLE }?.size ?: 0L
            }
        }
        DownloadDeletionPreview(tasks.size, bytes)
    }

    suspend fun execute(ids: Set<String>, deleteFiles: Boolean): DownloadTaskRemovalResult = deletion.withLock {
        repository.removeTasks(ids.toSet(), deleteFiles) { ref ->
            val local = musicController.currentSong.value?.takeIf { it.type == SongType.LOCAL }
            (local != null && DownloadReferenceLeases.overlaps(context, local.id, ref)) ||
                (!DownloadReadAccess.isContent(ref) && runCatching {
                    DownloadFileLocks.isPlaybackReserved(File(ref))
                }.getOrDefault(true))
        }
    }
}
