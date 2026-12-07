package cn.partialy.pm.player.cache

import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@UnstableApi
class PlaybackFullCacheCoordinatorTest {

    private fun song(id: String) = SongInfo(
        id = id,
        type = SongType.WY,
        name = "Song $id",
        artist = "Artist",
        coverUrl = "",
    )

    @Test
    fun `completes full cache and syncs catalog`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val completed = CompletableDeferred<Unit>()
            val syncedCount = AtomicInteger(0)
            val coordinator = PlaybackFullCacheCoordinator(
                scope = scope,
                snapshotOf = { key ->
                    Media3CacheResourceSnapshot(key, 4096L, 0L, PlaybackCacheStatus.PARTIAL)
                },
                executeCache = { _, _, onProgress ->
                    onProgress(4096L, 4096L, 4096L)
                },
                onSyncCatalog = { _, _ ->
                    syncedCount.incrementAndGet()
                    completed.complete(Unit)
                },
                retryDelaysMs = listOf(10L),
            )

            val s = song("1")
            val id = CacheIdentity.create("wy", s.id, "wy-level:standard")
            coordinator.schedule(id.cacheKey, s, id.qualityKey, startDelayMs = 0L)

            withTimeout(2_000L) { completed.await() }
            assertTrue(syncedCount.get() >= 1)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `switching to another song cancels active writer immediately`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val firstStarted = CompletableDeferred<Unit>()
            val firstCancelled = AtomicBoolean(false)
            val secondCompleted = CompletableDeferred<Unit>()

            val firstSong = song("1")
            val firstId = CacheIdentity.create("wy", firstSong.id, "wy-level:standard")
            val secondSong = song("2")
            val secondId = CacheIdentity.create("wy", secondSong.id, "wy-level:standard")

            val coordinator = PlaybackFullCacheCoordinator(
                scope = scope,
                snapshotOf = { key ->
                    Media3CacheResourceSnapshot(key, 4096L, 0L, PlaybackCacheStatus.PARTIAL)
                },
                executeCache = { key, onRegisterCancel, _ ->
                    if (key == firstId.cacheKey) {
                        val gate = CompletableDeferred<Unit>()
                        onRegisterCancel {
                            firstCancelled.set(true)
                            gate.complete(Unit)
                        }
                        firstStarted.complete(Unit)
                        gate.await()
                    }
                },
                onSyncCatalog = { s, _ ->
                    if (s.id == secondSong.id) {
                        secondCompleted.complete(Unit)
                    }
                },
                retryDelaysMs = emptyList(),
            )

            coordinator.schedule(firstId.cacheKey, firstSong, firstId.qualityKey, startDelayMs = 0L)
            withTimeout(2_000L) { firstStarted.await() }

            coordinator.schedule(secondId.cacheKey, secondSong, secondId.qualityKey, startDelayMs = 0L)
            withTimeout(2_000L) { secondCompleted.await() }
            assertTrue(firstCancelled.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `retries transient IOException and completes on subsequent attempt`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val attempts = AtomicInteger(0)
            val completed = CompletableDeferred<Unit>()
            val coordinator = PlaybackFullCacheCoordinator(
                scope = scope,
                snapshotOf = { key ->
                    Media3CacheResourceSnapshot(key, 4096L, 0L, PlaybackCacheStatus.PARTIAL)
                },
                executeCache = { _, _, _ ->
                    if (attempts.incrementAndGet() < 3) {
                        throw IOException("transient connection drop")
                    }
                },
                onSyncCatalog = { _, _ ->
                    if (attempts.get() >= 3) {
                        completed.complete(Unit)
                    }
                },
                retryDelaysMs = listOf(10L, 10L),
            )

            val s = song("retry-1")
            val id = CacheIdentity.create("wy", s.id, "wy-level:standard")
            coordinator.schedule(id.cacheKey, s, id.qualityKey, startDelayMs = 0L)

            withTimeout(2_000L) { completed.await() }
            assertEquals(3, attempts.get())
        } finally {
            scope.cancel()
        }
    }
}
