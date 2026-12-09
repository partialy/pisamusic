package cn.partialy.pm.download

import cn.partialy.pm.model.DownloadQualityChoice
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadUrlResolverTest {

    @Test fun normalizesMp4M4sAndAifExtensions() {
        assertEquals("m4a", normalizeAudioExtension("mp4"))
        assertEquals("m4a", normalizeAudioExtension(".MP4"))
        assertEquals("m4a", normalizeAudioExtension("m4s"))
        assertEquals("aiff", normalizeAudioExtension("aif"))
        assertEquals("flac", normalizeAudioExtension("FLAC"))
        assertNull(normalizeAudioExtension("html"))
        assertNull(normalizeAudioExtension(""))
    }

    @Test fun wyDolbyMp4ResolvesToM4aInsteadOfFlac() {
        val dolby = DownloadQualityChoice.NeteaseLevel("dolby")
        assertEquals(
            "m4a",
            resolveAudioExtension("mp4", "https://cdn.example.test/track.mp4".toHttpUrl(), dolby),
        )
        assertEquals(
            "m4a",
            resolveAudioExtension(null, "https://cdn.example.test/track.mp4".toHttpUrl(), dolby),
        )
        assertEquals(
            "m4a",
            resolveAudioExtension(null, "https://cdn.example.test/stream".toHttpUrl(), dolby),
        )
    }

    @Test fun wyExhighAnd320BrFallbackToMp3InsteadOfFlac() {
        val streamUrl = "https://cdn.example.test/stream".toHttpUrl()
        assertEquals("mp3", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.NeteaseLevel("exhigh")))
        assertEquals("mp3", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.NeteaseBr(320_000)))
        assertEquals("mp3", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.NeteaseLevel("standard")))
    }

    @Test fun wyLosslessAndAboveFallbackToFlac() {
        val streamUrl = "https://cdn.example.test/stream".toHttpUrl()
        assertEquals("flac", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.NeteaseLevel("lossless")))
        assertEquals("flac", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.NeteaseLevel("hires")))
        assertEquals("flac", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.NeteaseLevel("jymaster")))
        assertEquals("flac", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.NeteaseBr(999_000)))
    }

    @Test fun kugouAndKuwoKeepLosslessFallbackThreshold() {
        val streamUrl = "https://cdn.example.test/audio".toHttpUrl()
        assertEquals("mp3", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.Kugou("320")))
        assertEquals("flac", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.Kugou("flac")))
        assertEquals("mp3", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.Kuwo("exhigh")))
        assertEquals("flac", resolveAudioExtension(null, streamUrl, DownloadQualityChoice.Kuwo("lossless")))
    }
}
