package cn.partialy.pm.download

import cn.partialy.pm.R
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.download.DownloadStatusTagBinder
import org.junit.Assert.*
import org.junit.Test

class DownloadReferenceStateTest {
    private fun task() = DownloadTask(
        id = "task", songId = "song", source = SongType.KG,
        title = "歌曲", artist = "歌手", album = null, coverUrl = "", qualityKey = "auto",
        fileName = "song.mp3", targetPath = "/storage/emulated/0/Download/song.mp3",
        sidecarPaths = emptyList(), status = DownloadTaskStatus.COMPLETED, progress = 100,
        downloadedBytes = 100L, totalBytes = 100L, errorMessage = null,
        createdAt = 1L, updatedAt = 2L, completedAt = 2L,
    )

    @Test fun missingAndAccessFailureHaveDifferentLabels() {
        val task = task()
        assertEquals(R.string.download_row_missing, DownloadStatusTagBinder.labelRes(task, DownloadArtifactAvailability.MISSING))
        assertEquals(R.string.download_row_permission, DownloadStatusTagBinder.labelRes(task, DownloadArtifactAvailability.PERMISSION_REQUIRED))
        assertEquals(R.string.download_row_volume_unavailable, DownloadStatusTagBinder.labelRes(task, DownloadArtifactAvailability.VOLUME_UNAVAILABLE))
        assertEquals(R.string.download_row_unavailable, DownloadStatusTagBinder.labelRes(task, DownloadArtifactAvailability.UNKNOWN))
        assertEquals(R.string.download_management_status_completed, DownloadStatusTagBinder.labelRes(task, DownloadArtifactAvailability.AVAILABLE))
    }

    @Test fun stagingNeverBecomesPlayableReference() {
        val legacy = task()
        assertEquals(legacy.targetPath, legacy.finalReference)
        val staged = legacy.copy(targetPath = null, destinationSnapshotJson = "new storage",
            stagingPath = "/app-private/download_tasks/task/song.mp3", status = DownloadTaskStatus.SAVING)
        assertEquals(staged.stagingPath, staged.workPath)
        assertNull(staged.finalReference)
        assertNull(staged.finalArtifact)
    }
}
