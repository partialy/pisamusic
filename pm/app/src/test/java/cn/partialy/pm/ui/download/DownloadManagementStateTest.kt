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
            sections = DownloadTaskSections.from(listOf(
                task("1", "富士山下", "陈奕迅", DownloadTaskStatus.DOWNLOADING),
                task("2", "七里香", "周杰伦", DownloadTaskStatus.PROCESSING),
                task("3", "搁浅", "周杰伦", DownloadTaskStatus.QUEUED),
                task("4", "夜的第七章", "周杰伦", DownloadTaskStatus.PAUSED),
                task("5", "青花瓷", "周杰伦", DownloadTaskStatus.SAVE_FAILED),
                task("6", "晴天", "周杰伦", DownloadTaskStatus.COMPLETED),
                task("7", "平凡之路", "朴树", DownloadTaskStatus.FAILED),
                task("8", "理想三旬", "陈鸿宇", DownloadTaskStatus.CANCELLED),
            )),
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
            sections = DownloadTaskSections.from(listOf(
                task("5", "青花瓷", "周杰伦", DownloadTaskStatus.SAVE_FAILED),
                task("6", "晴天", "周杰伦", DownloadTaskStatus.COMPLETED),
            )),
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

        val sections = DownloadTaskSections.from(listOf(t1, d1, d2, d3))
        val state = DownloadManagementState(
            sections = sections,
            historyPage = DownloadHistoryPage.from(
                "周杰伦", DownloadTaskSections.filterHistory(sections.history, "周杰伦"), 30,
            ),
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
        val byFileName = state.copy(
            query = "daoxiang",
            historyPage = DownloadHistoryPage.from(
                "daoxiang", DownloadTaskSections.filterHistory(sections.history, "daoxiang"), 30,
            ),
        )
        assertEquals(listOf("d3"), byFileName.visibleTasks(1).map { it.id })
    }

    @Test
    fun historyShowsThirtyAndAppendsWithoutTruncatingBatchActionsOrTotals() {
        val history = (1..75).map { i ->
            task("$i", "歌曲 $i", "歌手", DownloadTaskStatus.COMPLETED)
        }
        val sections = DownloadTaskSections.from(history)
        val first = DownloadManagementState(
            sections = sections,
            historyPage = DownloadHistoryPage.from("", sections.history, 30),
            page = 1,
        )
        val second = first.copy(historyPage = DownloadHistoryPage.from("", history, 60))
        val last = first.copy(historyPage = DownloadHistoryPage.from("", history, 90))

        assertEquals(history.take(30), first.displayedTasks(1))
        assertEquals(history.take(60), second.displayedTasks(1))
        assertEquals(history, last.displayedTasks(1))
        assertTrue(first.historyPage.hasMore)
        assertFalse(last.historyPage.hasMore)
        assertEquals(75, first.completedCount)
        assertEquals(history, first.visibleTasks(1))
    }

    @Test
    fun historyFiltersBeforePagingAndDiscardsResultsFromPreviousQuery() {
        val history = (1..65).map { i -> task(
            "$i", "歌曲 $i", if (i <= 30) "甲" else "乙", DownloadTaskStatus.COMPLETED,
        ) }
        val sections = DownloadTaskSections.from(history)
        val matches = DownloadTaskSections.filterHistory(sections.history, "乙")
        val state = DownloadManagementState(
            sections = sections,
            historyPage = DownloadHistoryPage.from("乙", matches, 30),
            page = 1,
            query = "乙",
        )

        assertEquals((31..60).map(Int::toString), state.displayedTasks(1).map { it.id })
        assertEquals(35, state.visibleTasks(1).size)
        assertTrue(state.historyPage.hasMore)
        val newerQuery = state.copy(query = "甲")
        assertTrue(newerQuery.loadingPage(1))
        assertTrue(newerQuery.displayedTasks(1).isEmpty())
    }
    @Test
    fun storedHistoryCanAppendBeforeTheCompleteTaskSnapshotIsReady() {
        val history = (1..47).map { i ->
            task("$i", "Track $i", "Artist", DownloadTaskStatus.COMPLETED)
        }
        val first = DownloadHistoryPage.preview(emptyList(), history.take(31), 30)
        val second = DownloadHistoryPage.preview(first.rows, history.drop(30), 30)
        val state = DownloadManagementState(historyPage = second, page = 1)

        assertEquals(history.take(30), first.rows)
        assertTrue(first.hasMore)
        assertEquals(history, state.displayedTasks(1))
        assertFalse(second.hasMore)
        assertTrue(state.visibleTasks(1).isEmpty())
        assertFalse(state.loadingPage(1))
    }
}
