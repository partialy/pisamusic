package cn.partialy.pm.network.cache

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.model.ClientRequestCachePolicy
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ConnectException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class RequestCacheAcceptanceTest {
    @Test fun persistentCacheAndTransientFallback() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = "request_cache_test_" + UUID.randomUUID() + ".db"
        var now = 100_000L
        var policy = ClientRequestCachePolicy()
        var cache = RequestCacheManager(context, { policy }, db, { now })
        val calls = AtomicInteger()
        suspend fun read(page: Int = 1, force: Boolean = false): List<String> =
            cache.load(PublicCacheOperation.SONG_SEARCH, "kg|test", listOf(page), { it.isNotEmpty() }, forceRefresh = force) {
                calls.incrementAndGet()
                delay(10)
                listOf("song")
            }
        try {
            coroutineScope { repeat(20) { launch { read() } } }
            repeat(20) { read() }
            assertEquals(1, calls.get())
            cache.closeForTest()
            cache = RequestCacheManager(context, { policy }, db, { now })
            assertEquals(listOf("song"), read())
            assertEquals(1, calls.get())
            read(2)
            read(force = true)
            assertEquals(3, calls.get())
            policy = ClientRequestCachePolicy(ttlSec = mapOf("songSearch" to 1L))
            now += 1000
            val fallback = cache.load<List<String>>(PublicCacheOperation.SONG_SEARCH, "kg|test", listOf(1), { it.isNotEmpty() }) { throw ConnectException("offline") }
            assertEquals(listOf("song"), fallback)
            assertEquals(1L, cache.status().staleHits)
            try {
                cache.load<List<String>>(PublicCacheOperation.SONG_SEARCH, "kg|test", listOf(1), { it.isNotEmpty() }) { throw CacheHttpStatusException(403) }
                fail("403 must not return stale")
            } catch (expected: CacheHttpStatusException) { assertEquals(403, expected.status) }
            cache.clear(PublicCacheOperation.SONG_SEARCH)
            assertEquals(0L, cache.status().entries)
        } finally {
            cache.closeForTest()
            context.deleteDatabase(db)
            context.deleteSharedPreferences(db + "_settings")
        }
    }

    @Test fun refreshPriorityForUnverifiedPage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = "request_cache_test_" + UUID.randomUUID() + ".db"
        val cache = RequestCacheManager(context, { ClientRequestCachePolicy() }, db)
        val refreshStarted = CompletableDeferred<Unit>()
        val normalStarted = CompletableDeferred<Unit>()
        val refreshResult = CompletableDeferred<List<String>>()
        val normalResult = CompletableDeferred<List<String>>()
        try {
            val refresh = async {
                cache.load<List<String>>(PublicCacheOperation.PLAYLIST_TRACKS, "kg|test", listOf("p"), { it.isNotEmpty() }, coalesce = false, forceRefresh = true) {
                    refreshStarted.complete(Unit); refreshResult.await()
                }
            }
            refreshStarted.await()
            val normal = async {
                cache.load<List<String>>(PublicCacheOperation.PLAYLIST_TRACKS, "kg|test", listOf("p"), { it.isNotEmpty() }, coalesce = false) {
                    normalStarted.complete(Unit); normalResult.await()
                }
            }
            normalStarted.await()
            refreshResult.complete(listOf("fresh")); refresh.await()
            normalResult.complete(listOf("old")); normal.await()
            val result = cache.load<List<String>>(PublicCacheOperation.PLAYLIST_TRACKS, "kg|test", listOf("p"), { it.isNotEmpty() }) { listOf("unexpected") }
            assertEquals(listOf("fresh"), result)
        } finally {
            cache.closeForTest()
            context.deleteDatabase(db)
            context.deleteSharedPreferences(db + "_settings")
        }
    }
}
