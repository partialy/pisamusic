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
        val wyFirst = DownloadQualityChoice.NeteaseBr(128000)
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
    fun legacyCountDoesNotRestrictPlaybackQuality() {
        for (access in listOf(regular, guest, vip)) {
            val flac = DownloadQualityChoice.Kugou("flac")
            val master = DownloadQualityChoice.NeteaseLevel("jymaster")
            assertEquals(flac, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.KG, flac, access, count = 1, lowestRoute = false))
            assertEquals(master, MusicQualityAccessPolicy.allowedChoiceOrFallback(SongType.WY, master, access, count = 1, lowestRoute = false))
            assertTrue(MusicQualityAccessPolicy.isPlaybackChoiceAllowed(SongType.KG, flac, access, count = 1, lowestRoute = false))
        }
    }

    @Test
    fun configuredCountsDoNotLimitCatalogAndWyBitrateStaysExplicit() {
        val migu = MusicQualityAccessPolicy.allowedPlaybackOptions(SongType.MIGU, regular, count = 1, lowestRoute = false)
        assertEquals(playbackOptionsForSongType(SongType.MIGU), migu)
        assertEquals(playbackOptionsForSongType(SongType.WY),
            MusicQualityAccessPolicy.allowedPlaybackOptions(SongType.WY, guest, count = 1, lowestRoute = false))
        assertFalse(MusicQualityAccessPolicy.allowedPlaybackOptions(SongType.SODA, guest, count = 1, lowestRoute = false)
            .any { it.choice.toPlaybackQualityKey() == "soda:preview" })
        assertEquals(DownloadQualityChoice.NeteaseBr(320000),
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
