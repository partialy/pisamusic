package cn.partialy.pm.listen

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import org.junit.Assert.*
import org.junit.Test

class ListenTogetherSourcesTest {
    private fun song(type: SongType) = SongInfo(
        if (type == SongType.KGL) "a".repeat(32) else "native-id",
        type, "Song", "Artist", "", duration = 180,
    )

    @Test fun allOnlineSourcesRoundTrip() {
        val sources = SongType.entries.filter { it != SongType.LOCAL }
        assertEquals(14, sources.size)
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
        assertFalse(song(SongType.KGL).copy(id = "invalid").supportsListenTogether())
        assertFalse(song(SongType.QQ).copy(playable = false).supportsListenTogether())
        listOf("local", "kg-lite", "spotify", "unknown", "").forEach {
            assertNull(ListenTogetherSong(id = "id", source = it).toSongInfo())
        }
    }

    @Test fun klMetadataIsRestoredForRoomPlayback() {
        val input = song(SongType.KGL).copy(durationMs = 184251L, musicServiceExtra = mapOf(
            "album_id" to "12", "album_audio_id" to "34", "cookie" to "private",
        ))
        val wire = input.toListenTogetherSong()
        assertEquals("kg-lite", wire.source)
        assertEquals(input.id, wire.urlParam)
        assertEquals(184251L, wire.duration)
        assertEquals(mapOf("album_id" to "12", "album_audio_id" to "34"), wire.musicServiceExtra)
        assertEquals(wire.musicServiceExtra, wire.toSongInfo()?.musicServiceExtra)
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
