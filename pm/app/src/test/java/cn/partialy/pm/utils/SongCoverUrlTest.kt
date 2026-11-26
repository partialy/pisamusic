package cn.partialy.pm.utils

import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Test

class SongCoverUrlTest {
    @Test
    fun kuwoCoverUsesDisplaySizeAndKeepsTheRestOfTheUrl() {
        val original = "https://img4.kuwo.cn/wmvpic/324/s4s75/52/1458871193.jpg?key=example"
        assertEquals(
            "https://img4.kuwo.cn/wmvpic/120/s4s75/52/1458871193.jpg?key=example",
            SongCoverUrl.getSongCover(SongType.KW, original, SongCoverUrl.SIZE_SMALL),
        )
        assertEquals(
            "https://img4.kuwo.cn/wmvpic/720/s4s75/52/1458871193.jpg?key=example",
            SongCoverUrl.getRemoteCover("kuwo", original, SongCoverUrl.SIZE_PLAYER),
        )
    }

    @Test
    fun kuwoCoverOnlyRewritesTheKnownCdnPathAndUsesTheMissingCoverFallback() {
        val external = "https://example.com/wmvpic/324/cover.jpg"
        val otherPath = "https://img4.kuwo.cn/other/324/cover.jpg"
        assertEquals(external, SongCoverUrl.getSongCover(SongType.KW, external))
        assertEquals(otherPath, SongCoverUrl.getSongCover(SongType.KW, otherPath))
        assertEquals("fallback", SongCoverUrl.getSongCover(SongType.KW, "", fallback = "fallback"))
    }

    @Test
    fun kgPlayerCoverUses720Template() {
        assertEquals(
            "https://example.com/720.jpg",
            SongCoverUrl.getRemoteCover("kg", "https://example.com/{size}.jpg", SongCoverUrl.SIZE_PLAYER),
        )
    }

    @Test
    fun wyPlayerCoverUses720AndReplacesExistingThumbnailParams() {
        assertEquals(
            "https://example.com/cover.jpg?param=720y720",
            SongCoverUrl.getRemoteCover("wy", "http://example.com/cover.jpg?param=100y100", SongCoverUrl.SIZE_PLAYER),
        )
        assertEquals(
            "https://example.com/cover.jpg?param=720y720",
            SongCoverUrl.getRemoteCover("wy", "https://example.com/cover.jpg", SongCoverUrl.SIZE_PLAYER),
        )
        assertEquals(
            "https://example.com/cover.jpg?foo=bar&param=720y720",
            SongCoverUrl.getRemoteCover("wy", "https://example.com/cover.jpg?foo=bar&param=200y200", SongCoverUrl.SIZE_PLAYER),
        )
    }
}
