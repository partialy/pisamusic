package cn.partialy.pm.ui.download

import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadManagementStateTest {

    private fun task(
        id: String,
        title: String,
        artist: String,
        status: DownloadTaskStatus,
        fileName: String? = "$artist - $title.flac",
    ) = DownloadTask(
        id = id,
        songId = "song-$id",
        source = SongType.WY,
        title = title,
        artist = artist,
        album = null,
        coverUrl = "",
        qualityKey = "wy-level:lossless",
        fileName = fileName,
        targetPath = "/music/$id.flac",
        sidecarPaths = emptyList(),
        status = status,
        progress = 50,
        downloadedBytes = 500L,
        totalBytes = 1000L,
        errorMessage = null,
        createdAt = 1L,
        updatedAt = 2L,
        completedAt = if (status == DownloadTaskStatus.COMPLETED) 3L else null,
    )

    @Test
    fun activeSummaryCountsEachPhaseAndCapabilities() {
        val state = DownloadManagementState(
            tasks = listOf(
                task("1", "富士山下", "陈奕迅", DownloadTaskStatus.DOWNLOADING),
                task("2", "七里香", "周杰伦", DownloadTaskStatus.PROCESSING),
                task("3", "搁浅", "周杰伦", DownloadTaskStatus.QUEUED),
                task("4", "夜的第七章", "周杰伦", DownloadTaskStatus.PAUSED),
                task("5", "青花瓷", "周杰伦", DownloadTaskStatus.SAVE_FAILED),
                task("6", "晴天", "周杰伦", DownloadTaskStatus.COMPLETED),
                task("7", "平凡之路", "朴树", DownloadTaskStatus.FAILED),
                task("8", "理想三旬", "陈鸿宇", DownloadTaskStatus.CANCELLED),
            ),
        )

        assertEquals(5, state.activeCount)
        assertEquals(3, state.completedCount)
        assertEquals(1, state.playableCandidateCount)

        val summary = state.activeSummary
        assertEquals(5, summary.total)
        assertEquals(2, summary.runningCount)
        assertEquals(1, summary.queuedCount)
        assertEquals(1, summary.pausedCount)
        assertEquals(1, summary.saveFailedCount)
        assertTrue(summary.canPauseAny)
        assertTrue(summary.canResumeAny)
    }

    @Test
    fun activeSummaryDisablesPauseResumeWhenOnlySaveFailedRemains() {
        val state = DownloadManagementState(
            tasks = listOf(
                task("5", "青花瓷", "周杰伦", DownloadTaskStatus.SAVE_FAILED),
                task("6", "晴天", "周杰伦", DownloadTaskStatus.COMPLETED),
            ),
        )
        val summary = state.activeSummary
        assertEquals(1, summary.total)
        assertEquals(0, summary.runningCount)
        assertEquals(1, summary.saveFailedCount)
        assertFalse(summary.canPauseAny)
        assertFalse(summary.canResumeAny)
    }

    @Test
    fun visibleTasksFiltersOnlyCompletedPageAndPreservesHiddenSelections() {
        val t1 = task("a1", "富士山下", "陈奕迅", DownloadTaskStatus.DOWNLOADING)
        val d1 = task("d1", "晴天", "周杰伦", DownloadTaskStatus.COMPLETED)
        val d2 = task("d2", "十年", "陈奕迅", DownloadTaskStatus.COMPLETED)
        val d3 = task("d3", "稻香", "周杰伦", DownloadTaskStatus.FAILED, fileName = "jay_daoxiang.mp3")

        val state = DownloadManagementState(
            tasks = listOf(t1, d1, d2, d3),
            page = 1,
            query = "周杰伦",
            searchOpen = true,
            editing = true,
            selections = listOf(emptySet(), setOf("d1", "d2")),
        )

        // 下载中页面不受搜索词过滤
        assertEquals(listOf("a1"), state.visibleTasks(0).map { it.id })
        // 已完成页面按歌名/歌手/文件名过滤
        assertEquals(listOf("d1", "d3"), state.visibleTasks(1).map { it.id })
        // 过滤外的 d2 依然保留在 selection 集合中
        assertEquals(setOf("d1", "d2"), state.selection)

        // 文件名匹配
        val byFileName = state.copy(query = "daoxiang")
        assertEquals(listOf("d3"), byFileName.visibleTasks(1).map { it.id })
    }
}
