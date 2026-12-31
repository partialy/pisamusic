package cn.partialy.pm.ui.local

import cn.partialy.pm.utils.AudioQualityTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalTrackMetadataGradeTest {

    @Test
    fun legacyFlacStorageMapsToSq() {
        assertEquals(LocalAudioGrade.SQ, LocalAudioGrade.fromStorage("FLAC"))
        assertEquals(LocalAudioGrade.SQ, LocalAudioGrade.fromStorage("SQ"))
        assertEquals(LocalAudioGrade.MASTER_96K, LocalAudioGrade.fromStorage("MASTER_96K"))
        assertEquals(LocalAudioGrade.DOLBY, LocalAudioGrade.fromStorage("DOLBY"))
    }

    @Test
    fun losslessThresholdLadderMatchesSpec() {
        assertEquals(LocalAudioGrade.BIT_32, LocalTrackMetadata.losslessGrade(32, 48_000))
        assertEquals(LocalAudioGrade.MASTER_192K, LocalTrackMetadata.losslessGrade(24, 192_000))
        assertEquals(LocalAudioGrade.MASTER_96K, LocalTrackMetadata.losslessGrade(24, 96_000))
        assertEquals(LocalAudioGrade.HI_RES, LocalTrackMetadata.losslessGrade(24, 48_000))
        assertEquals(LocalAudioGrade.HI_RES, LocalTrackMetadata.losslessGrade(16, 96_000))
        assertEquals(LocalAudioGrade.BIT_24, LocalTrackMetadata.losslessGrade(24, 44_100))
        assertNull(LocalTrackMetadata.losslessGrade(16, 44_100))
    }

    @Test
    fun resolveAudioGradeCombinesObjectiveAndPmQuality() {
        assertEquals(LocalAudioGrade.DSD, LocalTrackMetadata.resolveAudioGrade(codec = "DSD", lossless = true))
        assertEquals(LocalAudioGrade.DOLBY, LocalTrackMetadata.resolveAudioGrade(codec = "FLAC", lossless = true, channelCount = 6))
        assertEquals(LocalAudioGrade.DOLBY, LocalTrackMetadata.resolveAudioGrade(codec = "AAC", lossless = false, pmQuality = "dolby"))
        assertEquals(LocalAudioGrade.SQ, LocalTrackMetadata.resolveAudioGrade(codec = "FLAC", lossless = true, bits = 16, sampleRateHz = 44_100))
        assertEquals(LocalAudioGrade.HQ, LocalTrackMetadata.resolveAudioGrade(codec = "MP3", lossless = false, bitrateKbps = 320))
        assertEquals(LocalAudioGrade.MP3, LocalTrackMetadata.resolveAudioGrade(codec = "MP3", lossless = false, bitrateKbps = 128))
        assertEquals(LocalAudioGrade.AAC, LocalTrackMetadata.resolveAudioGrade(codec = "AAC", lossless = false, bitrateKbps = 192))
        assertEquals(LocalAudioGrade.MASTER_96K, LocalTrackMetadata.resolveAudioGrade(codec = "FLAC", lossless = true, bits = 24, sampleRateHz = 48_000, pmQuality = "96k"))
    }

    @Test
    fun audioQualityTagNormalizesDownloadKeys() {
        assertEquals("96k", AudioQualityTag.fromDownloadQualityKey("wy-level:jymaster"))
        assertEquals("dolby", AudioQualityTag.fromDownloadQualityKey("kg:viper_atmos"))
        assertEquals("hires", AudioQualityTag.fromDownloadQualityKey("kg:high"))
        assertEquals("hq", AudioQualityTag.fromDownloadQualityKey("qq:high"))
        assertEquals("sq", AudioQualityTag.fromDownloadQualityKey("qq:lossless"))
        assertEquals("hq", AudioQualityTag.fromDownloadQualityKey("wy-level:exhigh"))
        assertEquals("mp3", AudioQualityTag.fromDownloadQualityKey("kg:128"))
    }
}
