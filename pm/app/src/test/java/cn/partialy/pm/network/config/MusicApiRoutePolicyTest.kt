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
        assertEquals(MusicApiRoute.LEGACY, p.route(normal, "qq", MusicApiOperation.SONG_SEARCH))
        assertEquals(MusicApiRoute.LEGACY, p.route(normal, "kg", MusicApiOperation.COMMENTS))
        assertEquals(MusicApiRoute.SERVER, p.route(proxy, "kg", MusicApiOperation.PLAYBACK_LINK))
        assertEquals(MusicApiRoute.SERVER, p.route(normal, "qq", MusicApiOperation.DOWNLOAD_LINK))
        assertEquals(MusicApiRoute.DIRECT, p.route(proxy, "kg", MusicApiOperation.PERSONAL_CLOUD))
        assertEquals(MusicApiRoute.DIRECT, p.route(proxy, "wy", MusicApiOperation.MATCH))
        assertNotEquals(normal.cacheSuffix, proxy.cacheSuffix)
        assertNotEquals(normal.cacheSuffix, normal.copy(revision = 2).cacheSuffix)
        assertFalse(listOf(400, 401, 403, 429).any(p::canFallback))
        assertTrue(p.canFallback(502))
    }
}
