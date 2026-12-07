package cn.partialy.pm.player.cache

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@UnstableApi
class RefreshingOriginDataSourceTest {

    private val identity = CacheIdentity.create("wy", "song-eof-test", "wy-level:standard")
    private val song = SongInfo(
        id = "song-eof-test",
        type = SongType.WY,
        name = "EOF Test",
        artist = "Artist",
        coverUrl = "",
    )

    private val uriStrings = IdentityHashMap<Uri, String>()
    private val unsafeInstance: Any by lazy {
        Class.forName("sun.misc.Unsafe")
            .getDeclaredField("theUnsafe")
            .apply { isAccessible = true }
            .get(null)!!
    }
    private val allocateInstanceMethod by lazy {
        Class.forName("sun.misc.Unsafe").getMethod("allocateInstance", Class::class.java)
    }

    private fun testUri(raw: String): Uri {
        val instance = allocateInstanceMethod.invoke(unsafeInstance, Uri.EMPTY.javaClass) as Uri
        uriStrings[instance] = raw
        return instance
    }

    private fun formatTestUri(uri: Uri): String = uriStrings[uri].orEmpty()

    @Test
    fun `in-stream resume recovers seamlessly from premature EOF and records expected length`() {
        val fullPayload = ByteArray(1024) { (it % 251).toByte() }
        val expectedLengthStore = InMemoryExpectedContentLengthStore()
        val registry = OriginUrlRegistry(
            resolver = { "https://cdn.example.test/track.mp3" },
            nowMillis = { 1_000L },
        ).apply {
            register(identity.cacheKey, OriginUrlDescriptor(song, identity.qualityKey))
        }

        val openSpecs = mutableListOf<DataSpec>()
        val attemptCounter = AtomicInteger(0)
        val fakeUpstreamFactory = DataSource.Factory {
            object : DataSource {
                private var slice: ByteArray = ByteArray(0)
                private var cursor = 0
                private var headers: Map<String, List<String>> = emptyMap()
                private var uri: Uri? = null

                override fun addTransferListener(transferListener: TransferListener) = Unit

                override fun open(dataSpec: DataSpec): Long {
                    openSpecs += dataSpec
                    uri = dataSpec.uri
                    val attempt = attemptCounter.incrementAndGet()
                    val start = dataSpec.position.toInt()
                    val endInclusive = fullPayload.lastIndex
                    headers = mapOf(
                        "Content-Range" to listOf("bytes $start-$endInclusive/${fullPayload.size}"),
                    )
                    val deliveredEnd = if (attempt == 1) minOf(start + 300, fullPayload.size) else fullPayload.size
                    slice = fullPayload.copyOfRange(start, deliveredEnd)
                    cursor = 0
                    return (fullPayload.size - start).toLong()
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (cursor >= slice.size) return C.RESULT_END_OF_INPUT
                    val count = minOf(length, slice.size - cursor)
                    System.arraycopy(slice, cursor, buffer, offset, count)
                    cursor += count
                    return count
                }

                override fun getUri(): Uri? = uri
                override fun getResponseHeaders(): Map<String, List<String>> = headers
                override fun close() = Unit
            }
        }

        val dataSource = RefreshingOriginDataSource.Factory(
            registry = registry,
            expectedLengthStore = expectedLengthStore,
            httpDataSourceFactory = fakeUpstreamFactory,
            uriParser = ::testUri,
            uriFormatter = ::formatTestUri,
        ).createDataSource()

        val output = ByteArrayOutputStream()
        dataSource.open(DataSpec(testUri(identity.logicalUri.toString())))
        val buf = ByteArray(128)
        while (true) {
            val n = dataSource.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            output.write(buf, 0, n)
        }
        dataSource.close()

        assertArrayEquals(fullPayload, output.toByteArray())
        assertEquals(1024L, expectedLengthStore.get(identity.cacheKey))
        assertEquals(2, openSpecs.size)
        assertEquals(0L, openSpecs[0].position)
        assertEquals(300L, openSpecs[1].position)
    }

