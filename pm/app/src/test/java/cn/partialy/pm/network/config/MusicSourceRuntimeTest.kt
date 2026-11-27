package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapKuwoRoutes
import cn.partialy.pm.model.BootstrapMusicSource
import cn.partialy.pm.model.BootstrapMusicSources
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.musicservice.forMusicService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSourceRuntimeTest {
    private val legacy = ConfigManager.RuntimeBootstrapState(
        endpoints = ConfigManager.createUnavailableEndpoints().copy(msBaseUrl = "https://gateway.partialy.cn/default/"),
        gatewaySign = ConfigManager.RuntimeGatewaySign("test", "test"),
        gatewayEndpointPrefixes = setOf("https://gateway.partialy.cn/default/"),
        musicServiceSources = setOf("kw", "soda"),
    )

    @Test
    fun legacyBootstrapRetainsItsPreviousBehavior() {
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, legacy))
        assertEquals("prefer-music-service", MusicSourceRuntime.kuwoPlaybackRoute(legacy))
        assertEquals(legacy, legacy.forMusicService(MusicServiceSource.KUWO, MusicCapability.SEARCH))
        assertNull(legacy.forMusicService(MusicServiceSource.MIGU, MusicCapability.PLAY))
    }

    @Test
    fun perSourceAddressAndKuwoSearchAreIndependentFromPlayback() {
        val state = legacy.copy(musicSources = BootstrapMusicSources(
            sources = mapOf(
                "kw" to BootstrapMusicSource(true, false, listOf("search", "play"), "https://gateway.partialy.cn/kuwo"),
                "soda" to BootstrapMusicSource(true, true, listOf("search", "play"), "https://other.test/soda"),
            ),
            kuwo = BootstrapKuwoRoutes(true, false, "music-service"),
        ))
        assertNull(state.forMusicService(MusicServiceSource.KUWO, MusicCapability.SEARCH))
        assertEquals("https://gateway.partialy.cn/kuwo/",
            state.forMusicService(MusicServiceSource.KUWO, MusicCapability.PLAY)?.endpoints?.msBaseUrl)
        val soda = requireNotNull(state.forMusicService(MusicServiceSource.SODA, MusicCapability.SEARCH))
        assertEquals("https://other.test/soda/", soda.endpoints.msBaseUrl)
        assertTrue("https://other.test/soda/" in soda.gatewayEndpointPrefixes)
        assertEquals(state.gatewaySign, soda.gatewaySign)
        assertNull(state.forMusicService(MusicServiceSource.SODA, MusicCapability.SEARCH, localMode = true))
    }

    @Test
    fun effectiveCapabilitiesOverrideLegacyFlagsWithoutDisablingLocalTracks() {
        val state = legacy.copy(musicSources = BootstrapMusicSources(
            sources = mapOf(
                "kg" to BootstrapMusicSource(true, false, listOf("search", "play"), null),
                "soda" to BootstrapMusicSource(false, true, emptyList(), null),
            ),
            kuwo = null,
        ))
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH, state))
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, state))
        assertFalse(MusicSourceRuntime.can(SongType.SODA, MusicCapability.PLAY, state))
        assertTrue(MusicSourceRuntime.can(SongType.LOCAL, MusicCapability.PLAY, state, localMode = true))
    }

    @Test
    fun acceptedDownloadsKeepConfiguredRoutesWhenNewDownloadsAreDisabled() {
        val state = legacy.copy(musicSources = BootstrapMusicSources(
            sources = mapOf(
                "kw" to BootstrapMusicSource(false, false, emptyList(), "https://gateway.partialy.cn/kuwo/"),
                "migu" to BootstrapMusicSource(true, true, listOf("play", "favorite"), "https://gateway.partialy.cn/migu/"),
            ),
            kuwo = BootstrapKuwoRoutes(true, false, "music-service"),
        ))
        assertNull(state.forMusicService(MusicServiceSource.KUWO, MusicCapability.DOWNLOAD))
        assertEquals("https://gateway.partialy.cn/kuwo/", state.forMusicService(
            MusicServiceSource.KUWO, MusicCapability.DOWNLOAD, acceptedDownload = true,
        )?.endpoints?.msBaseUrl)
        assertNull(state.forMusicService(MusicServiceSource.MIGU, MusicCapability.DOWNLOAD))
        assertTrue(MusicSourceRuntime.can(SongType.MIGU, MusicCapability.FAVORITE, state))
        assertEquals("https://gateway.partialy.cn/migu/", state.forMusicService(
            MusicServiceSource.MIGU, MusicCapability.DOWNLOAD, acceptedDownload = true,
        )?.endpoints?.msBaseUrl)
    }
}
