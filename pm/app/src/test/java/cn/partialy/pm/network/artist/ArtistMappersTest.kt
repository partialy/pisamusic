package cn.partialy.pm.network.artist

import cn.partialy.pm.model.*
import cn.partialy.pm.ui.artist.ArtistSection
import cn.partialy.pm.ui.artist.merge
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class ArtistMappersTest {
    private fun fixture(name: String) = javaClass.getResourceAsStream("/artist/$name.json")!!
        .bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }

    @Test fun kgAlbumTrackNestedBase() {
        val song = ArtistMappers.song(SongType.KG, fixture("kg-album-track"))!!
        assertEquals("32029511", song.kgMixSongId)
        assertEquals(226873L, song.durationMs)
        assertEquals("3520", song.artists!!.first().key.artistId)
        assertTrue(song.coverUrl.startsWith("https://"))
    }

    @Test fun kgArtistTrack() {
        val song = ArtistMappers.song(SongType.KG, fixture("kg-artist-track"))!!
        assertTrue(song.name.isNotBlank())
        assertTrue(song.artists.orEmpty().isNotEmpty())
        assertEquals(32, song.id.length)
    }

    @Test fun wyAlbumTrack() {
        val song = ArtistMappers.song(SongType.WY, fixture("wy-album-track"))!!
        assertEquals("6452", song.artists!!.first().key.artistId)
        assertEquals("周杰伦", song.artist)
        assertTrue(song.coverUrl.startsWith("https://"))
        assertTrue(song.id.isNotBlank())
    }

    @Test fun wyArtistTrackWithFullFieldNames() {
        val row = JsonParser.parseString(
            """{"id":101,"name":"歌曲","duration":183000,
                "artists":[{"id":12,"name":"主唱"},{"id":13,"name":"合作歌手"}],
                "album":{"id":14,"name":"专辑","picUrl":"http://p1.music.126.net/cover.jpg"}}""",
        ).asJsonObject
        val song = ArtistMappers.song(SongType.WY, row)!!
        assertEquals("主唱、合作歌手", song.artist)
        assertEquals(listOf("12", "13"), song.artists.orEmpty().map { it.key.artistId })
        assertEquals("专辑", song.album)
        assertEquals("https://p1.music.126.net/cover.jpg", song.coverUrl)
        assertEquals(183000L, song.durationMs)
    }

    @Test fun qqAlbumTrack() {
        val song = ArtistMappers.song(SongType.QQ, fixture("qq-album-track"))!!
        assertEquals("003FdJZH1wljMU", song.id)
        assertEquals("0025NhlN2yWrP4", song.artists!!.first().key.artistId)
    }

    @Test fun albumIdsPreserved() {
        assertEquals("958909", ArtistMappers.album(SongType.KG, fixture("kg-album"))!!.key.albumId)
        assertEquals("403900711", ArtistMappers.album(SongType.WY, fixture("wy-album"))!!.key.albumId)
        assertEquals("0041WVfh2vtlJE", ArtistMappers.album(SongType.QQ, fixture("qq-album"))!!.key.albumId)
    }

    @Test fun oldSnapshotAndCanonicalRoundtrip() {
        val old = Gson().fromJson("""{"id":"42","type":"WY","name":"song","artist":"artist","coverUrl":""}""", SongInfo::class.java)
        assertNull(old.artists)
        val song = ArtistMappers.song(SongType.QQ, fixture("qq-album-track"))!!
        val restored = song.toCanonicalSong().toSongInfo()
        assertEquals(song.artists, restored.artists)
        assertEquals(song.id, restored.id)
    }

    @Test fun strictIdentityAndName() {
        assertNull(ArtistKey.create(SongType.QQ, "4558"))
        assertNull(ArtistKey.create(SongType.KG, "0"))
        assertNull(ArtistKey.create(SongType.WY, "../123"))
        assertEquals("abc def", normalizeArtistName(" ＡＢＣ   DEF "))
        assertNotEquals(ArtistKey(SongType.KG, "123"), ArtistKey(SongType.WY, "123"))
    }

    @Test fun pagesStopAndMergeDeduplicates() {
        val first = ArtistMappers.page(listOf("a","b"), 2, 3, 2, 2, null)
        assertTrue(first.hasMore)
        val loaded = merge(ArtistSection<String>(), first, true) { it }
        val last = ArtistMappers.page(listOf("b","c"), 2, 3, 3, 4, null)
        val result = merge(loaded, last, false) { it }
        assertEquals(listOf("a","b","c"), result.items)
        assertNull(result.nextKey)
        val repeat = merge(loaded, ArtistPage(listOf("a"), 3, true, "2"), false) { it }
        assertNull(repeat.nextKey)
        assertNotNull(repeat.error)
        assertFalse(ArtistMappers.page(emptyList<String>(), 0, 3, 2, 0, true).hasMore)
    }
}
