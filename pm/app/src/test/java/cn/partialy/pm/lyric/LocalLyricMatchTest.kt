package cn.partialy.pm.lyric

import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.model.SongType
import org.junit.Assert.*
import org.junit.Test

class LocalLyricMatchTest {
    @Test fun lrcPreservesTimingAndText() {
        val raw = RawLyric("[00:01.00]first\n[00:03.50]second", LyricFormat.LRC, "local_manual")
        val content = requireNotNull(validMatch(raw))
        assertEquals(LyricFormat.LRC, content.format)
        assertEquals(raw.text, content.rawText)
        assertEquals(listOf(1000L, 3500L), content.lines.map { it.startTime })
        assertEquals(3500L, content.lines.first().endTime)
        assertFalse(content.hasWordTiming)
    }

    @Test fun krcPreservesWordTiming() {
        val raw = RawLyric("[1000,1200]<0,500,0>one<500,700,0>two", LyricFormat.KRC, "local_manual")
        val content = requireNotNull(validMatch(raw))
        assertTrue(content.hasWordTiming)
        assertEquals(listOf(1000L, 1500L), content.lines.single().words.map { it.startTime })
        assertEquals(listOf(1500L, 2200L), content.lines.single().words.map { it.endTime })
    }

    @Test fun yrcPreservesSeparateSecondaryTracks() {
        val raw = RawLyric("[1000,1000](1000,500,0)one(1500,500,0)two",
            LyricFormat.YRC, "local_manual", "[00:01.00]translation", "[00:01.00]roman")
        val content = requireNotNull(validMatch(raw))
        assertEquals(LyricFormat.YRC, content.format)
        assertTrue(content.hasWordTiming)
        assertEquals("translation", content.lines.single().translatedText)
        assertEquals("roman", content.lines.single().romanText)
    }

    @Test fun rejectsBlankPlaceholderAndUntimedText() {
        listOf("", "   ", LyricContent.NO_LYRIC_TEXT, LyricContent.ERROR_TEXT,
            "ordinary untimed text", "[ar:artist]", "[00:01.00]   ").forEach {
            assertNull("accepted invalid lyric: " + it, validMatch(RawLyric(it, LyricFormat.LRC, "candidate")))
        }
        assertNull(validMatch(RawLyric("[00:01.00]text", LyricFormat.NONE, "candidate")))
    }

    @Test fun rejectsMalformedWordFormats() {
        assertNull(validMatch(RawLyric("not krc", LyricFormat.KRC, "candidate")))
        assertNull(validMatch(RawLyric("not yrc", LyricFormat.YRC, "candidate")))
    }

    @Test fun rejectsCombinedPayloadOverLimitIncludingUtf8Secondary() {
        val raw = RawLyric("[00:01.00]text", LyricFormat.LRC, "candidate",
            translatedText = "\u4E2D".repeat(1_400_000))
        assertNull(validMatch(raw))
    }

    @Test fun searchCandidateKeepsNativeIdentityAndMetadata() {
        val row = SearchTrackRow("migu-stable", "same title", "artist", "", 185, SongType.MIGU,
            "native-id", musicServiceExtra = mapOf("copyrightId" to "abc", "songId" to "def"))
        val song = row.toSongInfo()
        assertEquals(SongType.MIGU, song.type)
        assertEquals("native-id", song.id)
        assertEquals(185000L, song.durationMs)
        assertEquals(row.musicServiceExtra, song.musicServiceExtra)
    }

    @Test fun sameNameDifferentNativeIdsStayDistinct() {
        val row = SearchTrackRow("id-1", "same", "artist", "", null, SongType.KG, "hash-1")
        val other = row.copy(stableId = "id-2", playRef = "hash-2")
        assertNotEquals(row.toSongInfo().id, other.toSongInfo().id)
        assertNull(row.toSongInfo().durationMs)
    }
}
