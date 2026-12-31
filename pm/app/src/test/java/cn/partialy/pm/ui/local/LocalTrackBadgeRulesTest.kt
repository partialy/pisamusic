package cn.partialy.pm.ui.local

import cn.partialy.pm.lyric.LocalLyricFileAccess
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.local.viewModels.LocalMusicViewModel
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalTrackBadgeRulesTest {

    @Test
    fun `audio grade parses persisted enum names and ignores blank or unknown`() {
        assertEquals(LocalAudioGrade.MP3, LocalAudioGrade.fromStorage("MP3"))
        assertEquals(LocalAudioGrade.SQ, LocalAudioGrade.fromStorage("FLAC"))
        assertEquals(LocalAudioGrade.SQ, LocalAudioGrade.fromStorage("SQ"))
        assertEquals(LocalAudioGrade.HI_RES, LocalAudioGrade.fromStorage("HI_RES"))
        assertEquals(LocalAudioGrade.BIT_32, LocalAudioGrade.fromStorage("BIT_32"))
        assertNull(LocalAudioGrade.fromStorage(""))
        assertNull(LocalAudioGrade.fromStorage("   "))
        assertNull(LocalAudioGrade.fromStorage("UNKNOWN"))
        assertNull(LocalAudioGrade.fromStorage(null))
    }

    @Test
    fun `lossless grade classifies 32bit master hi-res 24bit and standard cd audio`() {
        assertEquals(LocalAudioGrade.BIT_32, LocalTrackMetadata.losslessGrade(32, 44_100))
        assertEquals(LocalAudioGrade.HI_RES, LocalTrackMetadata.losslessGrade(24, 48_000))
        assertEquals(LocalAudioGrade.MASTER_96K, LocalTrackMetadata.losslessGrade(24, 96_000))
        assertEquals(LocalAudioGrade.MASTER_192K, LocalTrackMetadata.losslessGrade(24, 192_000))
        assertEquals(LocalAudioGrade.BIT_24, LocalTrackMetadata.losslessGrade(24, 44_100))
        assertNull(LocalTrackMetadata.losslessGrade(16, 44_100))
        assertNull(LocalTrackMetadata.losslessGrade(32, 0))
    }

    @Test
    fun `lyric extension check accepts only supported extensions case insensitively`() {
        assertTrue(LocalLyricFileAccess.isLyricExtension("lrc"))
        assertTrue(LocalLyricFileAccess.isLyricExtension("KRC"))
        assertTrue(LocalLyricFileAccess.isLyricExtension("Yrc"))
        assertTrue(LocalLyricFileAccess.isLyricExtension("TXT"))
        assertFalse(LocalLyricFileAccess.isLyricExtension("mp3"))
        assertFalse(LocalLyricFileAccess.isLyricExtension("flac"))
        assertFalse(LocalLyricFileAccess.isLyricExtension(""))
    }

    @Test
    fun `listFileLyricSiblings groups sibling lyrics by lowercase basename`() {
        val dir = Files.createTempDirectory("pm-lyric-siblings-test").toFile()
        try {
            File(dir, "SongA.flac").writeText("audio")
            File(dir, "SongA.LRC").writeText("[00:01.00]hello")
            File(dir, "songa.yrc").writeText("[0,1000](0,500,0)hi")
            File(dir, "SongB.txt").writeText("plain")
            File(dir, "Cover.jpg").writeText("img")
            File(dir, "subdir.lrc").mkdir()

            val grouped = LocalTrackMetadata.listFileLyricSiblings(dir.absolutePath)

            assertEquals(setOf("songa", "songb"), grouped.keys)
            assertEquals(setOf("lrc", "yrc"), grouped["songa"]?.map { it.first }?.toSet())
            assertEquals(listOf("txt"), grouped["songb"]?.map { it.first })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `buildBadgesFromSnapshot merges persisted file lyrics and manual matches independently`() {
        val withFileLyrics = track(id = "/music/a.flac", grade = "HI_RES", hasLyrics = 1)
        val withoutFileLyrics = track(id = "/music/b.mp3", grade = "MP3", hasLyrics = 0)
        val legacyUnchecked = track(id = "/music/c.flac", grade = "FLAC", hasLyrics = -1)
        val manualKey = LocalMediaIndexDbStore.mediaKey(SongType.LOCAL, withoutFileLyrics.song.id)

        val merged = LocalMusicViewModel.buildBadgesFromSnapshot(
            tracks = listOf(withFileLyrics, withoutFileLyrics, legacyUnchecked),
            matchedKeys = setOf(manualKey),
        )

        assertEquals(LocalTrackBadges(LocalAudioGrade.HI_RES, hasLyrics = true, readable = true), merged[withFileLyrics.song.id])
        assertEquals(LocalTrackBadges(LocalAudioGrade.MP3, hasLyrics = true, readable = true), merged[withoutFileLyrics.song.id])
        assertEquals(LocalTrackBadges(LocalAudioGrade.SQ, hasLyrics = false, readable = true), merged[legacyUnchecked.song.id])

        // 清除手动匹配后，原文件带歌词的歌曲仍保留「词」标，无文件歌词的歌曲熄灭「词」标。
        val cleared = LocalMusicViewModel.buildBadgesFromSnapshot(
            tracks = listOf(withFileLyrics, withoutFileLyrics),
            matchedKeys = emptySet(),
        )
        assertTrue(cleared.getValue(withFileLyrics.song.id).hasLyrics)
        assertFalse(cleared.getValue(withoutFileLyrics.song.id).hasLyrics)
    }

    private fun track(id: String, grade: String, hasLyrics: Int) = LocalLibraryTrack(
        song = SongInfo(id = id, type = SongType.LOCAL, name = "Song", artist = "Artist", coverUrl = ""),
        reference = id,
        folders = emptyList(),
        parentPath = "/music",
        mimeType = "audio/flac",
        displayName = File(id).name,
        recordId = "rec:$id",
        audioGrade = grade,
        hasLyrics = hasLyrics,
    )
}
