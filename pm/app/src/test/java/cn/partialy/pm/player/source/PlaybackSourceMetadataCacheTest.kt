package cn.partialy.pm.player.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSourceMetadataCacheTest {

    private fun sampleMeta(title: String = "죽을 만큼 아파서") = TrackMatchMetadata(
        primaryTitle = title,
        rawTitle = title,
        artists = listOf(MatchArtist(name = "MC 몽", sourceArtistId = "17041")),
        provenance = MatchMetadataSource.KG_KRM,
        identityVerified = true,
    )

    @Test
    fun `respects 7 day ttl for track and artist and 60s for failure`() {
        var now = 1_000_000L
        val cache = PlaybackSourceMetadataCache(InMemoryPlaybackSourceMetadataStore())

        cache.writeTrack("kg", "route1", "975683ac7c56cce1467f8b5f018ce867", sampleMeta(), nowMillis = now)
        cache.writeArtist(
            "kg",
            "route1",
            "96582",
            ArtistAliasResult("96582", "Mellow", setOf("멜로우"), mapOf("멜로우" to "外文名：멜로우")),
            nowMillis = now,
        )
        cache.writeFailure("fail_key", "timeout", nowMillis = now)

        assertNotNull(cache.readTrack("kg", "route1", "975683AC7C56CCE1467F8B5F018CE867", nowMillis = now + 1000L))
        assertNotNull(cache.readArtist("kg", "route1", "96582", nowMillis = now + 1000L))
        assertEquals("timeout", cache.readFailure("fail_key", nowMillis = now + 30_000L))

        // 失败缓存 60s 过期
        assertNull(cache.readFailure("fail_key", nowMillis = now + 60_001L))

        // 曲目与歌手缓存 7 天后过期
        val after7Days = now + PlaybackSourceMetadataCache.TRACK_TTL_MS + 1L
        assertNull(cache.readTrack("kg", "route1", "975683ac7c56cce1467f8b5f018ce867", nowMillis = after7Days))
        assertNull(cache.readArtist("kg", "route1", "96582", nowMillis = after7Days))
    }

    @Test
    fun `evicts eldest entries via lru when exceeding maxEntries`() {
        val store = InMemoryPlaybackSourceMetadataStore()
        var now = 100L
        for (i in 1..5) {
            store.putTrack(
                TrackMetadataCacheRecord(
                    cacheKey = "k$i",
                    metadata = sampleMeta("song$i"),
                    expiresAt = now + 100_000L,
                    lastAccessedAt = now++,
                ),
                maxEntries = 3,
            )
        }
        assertNull(store.getTrack("k1", now))
        assertNull(store.getTrack("k2", now))
        assertNotNull(store.getTrack("k3", now))
        assertNotNull(store.getTrack("k4", now))
        assertNotNull(store.getTrack("k5", now))
    }
}
