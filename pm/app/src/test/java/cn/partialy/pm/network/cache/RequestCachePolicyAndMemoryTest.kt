package cn.partialy.pm.network.cache

import cn.partialy.pm.model.ClientRequestCachePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestCachePolicyAndMemoryTest {

    @Test
    fun `ttl priority honors source then op then tier then default and ignores negative op`() {
        val policy = ClientRequestCachePolicy(
            tierTtlSec = mapOf("semiStatic" to 3600L),
            ttlSec = mapOf("songSearch" to -1L, "playlistSearch" to 1200L),
            sourceTtlSec = mapOf("kg.songSearch" to 600L),
        )
        // artist-v4|KG|... 应解析出 kg 并命中 sourceTtlSec
        assertEquals(
            600_000L,
            RequestCachePolicyResolver.resolveTtlMs(PublicCacheOperation.SONG_SEARCH, policy, "artist-v4|KG|https://a"),
        )
        // ttlSec 为 -1 表示跟随档位 tierTtlSec
        assertEquals(
            3_600_000L,
            RequestCachePolicyResolver.resolveTtlMs(PublicCacheOperation.SONG_SEARCH, policy, "wy|https://b"),
        )
        // ttlSec >= 0 覆盖 tierTtlSec
        assertEquals(
            1_200_000L,
            RequestCachePolicyResolver.resolveTtlMs(PublicCacheOperation.PLAYLIST_SEARCH, policy, "wy|https://b"),
        )
        // 未配置时回落客户端默认档位时长
        assertEquals(
            CacheTier.DYNAMIC.defaultTtlMs,
            RequestCachePolicyResolver.resolveTtlMs(PublicCacheOperation.HOT_SEARCH, ClientRequestCachePolicy(), "kg|a"),
        )
    }

    @Test
    fun `resolveSource handles artist-v4 native-v4 and explicit override`() {
        assertEquals("kg", RequestCachePolicyResolver.resolveSource("artist-v4|KG|https://host|direct"))
        assertEquals("qq", RequestCachePolicyResolver.resolveSource("native-v4|QQ|https://host"))
        assertEquals("wy", RequestCachePolicyResolver.resolveSource("online|wy|https://host"))
        assertEquals("cloud", RequestCachePolicyResolver.resolveSource("arbitrary|ns", explicitSource = "CLOUD"))
    }

    @Test
    fun `memory cache enforces lru eviction expires stale entries and tracks touches`() {
        val cache = MemoryJsonCache(maxBytes = 20L, maxEntries = 10)
        val e1 = CachedJsonEntry("k1", "songSearch", "kg", "1234567890", 10, 100L, 200L, 300L, false)
        val e2 = CachedJsonEntry("k2", "comments", "kg", "abcdefghij", 10, 100L, 150L, 150L, false)
        val e3 = CachedJsonEntry("k3", "hotSearch", "kg", "0123456789", 10, 100L, 500L, 600L, true)
        cache.put(e1)
        cache.put(e2)
        // 触发 k1 命中，LRU 下 k2 变为最旧
        assertEquals("1234567890", cache.get("k1", 110L)?.payload)
        cache.put(e3)
        assertNull(cache.get("k2", 120L))
        assertEquals(2, cache.size())
        assertEquals(20L, cache.bytes())

        val touches = cache.snapshotAndResetTouches()
        assertTrue(touches.any { it.key == "k1" && it.hitDelta == 1 && it.lastAccessedAt == 110L })
        assertTrue(cache.snapshotAndResetTouches().isEmpty())

        // 过期清理
        val removed = cache.evictExpired(nowMs = 350L) { opKey -> opKey != "comments" }
        assertEquals(1, removed)
        assertNull(cache.get("k1", 360L))
        assertEquals("0123456789", cache.get("k3", 360L)?.payload)
        assertFalse(cache.putIfAbsent(e3))
    }
}
