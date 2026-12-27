package cn.partialy.pm.ui.localmain

import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMainOfflinePolicyTest {

    private fun fakeTask(
        id: String,
        title: String,
        artist: String,
        fileName: String? = null,
        status: DownloadTaskStatus = DownloadTaskStatus.COMPLETED,
    ) = DownloadTask(
        id = id,
        songId = id,
        source = SongType.KG,
        title = title,
        artist = artist,
        album = null,
        coverUrl = "",
        qualityKey = "flac",
        fileName = fileName,
        targetPath = "/tmp/$id.flac",
        sidecarPaths = emptyList(),
        status = status,
        progress = 100,
        downloadedBytes = 1000L,
        totalBytes = 1000L,
        errorMessage = null,
        createdAt = 1L,
        updatedAt = 1L,
        completedAt = 1L,
    )

    @Test
    fun `filterAndSort filters by title artist and fileName and sorts all modes`() {
        val tasks = listOf(
            fakeTask("1", "晴天", "周杰伦", "qingtian.flac"),
            fakeTask("2", "Apple", "Beta", "track_b.mp3"),
            fakeTask("3", "Zebra", "Alpha", "special_file.flac"),
        )

        assertEquals(listOf("1", "2", "3"), LocalDownloadedFilter.filterAndSort(tasks, "", LocalDownloadedSortMode.DEFAULT).map { it.id })
        assertEquals(listOf("2", "3", "1"), LocalDownloadedFilter.filterAndSort(tasks, "", LocalDownloadedSortMode.TITLE_ASC).map { it.id })
        assertEquals(listOf("1", "3", "2"), LocalDownloadedFilter.filterAndSort(tasks, "", LocalDownloadedSortMode.TITLE_DESC).map { it.id })
        assertEquals(listOf("3", "2", "1"), LocalDownloadedFilter.filterAndSort(tasks, "", LocalDownloadedSortMode.ARTIST_ASC).map { it.id })
        assertEquals(listOf("1", "2", "3"), LocalDownloadedFilter.filterAndSort(tasks, "", LocalDownloadedSortMode.ARTIST_DESC).map { it.id })

        assertEquals(listOf("1"), LocalDownloadedFilter.filterAndSort(tasks, "周杰伦", LocalDownloadedSortMode.DEFAULT).map { it.id })
        assertEquals(listOf("3"), LocalDownloadedFilter.filterAndSort(tasks, "SPECIAL_FILE", LocalDownloadedSortMode.DEFAULT).map { it.id })
        assertTrue(LocalDownloadedFilter.filterAndSort(tasks, "不存在的歌", LocalDownloadedSortMode.DEFAULT).isEmpty())
    }

    @Test
    fun `cloud capability is blocked in local mode except favorite and playlist`() {
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.PLAY, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.DOWNLOAD, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.LYRICS, null, localMode = true))
        assertTrue(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.FAVORITE, null, localMode = true))
        assertTrue(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.PLAYLIST, null, localMode = true))
    }

    @Test
    fun `online music sources cannot play download or fetch lyrics in local mode`() {
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, null, localMode = true))
        assertFalse(MusicSourceRuntime.can(SongType.WY, MusicCapability.LYRICS, null, localMode = true))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.KG, "abc", null, localMode = true))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.CLOUD, "abc", null, localMode = true))
    }
}
