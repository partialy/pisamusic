package cn.partialy.pm.listen

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import org.junit.Assert.*
import org.junit.Test

class ListenTogetherSourcesTest {
    private fun song(type: SongType) = SongInfo("native-id", type, "Song", "Artist", "", duration = 180)

    @Test fun allOnlineSourcesRoundTrip() {
        val sources = SongType.entries.filter { it != SongType.LOCAL && it != SongType.KGL }
        assertEquals(13, sources.size)
        sources.forEach { type ->
            val input = song(type)
            assertTrue(input.supportsListenTogether())
            val wire = input.toListenTogetherSong()
            assertEquals(type.toCanonicalSource(), wire.source)
            assertEquals(input.id, wire.id)
            assertEquals(type, wire.toSongInfo()?.type)
            assertEquals(180000L, wire.toSongInfo()?.durationMs)
        }
    }

    @Test fun unsupportedSourceAndDisabledSongAreRejected() {
        assertFalse(song(SongType.LOCAL).supportsListenTogether())
        assertFalse(song(SongType.KGL).supportsListenTogether())
        assertFalse(song(SongType.QQ).copy(playable = false).supportsListenTogether())
        listOf("local", "kg-lite", "spotify", "unknown", "").forEach {
            assertNull(ListenTogetherSong(id = "id", source = it).toSongInfo())
        }
    }

    @Test fun miguMetadataIsSanitizedInBothDirections() {
        val input = song(SongType.MIGU).copy(musicServiceExtra = mapOf(
            "content_id" to "ABC_123", "cookie" to "secret", "resource_type" to "https://bad.test"))
        val wire = input.toListenTogetherSong()
        assertEquals(mapOf("content_id" to "ABC_123"), wire.musicServiceExtra)
        assertEquals("", wire.url)
        assertNull(wire.filePath)
        assertEquals(wire.musicServiceExtra, wire.toSongInfo()?.musicServiceExtra)
        assertNull(input.copy(type = SongType.QQ).toListenTogetherSong().musicServiceExtra)
    }
}
