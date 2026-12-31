package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapKuwoRoutes
import cn.partialy.pm.model.BootstrapMusicQuality
import cn.partialy.pm.model.BootstrapMusicSource
import cn.partialy.pm.model.BootstrapMusicSources
import cn.partialy.pm.model.BootstrapUserPermissions
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.qualityOptionsForSongType
import cn.partialy.pm.model.toPlaybackQualityKey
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
    fun songSharingIgnoresShareCapabilityButKeepsSourceEnablement() {
        val state = legacy.copy(musicSources = BootstrapMusicSources(
            sources = mapOf(
                "migu" to BootstrapMusicSource(true, true, listOf("play"), null),
                "qq" to BootstrapMusicSource(false, false, listOf("play", "share"), null),
                "joox" to BootstrapMusicSource(true, true, listOf("play", "share"), null),
            ), kuwo = null,
        ))
        assertTrue(MusicSourceRuntime.canShareSong(SongType.MIGU, "id", state))
        assertTrue(MusicSourceRuntime.can(SongType.MIGU, MusicCapability.SHARE, state))
        assertFalse(MusicSourceRuntime.can(SongType.JOOX, MusicCapability.SHARE, state))
        assertFalse(MusicSourceRuntime.can(SongType.QQ, MusicCapability.SHARE, state))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.QQ, "id", state))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.MIGU, "", state))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.MIGU, "id", state, localMode = true))
        assertFalse(MusicSourceRuntime.canShareSong(SongType.LOCAL, "id", state))
    }

    @Test
    fun legacyBootstrapRetainsItsPreviousBehavior() {
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, legacy))
        val withoutKuwoTrial = legacy.copy(musicServiceSources = setOf("soda"))
        assertEquals(legacy, withoutKuwoTrial.forMusicService(MusicServiceSource.KUWO, MusicCapability.SEARCH))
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
                "qq" to BootstrapMusicSource(true, true, listOf("play"), "https://gateway.partialy.cn/qq/"),
                "soda" to BootstrapMusicSource(false, true, emptyList(), null),
            ),
            kuwo = null,
        ))
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH, state))
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.LYRICS, state))
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, state))
        assertTrue(MusicSourceRuntime.can(SongType.QQ, MusicCapability.SEARCH, state))
        assertTrue(MusicSourceRuntime.can(SongType.QQ, MusicCapability.ACCOUNT_LOGIN, state))
        assertTrue(MusicSourceRuntime.can(SongType.QQ, MusicCapability.SHARE, state))
        assertFalse(MusicSourceRuntime.can(SongType.SODA, MusicCapability.PLAY, state))
        assertTrue(MusicSourceRuntime.can(SongType.LOCAL, MusicCapability.PLAY, state, localMode = true))
    }

    @Test
    fun trialLabelOnlyAppearsWhenEnabledForThatSource() {
        val sources = mapOf(
            "soda" to BootstrapMusicSource(true, true, listOf("search"), null, "123"),
            "migu" to BootstrapMusicSource(true, false, listOf("search"), null, "xyz"),
            "qq" to BootstrapMusicSource(true, true, listOf("search"), null),
        )
        val state = legacy.copy(musicSources = BootstrapMusicSources(sources, null))
        assertEquals("123", MusicSourceRuntime.trialLabel(SongType.SODA, "试运行", state))
        assertNull(MusicSourceRuntime.trialLabel(SongType.MIGU, "试运行", state))
        assertEquals("试运行", MusicSourceRuntime.trialLabel(SongType.QQ, "试运行", state))
    }

    @Test
    fun configuredQualityUsesItsLabelAndRetainsRequestKey() {
        val tiers = listOf(
            BootstrapMusicQuality("soda:higher", "higher", "后台音质", 2, true),
            BootstrapMusicQuality("soda:preview", "preview", "短试听", 0, false),
            BootstrapMusicQuality("soda:standard", "high", "不一致的配置", 1, true),
            BootstrapMusicQuality("kg:128", "128", "其他音源", 0, true),
        )
        val playback = qualityOptionsForSongType(SongType.SODA, forDownload = false, configured = tiers)
        val downloads = qualityOptionsForSongType(SongType.SODA, forDownload = true, configured = tiers)
        assertEquals(listOf("后台音质", "短试听"), playback.map { it.label })
        assertEquals(listOf("soda:higher"), downloads.map { it.choice.toPlaybackQualityKey() })
        assertTrue(qualityOptionsForSongType(SongType.KG, forDownload = true, configured = emptyList()).isEmpty())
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

    @Test
    fun userDownloadPermissionOverridesAllSourcesIncludingCloud() {
        val state = legacy.copy(
            musicSources = BootstrapMusicSources(
                sources = mapOf(
                    "kg" to BootstrapMusicSource(true, false, listOf("search", "play", "download"), null),
                    "qq" to BootstrapMusicSource(true, true, listOf("search", "play", "download"), "https://gateway.partialy.cn/qq/"),
                ),
                kuwo = null,
            ),
            userPermissions = BootstrapUserPermissions(downloadEnabled = false),
        )
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, state))
        assertFalse(MusicSourceRuntime.can(SongType.QQ, MusicCapability.DOWNLOAD, state))
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.DOWNLOAD, state))
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY, state))
        assertTrue(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.PLAY, state))
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, state.copy(
            userPermissions = BootstrapUserPermissions(downloadEnabled = true),
        )))
    }
    @Test fun onlyThreeSourcesHaveCategoriesAndRecommendationIsIndependent() {
        val caps = listOf("playlistCategories", "playlistCategory", "playlistRecommended", "playlistTracks")
        val state = legacy.copy(musicSources = BootstrapMusicSources(
            listOf("kg", "wy", "qq", "kw", "soda").associateWith { BootstrapMusicSource(true, false, caps, null) }, null))
        for (type in listOf(SongType.KG, SongType.WY, SongType.QQ)) {
            assertTrue(MusicSourceRuntime.can(type, MusicCapability.PLAYLIST_CATEGORIES, state))
            assertTrue(MusicSourceRuntime.can(type, MusicCapability.PLAYLIST_CATEGORY, state))
        }
        assertFalse(MusicSourceRuntime.can(SongType.KW, MusicCapability.PLAYLIST_CATEGORY, state))
        assertFalse(MusicSourceRuntime.can(SongType.SODA, MusicCapability.PLAYLIST_CATEGORIES, state))
        assertTrue(MusicSourceRuntime.can(SongType.KW, MusicCapability.PLAYLIST_RECOMMENDED, state))
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAYLIST_CATEGORY, state, localMode = true))
    }

    @Test
    fun userPlayAndModulePermissionsControlPlaybackAndNativeEntries() {
        val sources = BootstrapMusicSources(
            sources = mapOf(
                "kg" to BootstrapMusicSource(true, false, listOf("search", "play", "download", "share"), null),
                "cloud" to BootstrapMusicSource(true, false, listOf("play", "download"), null),
            ),
            kuwo = null,
        )
        val playDenied = legacy.copy(
            musicSources = sources,
            userPermissions = BootstrapUserPermissions(
                playEnabled = false,
                downloadEnabled = true,
                modules = mapOf(
                    "kl_auto" to false,
                    "cloud_music" to true,
                    "listen_together" to false,
                    "custom_source" to false,
                ),
            ),
        )
        assertFalse(MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY, playDenied))
        assertFalse(MusicSourceRuntime.can(SongType.CLOUD, MusicCapability.PLAY, playDenied))
        assertTrue(MusicSourceRuntime.can(SongType.LOCAL, MusicCapability.PLAY, playDenied))
        assertTrue(MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD, playDenied))
        assertFalse(MusicSourceRuntime.isModuleEnabled("kl_auto", playDenied))
        assertFalse(MusicSourceRuntime.isModuleEnabled("listen_together", playDenied))
        assertFalse(MusicSourceRuntime.isModuleEnabled("custom_source", playDenied))
        assertTrue(MusicSourceRuntime.isModuleEnabled("cloud_music", playDenied))
        // 未显式下发时默认放行（兼容旧版本）
        assertTrue(MusicSourceRuntime.isModuleEnabled("checkin", playDenied))
    }
}
