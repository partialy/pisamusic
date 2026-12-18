package cn.partialy.pm.network.nativeapi

import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.KgPlaylistTrackAllData
import cn.partialy.pm.model.KgPlaylistTrackRow
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.downloadCatalogForDynamicQuery
import cn.partialy.pm.network.nativeapi.qq.QqNativeCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V3NativeProtocolTest {
    @Test
    fun kgPlaylistTrackAllDataValidatesOffsetAndPageBounds() {
        val sampleRows = List(10) { idx -> KgPlaylistTrackRow(hash = "hash_$idx", name = "Song $idx") }
        val offsetPage = KgPlaylistTrackAllData(
            pagesize = 100,
            count = 250,
            beginIndex = 50L,
            info = sampleRows,
        )
        assertTrue(offsetPage.matchesOffset(requestedOffset = 50L, requestedSize = 100))
        assertFalse(offsetPage.matchesOffset(requestedOffset = 30L, requestedSize = 100))
        assertFalse(offsetPage.matchesOffset(requestedOffset = 50L, requestedSize = 5))
        assertFalse(offsetPage.matchesOffset(requestedOffset = -1L, requestedSize = 100))
    }
    @Test
    fun decryptsQqQrcCustom3DesVectorAndRejectsInvalidLength() {
        val hex = "EE7BEFB746F93831D42DCDF2E21F0D5D924943E250C9B32F6D731CE7C8A4CD01ECA6EB73C8A868B2B0D55993D353DC65E414447F971EB3E8D481632AF23AD36192C8CEC8CA08B485"
        val expected = """<QrcInfos><Lyric_1 LyricContent="[0,1000]稻(0,500)香(500,500)"/></QrcInfos>"""
        assertEquals(expected, QqNativeCrypto.decryptQrcHex(hex))
        assertEquals("", QqNativeCrypto.decryptQrcHex("   "))
        assertTrue(runCatching { QqNativeCrypto.decryptQrcHex("ABCD") }.isFailure)
    }

    @Test
    fun buildsDynamicDownloadQualityCatalogsForAllFourDynamicSources() {
        val qqKeys = downloadCatalogForDynamicQuery(SongType.QQ)
            .mapNotNull { (it.choice as? DownloadQualityChoice.MusicService)?.quality }
        assertTrue("ogg_320" in qqKeys)
        assertTrue("master" in qqKeys)

        val wyLevels = downloadCatalogForDynamicQuery(SongType.WY)
            .mapNotNull { (it.choice as? DownloadQualityChoice.NeteaseLevel)?.level }
        assertTrue("vivid" in wyLevels)
        assertTrue("jymaster" in wyLevels)

        val kgQualities = downloadCatalogForDynamicQuery(SongType.KG)
            .mapNotNull { (it.choice as? DownloadQualityChoice.Kugou)?.quality }
        assertTrue(listOf("viper_atmos", "viper_clear", "viper_tape", "viper_hifi", "dolby", "multichannel", "acappella", "super").all { it in kgQualities })

        val klQualities = downloadCatalogForDynamicQuery(SongType.KGL)
            .mapNotNull { (it.choice as? DownloadQualityChoice.KugouLite)?.quality }
        assertTrue(listOf("flac", "viper_atmos", "viper_clear", "viper_tape", "viper_hifi", "dolby", "multichannel", "acappella", "super").all { it in klQualities })
    }
}
