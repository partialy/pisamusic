package cn.partialy.pm.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncPayloadsTest {
    @Test
    fun parseSongFallsBackToItemKeyAndDefaultsMissingFields() {
        val song = SyncPayloads.parseSong(
            mapOf(
                "name" to null,
                "artist" to "测试歌手",
                "duration" to 210000.0,
            ),
            itemKey = "wy:12345",
        )

        assertEquals("12345", song?.id)
        assertEquals("wy", song?.source)
        assertEquals("12345", song?.urlParam)
        assertEquals("", song?.name)
        assertEquals("测试歌手", song?.singer)
        assertEquals(210000, song?.duration)
    }

    @Test
    fun parsePlaylistAcceptsLegacyNamesAndFallsBackToKey() {
        val playlist = SyncPayloads.parsePlaylist(
            mapOf(
                "title" to "我的歌单",
                "intro" to "简介",
                "coverUrl" to "https://example.com/a.jpg",
                "count" to 12.0,
            ),
            itemKey = "local:playlist-1",
        )

        assertEquals("playlist-1", playlist?.id)
        assertEquals("local", playlist?.source)
        assertEquals("我的歌单", playlist?.name)
        assertEquals("简介", playlist?.desc)
        assertEquals("https://example.com/a.jpg", playlist?.cover)
        assertEquals(12, playlist?.song_count)
    }

    @Test
    fun parseEmptyPayloadWithoutKeyReturnsNull() {
        assertNull(SyncPayloads.parseSong(emptyMap<String, Any>()))
        assertNull(SyncPayloads.parsePlaylist("{}"))
    }
    @Test fun newPlaylistTrackSourcesPreserveIdentityAndPlaybackFields() {
        val ids = mapOf("joox" to "mIFAXAO_VJZGbr03Y2OZEA==", "fivesing" to "12345|fc", "jamendo" to "1538710")
        for ((source, id) in ids) {
            val key = "playlist-1|$source:$id"
            val track = SyncPayloads.playlistTrackFromKey(key)!!.second
            assertEquals(id, track.id)
            assertEquals(source, track.source)
            val parsed = SyncPayloads.parseSong(mapOf("id" to id, "source" to source, "durationMs" to 180000, "playable" to false))!!
            assertEquals(180000L, parsed.durationMs)
            assertEquals(false, parsed.playable)
        }
        val migu = SyncPayloads.parseSong(mapOf("id" to "123", "source" to "migu", "musicServiceExtra" to mapOf("content_id" to "ABC123", "cookie" to "secret")))!!
        assertEquals(mapOf("content_id" to "ABC123"), migu.musicServiceExtra)
    }
}
