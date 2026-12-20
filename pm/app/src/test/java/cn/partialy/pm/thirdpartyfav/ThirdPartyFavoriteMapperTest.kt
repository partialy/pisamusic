package cn.partialy.pm.thirdpartyfav

import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.musicservice.ThirdPartyFavoriteTrackDto
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyFavoriteMapperTest {

    @Test
    fun `kg strips mp3 suffix and artist prefix and converts ms duration`() {
        val playback = JsonParser.parseString(
            """{"hash":"17BDA84B15BCF9CA660E63B56F7801FC","album_id":"2654811","album_audio_id":65181596}""",
        ).asJsonObject
        val dto = ThirdPartyFavoriteTrackDto(
            source = "kg",
            id = "17BDA84B15BCF9CA660E63B56F7801FC",
            name = "杨栋梁、陈羽涵 - 安徒生的小说.mp3",
            singer = "杨栋梁 / 陈羽涵",
            album = "安徒生的小说",
            cover = "http://imge.kugou.com/stdmusic/{size}/20250101/20250101111756218885.jpg",
            duration = 187000L,
            playback = playback,
        )

        val song = ThirdPartyFavoriteMapper.toSongInfo(ThirdPartyFavoriteSource.KG, dto)
        assertNotNull(song)
        assertEquals(SongType.KG, song!!.type)
        assertEquals("安徒生的小说", song.name)
        assertEquals("杨栋梁 / 陈羽涵", song.artist)
        assertEquals(187, song.duration)
        assertEquals(187000L, song.durationMs)
        assertEquals("65181596", song.kgMixSongId)
        assertTrue(song.coverUrl.contains("{size}"))
    }

    @Test
    fun `qq fills cover from album_mid and maps mid to songmid`() {
        val playback = JsonParser.parseString(
            """{"mid":"004Y6rrs4RPl26","song_id":404385509,"media_mid":"003EwPNs0pLszK","song_type":1,"album_mid":"001fNwFl2sFdRS"}""",
        ).asJsonObject
        val dto = ThirdPartyFavoriteTrackDto(
            source = "qq",
            id = "004Y6rrs4RPl26",
            name = "Cupid - Twin Ver. (FIFTY FIFTY)",
            singer = "FIFTY FIFTY",
            album = "Cupid",
            cover = "",
            duration = 145000L,
            playback = playback,
        )

        val song = ThirdPartyFavoriteMapper.toSongInfo(ThirdPartyFavoriteSource.QQ, dto)
        assertNotNull(song)
        assertEquals(SongType.QQ, song!!.type)
        assertEquals(145, song.duration)
        assertEquals(145000L, song.durationMs)
        assertEquals(
            "https://y.gtimg.cn/music/photo_new/T002R300x300M000001fNwFl2sFdRS.jpg",
            song.coverUrl,
        )
        assertEquals("004Y6rrs4RPl26", song.musicServiceExtra?.get("songmid"))
        assertEquals("001fNwFl2sFdRS", song.musicServiceExtra?.get("album_mid"))
        assertEquals("003EwPNs0pLszK", song.musicServiceExtra?.get("media_mid"))
        assertEquals("404385509", song.musicServiceExtra?.get("song_id"))
        assertEquals("1", song.musicServiceExtra?.get("song_type"))
    }

    @Test
    fun `wy preserves fields and skips blank id`() {
        val valid = ThirdPartyFavoriteTrackDto(
            source = "wy",
            id = "2142081452",
            name = "爱你（DJ版）",
            singer = "DJ阿智",
            album = "DJ阿智Remix 5",
            cover = "https://p3.music.126.net/I4g1CJPJvCaAUbjRGSwK3Q==/109951169272131918.jpg",
            duration = 322500L,
            playback = JsonParser.parseString("""{"id":"2142081452"}""").asJsonObject,
        )
        val invalid = valid.copy(id = "   ")

        val song = ThirdPartyFavoriteMapper.toSongInfo(ThirdPartyFavoriteSource.WY, valid)
        assertNotNull(song)
        assertEquals("爱你（DJ版）", song!!.name)
        assertEquals(322, song.duration)
        assertEquals(322500L, song.durationMs)
        assertNull(ThirdPartyFavoriteMapper.toSongInfo(ThirdPartyFavoriteSource.WY, invalid))
    }
}
