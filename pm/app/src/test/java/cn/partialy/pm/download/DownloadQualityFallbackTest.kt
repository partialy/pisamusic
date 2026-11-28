package cn.partialy.pm.download

import cn.partialy.pm.model.*
import org.junit.Assert.*
import org.junit.Test

class DownloadQualityFallbackTest {
    private val guest = MusicQualityAccessState(false, false)
    private val regular = MusicQualityAccessState(true, false)
    private val vip = MusicQualityAccessState(true, true)

    @Test fun kgDropsTo128WithoutUpgrading() {
        assertEquals(listOf(DownloadQualityChoice.Kugou("320"), DownloadQualityChoice.Kugou("128")),
            downloadQualityCandidates(SongType.KG, DownloadQualityChoice.Kugou("320"), regular))
    }

    @Test fun losslessChoicesAreAvailableRegardlessOfAccount() {
        val flac = DownloadQualityChoice.Kugou("flac")
        val hires = DownloadQualityChoice.NeteaseLevel("hires")
        assertEquals(flac, downloadQualityCandidates(SongType.KG, flac, regular).first())
        assertEquals(hires, downloadQualityCandidates(SongType.WY, hires, guest).first())
    }

    @Test fun wyStandardCanUseEquivalentBitrateEndpointWithoutUpgrade() {
        assertEquals(listOf(DownloadQualityChoice.NeteaseLevel("standard"), DownloadQualityChoice.NeteaseBr(128_000)),
            downloadQualityCandidates(SongType.WY, DownloadQualityChoice.NeteaseLevel("standard"), guest))
    }

    @Test fun wyExhighFallbackUsesEquivalentBitrateForAllAccountStates() {
        val requested = DownloadQualityChoice.NeteaseLevel("exhigh")
        val candidates = downloadQualityCandidates(SongType.WY, requested, guest)
        assertEquals(requested, candidates.first())
        assertTrue(candidates.contains(DownloadQualityChoice.NeteaseBr(320_000)))
        assertEquals(candidates, downloadQualityCandidates(SongType.WY, requested, regular))
        assertEquals(candidates, downloadQualityCandidates(SongType.WY, requested, vip))
    }

    @Test fun vipFallsBackOnlyAtOrBelowRequestedRank() {
        val requested = DownloadQualityChoice.NeteaseLevel("lossless")
        val candidates = downloadQualityCandidates(SongType.WY, requested, vip)
        assertTrue(candidates.all { downloadQualityRank(it) <= downloadQualityRank(requested) })
        assertTrue(candidates.contains(DownloadQualityChoice.NeteaseBr(320_000)))
    }

    @Test fun cloudHasOneChoiceAndCrossSourceIsRejected() {
        assertEquals(listOf(DownloadQualityChoice.CloudDefault), downloadQualityCandidates(SongType.CLOUD, DownloadQualityChoice.CloudDefault, guest))
        assertTrue(downloadQualityCandidates(SongType.KG, DownloadQualityChoice.NeteaseBr(128_000), vip).isEmpty())
    }

    @Test fun highFlacBitrateWithoutLevelDoesNotInventLosslessDowngrade() {
        val hires = DownloadQualityChoice.NeteaseLevel("hires")
        assertEquals(hires, reportedWyDownloadChoice(hires, 2_304_000, null))
    }

    @Test fun responseLevelIsAuthoritativeForHighQualityDowngrade() {
        assertEquals(DownloadQualityChoice.NeteaseLevel("lossless"), reportedWyDownloadChoice(
            DownloadQualityChoice.NeteaseLevel("hires"), 1_411_000, "lossless"))
    }

    @Test fun bitrate192MapsToExistingHigherOption() {
        assertEquals(DownloadQualityChoice.NeteaseLevel("higher"), reportedWyDownloadChoice(
            DownloadQualityChoice.NeteaseBr(320_000), 192_000, null))
    }

    @Test fun newLevelIsKeptWhenProviderReportsTheSameLevel() {
        val requested = DownloadQualityChoice.NeteaseLevel("newlevel")
        assertEquals(requested, reportedWyDownloadChoice(requested, 1_411_000, "newlevel"))
        assertEquals(requested, reportedWyDownloadChoice(requested, 1_411_000, null))
    }

    @Test(expected = DownloadResolutionException::class)
    fun newLevelDoesNotAcceptAnUnrelatedReportedLevel() {
        reportedWyDownloadChoice(DownloadQualityChoice.NeteaseLevel("newlevel"), 320_000, "exhigh")
    }

    @Test(expected = DownloadResolutionException::class)
    fun responseLevelCannotUpgradeRequestedQuality() {
        reportedWyDownloadChoice(DownloadQualityChoice.NeteaseLevel("lossless"), 2_304_000, "hires")
    }

    @Test(expected = DownloadResolutionException::class)
    fun responseBitrateCannotUpgradeStandard() {
        reportedWyDownloadChoice(DownloadQualityChoice.NeteaseLevel("standard"), 320_000, null)
    }

    @Test fun customKuwoQualityIsKeptWhenReportedMatchesOrIsBlank() {
        val requested = DownloadQualityChoice.Kuwo("master")
        assertEquals(requested, reportedKwDownloadChoice(requested, "master"))
        assertEquals(requested, reportedKwDownloadChoice(requested, null))
    }

    @Test(expected = DownloadResolutionException::class)
    fun customKuwoQualityRejectsUnrelatedReportedQuality() {
        reportedKwDownloadChoice(DownloadQualityChoice.Kuwo("master"), "standard")
    }

    @Test fun builtinKuwoQualityAllowsDowngradeAndRejectsUpgrade() {
        assertEquals(
            DownloadQualityChoice.Kuwo("standard"),
            reportedKwDownloadChoice(DownloadQualityChoice.Kuwo("exhigh"), "standard"),
        )
    }

    @Test(expected = DownloadResolutionException::class)
    fun builtinKuwoQualityRejectsUpgrade() {
        reportedKwDownloadChoice(DownloadQualityChoice.Kuwo("standard"), "lossless")
    }
}
