package cn.partialy.pm.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicQualityAccessPolicyTest {
    private val guest = MusicQualityAccessState(loggedIn = false, vipActive = false)
    private val regular = MusicQualityAccessState(loggedIn = true, vipActive = false)
    private val vip = MusicQualityAccessState(loggedIn = true, vipActive = true)

    @Test
    fun unsetPlaybackQualityDefaultsToFirstTier() {
        val kgFirst = DownloadQualityChoice.Kugou("128")
        val wyFirst = DownloadQualityChoice.NeteaseLevel("standard")
        assertEquals(kgFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KG, null, guest))
        assertEquals(kgFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KG, null, regular))
        assertEquals(kgFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KG, null, vip))
        assertEquals(wyFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.WY, null, guest))
        assertEquals(wyFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.WY, null, regular))
        assertEquals(DownloadQualityChoice.NeteaseBr(128000), MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.WY, null, vip))
        assertEquals(DownloadQualityChoice.CloudDefault, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.CLOUD, null, guest))
        assertNull(MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KW, null, vip))
    }

    @Test
    fun restrictedPlaybackQualityFallsBackToFirstTier() {
        val kgFirst = DownloadQualityChoice.Kugou("128")
        val wyFirst = DownloadQualityChoice.NeteaseLevel("standard")
        assertEquals(kgFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KG, DownloadQualityChoice.Kugou("flac"), regular))
        assertEquals(kgFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KG, DownloadQualityChoice.Kugou("320"), guest))
        assertEquals(wyFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.WY, DownloadQualityChoice.NeteaseLevel("jymaster"), regular))
        assertEquals(wyFirst, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.WY, DownloadQualityChoice.NeteaseLevel("exhigh"), regular))
        assertEquals(DownloadQualityChoice.Kugou("flac"), MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KG, DownloadQualityChoice.Kugou("flac"), vip))
        assertFalse(MusicQualityAccessPolicy.isPlaybackChoiceAllowed(SongType.KG, DownloadQualityChoice.Kugou("flac"), regular))
        assertTrue(MusicQualityAccessPolicy.isPlaybackChoiceAllowed(SongType.KG, DownloadQualityChoice.Kugou("flac"), vip))
    }

    @Test
    fun configuredCountsFollowCatalogOrderAndDoNotConsumeWyBrOrSodaPreviewSlots() {
        val migu = MusicQualityAccessPolicy.allowedPlaybackOptions(SongType.MIGU, regular, count = 4, lowestRoute = false)
        assertEquals(listOf("migu:low", "migu:standard", "migu:high", "migu:lossless"),
            migu.map { it.choice.toPlaybackQualityKey() })
        assertEquals(listOf("wy-level:standard", "wy-level:higher", "wy-level:exhigh"),
            MusicQualityAccessPolicy.allowedPlaybackOptions(SongType.WY, guest, count = 3, lowestRoute = false).map { it.choice.toPlaybackQualityKey() })
        assertEquals(listOf("soda:standard", "soda:higher", "soda:high", "soda:spatial"),
            MusicQualityAccessPolicy.allowedPlaybackOptions(SongType.SODA, guest, count = 4, lowestRoute = false).map { it.choice.toPlaybackQualityKey() })
        assertEquals(DownloadQualityChoice.NeteaseLevel("exhigh"),
            MusicQualityAccessPolicy.canonicalPlaybackChoice(SongType.WY, DownloadQualityChoice.NeteaseBr(320000), regular, count = 1, lowestRoute = false))
    }

    @Test
    fun count5UnlocksPlaybackOptionsAndLowestRouteForcesLowestEffectiveChoice() {
        val unlockedOptions = MusicQualityAccessPolicy.playbackOptions(SongType.WY, regular, count = 5, lowestRoute = false)
        assertTrue(unlockedOptions.all { it.enabled && it.badgeRes == null })
        assertTrue(MusicQualityAccessPolicy.isPlaybackSelectionAllowed(SongType.WY, DownloadQualityChoice.NeteaseLevel("jymaster"), regular, count = 5, lowestRoute = false))

        // Lowest route keeps UI unlocked and preserves user display choice, while routing effective choice to lowest
        val routedOptions = MusicQualityAccessPolicy.playbackOptions(SongType.MIGU, guest, count = 1, lowestRoute = true)
        assertTrue(routedOptions.all { it.enabled && it.badgeRes == null })
        val master = DownloadQualityChoice.MusicService(SongType.MIGU, MusicServicePlaybackQuality.MASTER)
        assertEquals(master, MusicQualityAccessPolicy.displayPlaybackChoice(SongType.MIGU, master, guest, count = 1, lowestRoute = true))
        assertEquals(DownloadQualityChoice.MusicService(SongType.MIGU, MusicServicePlaybackQuality.LOW),
            MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.MIGU, master, guest, count = 1, lowestRoute = true))
    }

    @Test
    fun downloadDefaultResolutionIgnoresPlaybackRestriction() {
        assertEquals(DownloadQualityResolution.AskEveryTime, MusicQualityAccessPolicy.resolveDownloadDefaultChoice(SongType.KG, null, vip))
        assertEquals(DownloadQualityResolution.AskEveryTime, MusicQualityAccessPolicy.resolveDownloadDefaultChoice(SongType.WY, MusicQualityAccessPolicy.DOWNLOAD_QUALITY_ASK, vip))
        assertEquals(DownloadQualityResolution.Allowed(DownloadQualityChoice.Kugou("flac")), MusicQualityAccessPolicy.resolveDownloadDefaultChoice(SongType.KG, "kg:flac", vip))
        assertEquals(DownloadQualityResolution.Allowed(DownloadQualityChoice.Kugou("flac")), MusicQualityAccessPolicy.resolveDownloadDefaultChoice(SongType.KG, "kg:flac", regular))
        assertEquals(DownloadQualityResolution.Allowed(DownloadQualityChoice.NeteaseBr(128000)), MusicQualityAccessPolicy.resolveDownloadDefaultChoice(SongType.WY, "wy-br:128000", guest))
        assertEquals(DownloadQualityResolution.Allowed(DownloadQualityChoice.NeteaseLevel("hires")), MusicQualityAccessPolicy.resolveDownloadDefaultChoice(SongType.WY, "wy-level:hires", guest))
        assertEquals(DownloadQualityResolution.AskEveryTime, MusicQualityAccessPolicy.resolveDownloadDefaultChoice(SongType.KG, "wy-br:128000", vip))
    }
}
