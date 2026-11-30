package cn.partialy.pm.ui.playlistdetail

import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.utils.playlistUtil.MusicServicePlaylistLinkParser
import org.junit.Assert.*
import org.junit.Test

class MusicServicePlaylistLinkTest {
    @Test fun recognizesVerifiedPublicPlaylistLinks() {
        val samples = mapOf(
            MusicServiceSource.KUWO to "http://www.kuwo.cn/playlist_detail/3689572335",
            MusicServiceSource.QQ to "https://y.qq.com/n/ryqq/playlist/7526057833",
            MusicServiceSource.SODA to "https://www.qishui.com/playlist/7638128119917232168",
            MusicServiceSource.MIGU to "https://music.migu.cn/v5/#/playlist?playlistId=135765874&playlistType=ordinary",
            MusicServiceSource.QIANQIAN to "https://music.91q.com/songlist/309749",
            MusicServiceSource.BILIBILI to "https://www.bilibili.com/video/BV1BZbSzZEGT",
            MusicServiceSource.JAMENDO to "https://www.jamendo.com/playlist/11696",
            MusicServiceSource.FIVESING to "http://5sing.kugou.com/54366916/dj/56ace0c4482b861d20f135e9.html",
            MusicServiceSource.APPLE to "https://music.apple.com/us/playlist/taylor-swift-essentials/pl.3950454ced8c45a3b0cc693c2a7db97b",
        )
        samples.forEach { (source, link) -> assertEquals(source, MusicServicePlaylistLinkParser.parse("分享 $link。")?.source) }
    }
    @Test fun rejectsUnexpectedHostOrCredentials() {
        listOf("https://y.qq.com.evil.test/n/ryqq/playlist/12", "https://evil@y.qq.com/n/ryqq/playlist/12",
            "https://y.qq.com/n/ryqq/songDetail/12", "https://www.kuwo.cn:8000/playlist_detail/1").forEach {
            assertNull(MusicServicePlaylistLinkParser.parse(it))
        }
    }
}