    @Test
    fun `repeated premature EOF throws PrematureEofIOException instead of returning -1`() {
        val expectedLengthStore = InMemoryExpectedContentLengthStore()
        val registry = OriginUrlRegistry(
            resolver = { "https://cdn.example.test/truncated.mp3" },
            nowMillis = { 1_000L },
        ).apply {
            register(identity.cacheKey, OriginUrlDescriptor(song, identity.qualityKey))
        }

        val fakeUpstreamFactory = DataSource.Factory {
            object : DataSource {
                private var emitted = 0
                private var uri: Uri? = null

                override fun addTransferListener(transferListener: TransferListener) = Unit

                override fun open(dataSpec: DataSpec): Long {
                    uri = dataSpec.uri
                    emitted = 0
                    return 4096L - dataSpec.position
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (emitted >= 100) return C.RESULT_END_OF_INPUT
                    val count = minOf(length, 100 - emitted)
                    emitted += count
                    return count
                }

                override fun getUri(): Uri? = uri
                override fun getResponseHeaders(): Map<String, List<String>> =
                    mapOf("Content-Length" to listOf("4096"))

                override fun close() = Unit
            }
        }

        val dataSource = RefreshingOriginDataSource.Factory(
            registry = registry,
            expectedLengthStore = expectedLengthStore,
            httpDataSourceFactory = fakeUpstreamFactory,
            uriParser = ::testUri,
            uriFormatter = ::formatTestUri,
        ).createDataSource()

        dataSource.open(DataSpec(testUri(identity.logicalUri.toString())))
        val buf = ByteArray(256)
        assertThrows(PrematureEofIOException::class.java) {
            while (true) {
                val n = dataSource.read(buf, 0, buf.size)
                if (n == C.RESULT_END_OF_INPUT) break
            }
        }
        dataSource.close()
        assertEquals(4096L, expectedLengthStore.get(identity.cacheKey))
    }

    @Test
    fun `incompatible total length on resume clears resource and throws IncompatibleCacheResourceException`() {
        val expectedLengthStore = InMemoryExpectedContentLengthStore().apply {
            put(identity.cacheKey, 9_000_000L)
        }
        val invalidated = AtomicBoolean(false)
        val registry = OriginUrlRegistry(
            resolver = { "https://cdn.example.test/different-quality.mp3" },
            nowMillis = { 1_000L },
        ).apply {
            register(identity.cacheKey, OriginUrlDescriptor(song, identity.qualityKey))
        }

        val fakeUpstreamFactory = DataSource.Factory {
            object : DataSource {
                private var dataSpecUri: Uri? = testUri("https://cdn.example.test/different-quality.mp3")
                override fun addTransferListener(transferListener: TransferListener) = Unit
                override fun open(dataSpec: DataSpec): Long = 2_000_000L
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT
                override fun getUri(): Uri? = dataSpecUri
                override fun getResponseHeaders(): Map<String, List<String>> =
                    mapOf("Content-Range" to listOf("bytes 1024-2999999/3000000"))

                override fun close() = Unit
            }
        }

        val dataSource = RefreshingOriginDataSource.Factory(
            registry = registry,
            expectedLengthStore = expectedLengthStore,
            onIncompatibleResource = { _, _ -> invalidated.set(true) },
            httpDataSourceFactory = fakeUpstreamFactory,
            uriParser = ::testUri,
            uriFormatter = ::formatTestUri,
        ).createDataSource()

        val rangeSpec = DataSpec.Builder()
            .setUri(testUri(identity.logicalUri.toString()))
            .setPosition(1024L)
            .build()

        assertThrows(IncompatibleCacheResourceException::class.java) {
            dataSource.open(rangeSpec)
        }
        assertEquals(true, invalidated.get())
    }
}
