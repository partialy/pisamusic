package cn.partialy.pm.ui.download

import cn.partialy.pm.R
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStatusTagBinderTest {

    private fun task(
        status: DownloadTaskStatus,
        metadataStatus: MetadataWriteStatus = MetadataWriteStatus.SUCCESS,
    ) = DownloadTask(
        id = "t-$status-$metadataStatus",
        songId = "s1",
        source = SongType.KG,
        title = "晴天",
        artist = "周杰伦",
        album = "叶惠美",
        coverUrl = "",
        qualityKey = "kg:flac",
        fileName = "周杰伦 - 晴天.flac",
        targetPath = "/tmp/a.flac",
        sidecarPaths = emptyList(),
        status = status,
        progress = if (status == DownloadTaskStatus.COMPLETED) 100 else 42,
        downloadedBytes = 1024L,
        totalBytes = 2048L,
        errorMessage = null,
        createdAt = 1L,
        updatedAt = 2L,
        completedAt = if (status == DownloadTaskStatus.COMPLETED) 3L else null,
        metadataStatus = metadataStatus,
    )

    @Test
    fun normalCompletedTaskHidesStatusBadge() {
        val completed = task(DownloadTaskStatus.COMPLETED, MetadataWriteStatus.SUCCESS)
        assertFalse(DownloadStatusTagBinder.shouldShowBadge(completed, null))
        assertFalse(DownloadStatusTagBinder.shouldShowBadge(completed, DownloadArtifactAvailability.AVAILABLE))
        assertEquals(
            R.string.download_management_status_completed,
            DownloadStatusTagBinder.labelRes(completed, DownloadArtifactAvailability.AVAILABLE),
        )

        val skippedMeta = task(DownloadTaskStatus.COMPLETED, MetadataWriteStatus.SKIPPED)
        assertFalse(DownloadStatusTagBinder.shouldShowBadge(skippedMeta, DownloadArtifactAvailability.AVAILABLE))
    }

    @Test
    fun activeTasksNeverShowTerminalStatusBadge() {
        val activeStatuses = DownloadTaskStatus.entries.filter { !it.isTerminal }
        activeStatuses.forEach { status ->
            val current = task(status, MetadataWriteStatus.FAILED)
            assertFalse("Expected $status to hide terminal badge", DownloadStatusTagBinder.shouldShowBadge(current, DownloadArtifactAvailability.MISSING))
        }
    }

    @Test
    fun completedAvailabilityAnomaliesShowExpectedBadgeAndColor() {
        val completed = task(DownloadTaskStatus.COMPLETED, MetadataWriteStatus.SUCCESS)

        val cases = listOf(
            Triple(DownloadArtifactAvailability.MISSING, R.string.download_row_missing, R.color.download_status_error),
            Triple(DownloadArtifactAvailability.PERMISSION_REQUIRED, R.string.download_row_permission, R.color.download_status_warn),
            Triple(DownloadArtifactAvailability.VOLUME_UNAVAILABLE, R.string.download_row_volume_unavailable, R.color.download_status_warn),
            Triple(DownloadArtifactAvailability.UNREADABLE, R.string.download_row_unavailable, R.color.download_status_warn),
            Triple(DownloadArtifactAvailability.UNKNOWN, R.string.download_row_unavailable, R.color.download_status_warn),
        )

        cases.forEach { (availability, expectedLabel, expectedColor) ->
            assertTrue(DownloadStatusTagBinder.shouldShowBadge(completed, availability))
            val label = DownloadStatusTagBinder.labelRes(completed, availability)
            assertEquals(expectedLabel, label)
            assertEquals(expectedColor, DownloadStatusTagBinder.badgeColorRes(label))
        }
    }

    @Test
    fun completedRepairableMetadataShowsRepairBadgeWhenFileAvailable() {
        val repairable = listOf(
            MetadataWriteStatus.PARTIAL,
            MetadataWriteStatus.FAILED,
            MetadataWriteStatus.PENDING,
            MetadataWriteStatus.INTERRUPTED,
        )
        repairable.forEach { meta ->
            val t = task(DownloadTaskStatus.COMPLETED, meta)
            assertTrue(DownloadStatusTagBinder.shouldShowBadge(t, DownloadArtifactAvailability.AVAILABLE))
            assertEquals(R.string.download_row_repair, DownloadStatusTagBinder.labelRes(t, DownloadArtifactAvailability.AVAILABLE))
            assertEquals(R.color.download_status_warn, DownloadStatusTagBinder.badgeColorRes(R.string.download_row_repair))
            // 文件缺失优先级高于待修复
            assertEquals(R.string.download_row_missing, DownloadStatusTagBinder.labelRes(t, DownloadArtifactAvailability.MISSING))
        }
    }

    @Test
    fun failedAndCancelledAlwaysShowBadge() {
        val failed = task(DownloadTaskStatus.FAILED, MetadataWriteStatus.SKIPPED)
        assertTrue(DownloadStatusTagBinder.shouldShowBadge(failed, null))
        assertEquals(R.string.download_management_status_failed, DownloadStatusTagBinder.labelRes(failed, null))
        assertEquals(R.color.download_status_error, DownloadStatusTagBinder.badgeColorRes(R.string.download_management_status_failed))

        val cancelled = task(DownloadTaskStatus.CANCELLED, MetadataWriteStatus.SKIPPED)
        assertTrue(DownloadStatusTagBinder.shouldShowBadge(cancelled, null))
        assertEquals(R.string.download_management_status_cancelled, DownloadStatusTagBinder.labelRes(cancelled, null))
        assertEquals(R.color.search_text_secondary, DownloadStatusTagBinder.badgeColorRes(R.string.download_management_status_cancelled))
    }

    @Test
    fun qualityTierColorsMatchLocalBadgeScale() {
        assertEquals(R.color.pm_local_badge_mp3, DownloadStatusTagBinder.qualityColorRes("128"))
        assertEquals(R.color.pm_local_badge_mp3, DownloadStatusTagBinder.qualityColorRes("320"))
        assertEquals(R.color.pm_local_badge_flac, DownloadStatusTagBinder.qualityColorRes("FLAC"))
        assertEquals(R.color.pm_local_badge_flac, DownloadStatusTagBinder.qualityColorRes("LOSSLESS"))
        assertEquals(R.color.pm_local_badge_hires, DownloadStatusTagBinder.qualityColorRes("HI-RES"))
        assertEquals(R.color.pm_local_badge_hires, DownloadStatusTagBinder.qualityColorRes("SKY"))
        assertEquals(R.color.pm_local_badge_32bit, DownloadStatusTagBinder.qualityColorRes("MASTER"))
        assertEquals(R.color.pm_local_badge_32bit, DownloadStatusTagBinder.qualityColorRes("ATMOS"))
    }

    @Test
    fun progressBackgroundModeResolvesPerTaskStatus() {
        assertEquals(
            DownloadProgressBackgroundDrawable.VisualMode.NONE,
            DownloadProgressBackgroundDrawable.resolveMode(DownloadTaskStatus.COMPLETED, unknownLength = false),
        )
        assertEquals(
            DownloadProgressBackgroundDrawable.VisualMode.DOWNLOADING,
            DownloadProgressBackgroundDrawable.resolveMode(DownloadTaskStatus.DOWNLOADING, unknownLength = false),
        )
        assertEquals(
            DownloadProgressBackgroundDrawable.VisualMode.INDETERMINATE,
            DownloadProgressBackgroundDrawable.resolveMode(DownloadTaskStatus.DOWNLOADING, unknownLength = true),
        )
        assertEquals(
            DownloadProgressBackgroundDrawable.VisualMode.PAUSED,
            DownloadProgressBackgroundDrawable.resolveMode(DownloadTaskStatus.PAUSED, unknownLength = false),
        )
        assertEquals(
            DownloadProgressBackgroundDrawable.VisualMode.SAVE_FAILED,
            DownloadProgressBackgroundDrawable.resolveMode(DownloadTaskStatus.SAVE_FAILED, unknownLength = false),
        )
        assertEquals(
            DownloadProgressBackgroundDrawable.VisualMode.INDETERMINATE,
            DownloadProgressBackgroundDrawable.resolveMode(DownloadTaskStatus.PROCESSING, unknownLength = false),
        )
    }
}
