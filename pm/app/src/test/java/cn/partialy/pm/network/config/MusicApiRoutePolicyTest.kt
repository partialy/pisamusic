package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapMusicSources
import org.junit.Assert.*
import org.junit.Test

class MusicApiRoutePolicyTest {
    @Test fun routeModesAndExceptions() {
        val normal = MusicApiRoutePolicy.ticket(null)
        val proxy = MusicApiRoutePolicy.ticket(BootstrapMusicSources(null, null, apiRouteMode = "proxy", apiRouteRevision = 1))
        val p = MusicApiRoutePolicy
        assertEquals(MusicApiRoute.DIRECT, p.route(normal, "kg", MusicApiOperation.SUGGEST))
        assertEquals(MusicApiRoute.PROXY, p.route(proxy, "kg", MusicApiOperation.SUGGEST))
        assertEquals(MusicApiRoute.DIRECT, p.route(normal, "kg", MusicApiOperation.HOT_SEARCH))
        assertEquals(MusicApiRoute.PROXY, p.route(proxy, "kg", MusicApiOperation.HOT_SEARCH))
        assertEquals(MusicApiRoute.LEGACY, p.route(normal, "wy", MusicApiOperation.HOT_SEARCH))
        assertEquals(MusicApiRoute.LEGACY, p.route(normal, "kg", MusicApiOperation.HOT_RANK))
        assertEquals(MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK, p.route(normal, "wy", MusicApiOperation.SONG_SEARCH))
        assertEquals(MusicApiRoute.PROXY, p.route(proxy, "wy", MusicApiOperation.SONG_SEARCH))
        assertEquals(MusicApiRoute.DIRECT, p.route(proxy, "kg", MusicApiOperation.SONG_SEARCH, directOnly = true))
        assertEquals(MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK, p.route(normal, "qq", MusicApiOperation.SONG_SEARCH))
        assertEquals(MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK, p.route(normal, "kg-lite", MusicApiOperation.SONG_SEARCH))
        assertEquals(MusicApiRoute.DIRECT, p.route(normal, "kg", MusicApiOperation.COMMENTS))
        assertEquals(MusicApiRoute.DIRECT, p.route(normal, "kg-lite", MusicApiOperation.COMMENTS))
        assertEquals(MusicApiRoute.DIRECT, p.route(normal, "qq", MusicApiOperation.LYRICS))
        assertEquals(MusicApiRoute.DIRECT, p.route(normal, "wy", MusicApiOperation.QUALITY_INFO))
        assertEquals("kg", p.protocolSource("kg-lite", MusicApiOperation.COMMENTS))
        assertEquals("kg", p.protocolSource("kg-lite", MusicApiOperation.LYRICS))
        assertEquals("kg-lite", p.protocolSource("kg-lite", MusicApiOperation.SONG_SEARCH))
        assertEquals("kg-lite", p.protocolSource("kg-lite", MusicApiOperation.QUALITY_INFO))
        val decision = p.decide(normal, "kg-lite", MusicApiOperation.COMMENTS)
        assertEquals("kg", decision.protocolSource)
        assertEquals("kg-lite|kg|direct|direct|0", decision.cacheNamespace)
        assertEquals(MusicApiRoute.DIRECT, p.route(proxy, "qq", MusicApiOperation.MATCH))
        assertEquals(MusicApiRoute.SERVER, p.route(proxy, "kg", MusicApiOperation.PLAYBACK_LINK))
        assertEquals(MusicApiRoute.SERVER, p.route(normal, "qq", MusicApiOperation.DOWNLOAD_LINK))
        assertEquals(MusicApiRoute.DIRECT, p.route(proxy, "kg", MusicApiOperation.PERSONAL_CLOUD))
        assertEquals(MusicApiRoute.DIRECT, p.route(proxy, "wy", MusicApiOperation.MATCH))
        assertNotEquals(normal.cacheSuffix, proxy.cacheSuffix)
        assertNotEquals(normal.cacheSuffix, normal.copy(revision = 2).cacheSuffix)
        assertFalse(listOf(400, 401, 403, 429).any(p::canFallback))
        assertTrue(p.canFallback(502))
        assertFalse(p.canFallback(null))
        for (op in listOf(MusicApiOperation.PLAYLIST_DETAIL, MusicApiOperation.PLAYLIST_TRACKS, MusicApiOperation.PLAYLIST_LIST, MusicApiOperation.HOME)) {
            for (source in listOf("kg", "wy")) {
                assertEquals(MusicApiRoute.DIRECT, p.route(normal, source, op))
                assertEquals(MusicApiRoute.PROXY, p.route(proxy, source, op))
            }
            assertEquals(MusicApiRoute.LEGACY, p.route(normal, "kw", op))
        }
        for (source in listOf("wy", "qq")) {
            assertEquals(MusicApiRoute.DIRECT, p.route(normal, source, MusicApiOperation.METADATA))
            assertEquals(MusicApiRoute.PROXY, p.route(proxy, source, MusicApiOperation.METADATA))
        }
        for (source in listOf("kg", "kg-lite")) {
            assertEquals(MusicApiRoute.DIRECT, p.route(normal, source, MusicApiOperation.METADATA))
            assertEquals(MusicApiRoute.PROXY, p.route(proxy, source, MusicApiOperation.METADATA))
            assertEquals("kg", p.decide(normal, source, MusicApiOperation.METADATA).protocolSource)
        }
        assertEquals(MusicApiRoute.DIRECT, p.route(normal, "kg", MusicApiOperation.METADATA_AUX))
        assertEquals(MusicApiRoute.PROXY, p.route(proxy, "kg", MusicApiOperation.METADATA_AUX))
        assertEquals(MusicApiRoute.LEGACY, p.route(normal, "kw", MusicApiOperation.METADATA_AUX))
        for (source in listOf("kg", "wy")) {
            for (operation in listOf(MusicApiOperation.PLAYLIST_SEARCH, MusicApiOperation.PLAYLIST_CATEGORIES)) {
                assertEquals(MusicApiRoute.DIRECT, p.route(normal, source, operation))
                assertEquals(MusicApiRoute.PROXY, p.route(proxy, source, operation))
                assertFalse(p.decide(normal, source, operation).allowFallback)
            }
        }
        for (op in listOf(MusicApiOperation.PLAYLIST_SEARCH, MusicApiOperation.PLAYLIST_TRACKS, MusicApiOperation.PLAYLIST_LIST, MusicApiOperation.PLAYLIST_CATEGORIES)) {
            assertEquals(MusicApiRoute.DIRECT, p.route(normal, "qq", op))
            assertEquals(MusicApiRoute.PROXY, p.route(proxy, "qq", op))
            assertEquals(MusicApiRoute.LEGACY, p.route(normal, "kw", op))
        }
        for (source in listOf("kg", "wy", "qq")) for (op in listOf(MusicApiOperation.ARTIST, MusicApiOperation.ALBUM)) {
            assertEquals(MusicApiRoute.DIRECT, p.route(normal, source, op))
            assertEquals(MusicApiRoute.PROXY, p.route(proxy, source, op))
            assertFalse(p.decide(normal, source, op).allowFallback)
        }
        for (mode in listOf(normal, proxy)) {
            for (operation in listOf(MusicApiOperation.METADATA, MusicApiOperation.PLAYLIST, MusicApiOperation.PLAYLIST_SEARCH, MusicApiOperation.PLAYLIST_CATEGORIES, MusicApiOperation.HOT_RANK, MusicApiOperation.ARTIST, MusicApiOperation.ALBUM, MusicApiOperation.HOME, MusicApiOperation.SONG_SEARCH)) {
                assertEquals(MusicApiRoute.LEGACY, p.route(mode, "kw", operation))
            }
        }
    }
}
