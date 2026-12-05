package cn.partialy.pm.ui.local

import cn.partialy.pm.utils.LocalMusicScanProgress
import cn.partialy.pm.utils.LocalSongScanCandidate
import cn.partialy.pm.utils.LocalSongStore
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalMusicScanRulesTest {

    private fun candidate(
        key: String,
        title: String,
        artist: String = "周杰伦",
        displayName: String = "$title.flac",
        existing: Boolean = false,
        filteredOut: Boolean = false,
        hasLyrics: Int = 0,
    ) = LocalSongScanCandidate(
        scanKey = key,
        origin = LocalSongStore.ORIGIN_MEDIA_STORE,
        mediaStoreId = null,
        contentUri = "content://media/$key",
        filePath = "/storage/emulated/0/Music/$displayName",
        title = title,
        artist = artist,
        duration = if (filteredOut) 25_000L else 240_000L,
        size = 1024L,
        mimeType = "audio/flac",
        displayName = displayName,
        isExisting = existing,
        filteredOut = filteredOut,
        hasLyrics = hasLyrics,
    )

    @Test
    fun `summarizeResults excludes filtered short songs and tracks importable existing and selected counts`() {
        val list = listOf(
            candidate("1", "晴天", existing = true),
            candidate("2", "花海", existing = false),
            candidate("3", "七里香", existing = false),
            candidate("4", "铃声", filteredOut = true),
        )

        val summary = LocalMusicScanRules.summarizeResults(
            candidates = list,
            selectedKeys = setOf("1", "2", "4"),
        )

        assertEquals(3, summary.totalCount)
        assertEquals(2, summary.importableCount)
        assertEquals(1, summary.existingCount)
        assertEquals(1, summary.selectedCount)
        assertEquals(1, summary.filteredShortCount)
    }

    @Test
    fun `filterCandidates applies filter pills and keyword search while hiding filtered short songs`() {
        val list = listOf(
            candidate("1", "晴天", artist = "周杰伦", existing = true),
            candidate("2", "花海", artist = "周杰伦", existing = false),
            candidate("3", "浮夸", artist = "陈奕迅", existing = false),
            candidate("4", "微信提示音", artist = "未知", filteredOut = true),
        )

        assertEquals(
            listOf("1", "2", "3"),
            LocalMusicScanRules.filterCandidates(list, "", LocalScanResultFilter.ALL).map { it.scanKey },
        )
        assertEquals(
            listOf("2", "3"),
            LocalMusicScanRules.filterCandidates(list, "", LocalScanResultFilter.IMPORTABLE).map { it.scanKey },
        )
        assertEquals(
            listOf("1"),
            LocalMusicScanRules.filterCandidates(list, "", LocalScanResultFilter.EXISTING).map { it.scanKey },
        )
        assertEquals(
            listOf("2"),
            LocalMusicScanRules.filterCandidates(list, "周杰伦", LocalScanResultFilter.IMPORTABLE).map { it.scanKey },
        )
    }

    @Test
    fun `scan progress defaults telemetry counters to zero`() {
        val progress = LocalMusicScanProgress(folder = null, found = 5)
        assertEquals(5, progress.found)
        assertEquals(0, progress.matchedLyrics)
        assertEquals(0, progress.filteredShort)
    }
}
