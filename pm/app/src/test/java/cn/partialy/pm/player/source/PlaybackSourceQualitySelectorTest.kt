package cn.partialy.pm.player.source

import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.DownloadQualityOption
import cn.partialy.pm.model.MusicQualityAccessState
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSourceQualitySelectorTest {

    private val wyCatalog = listOf(
        DownloadQualityOption(0, DownloadQualityChoice.NeteaseBr(128_000), label = "标准128"),
        DownloadQualityOption(0, DownloadQualityChoice.NeteaseLevel("standard"), label = "标准"),
        DownloadQualityOption(0, DownloadQualityChoice.NeteaseLevel("exhigh"), label = "极高"),
        DownloadQualityOption(0, DownloadQualityChoice.NeteaseLevel("lossless"), label = "无损"),
    )

    private val kwCatalog = listOf(
        DownloadQualityOption(0, DownloadQualityChoice.Kuwo("standard"), label = "标准"),
        DownloadQualityOption(0, DownloadQualityChoice.Kuwo("exhigh"), label = "极高"),
        DownloadQualityOption(0, DownloadQualityChoice.Kuwo("lossless"), label = "无损"),
    )

    private val qqCatalog = listOf(
        DownloadQualityOption(0, DownloadQualityChoice.MusicService(SongType.QQ, "standard"), label = "标准"),
    )

    @Test
    fun `wy always selects NeteaseLevel standard for both vip and non-vip`() {
        val vipChoice = PlaybackSourceQualitySelector.selectLowestAllowedQuality(
            type = SongType.WY,
            access = MusicQualityAccessState(loggedIn = true, vipActive = true),
            catalog = wyCatalog,
            nonVipCount = 1,
            lowestRoute = false,
        )
        val nonVipChoice = PlaybackSourceQualitySelector.selectLowestAllowedQuality(
            type = SongType.WY,
            access = MusicQualityAccessState(loggedIn = false, vipActive = false),
            catalog = wyCatalog,
            nonVipCount = 1,
            lowestRoute = true,
        )
        assertEquals(DownloadQualityChoice.NeteaseLevel("standard"), vipChoice)
        assertEquals(DownloadQualityChoice.NeteaseLevel("standard"), nonVipChoice)
    }

    @Test
    fun `kw and qq select lowest standard quality`() {
        val kw = PlaybackSourceQualitySelector.selectLowestAllowedQuality(
            type = SongType.KW,
            access = MusicQualityAccessState(loggedIn = true, vipActive = true),
            catalog = kwCatalog,
            nonVipCount = 1,
            lowestRoute = false,
        )
        val qq = PlaybackSourceQualitySelector.selectLowestAllowedQuality(
            type = SongType.QQ,
            access = MusicQualityAccessState(loggedIn = false, vipActive = false),
            catalog = qqCatalog,
            nonVipCount = 1,
            lowestRoute = false,
        )
        assertEquals(DownloadQualityChoice.Kuwo("standard"), kw)
        assertEquals(DownloadQualityChoice.MusicService(SongType.QQ, "standard"), qq)
    }
}
