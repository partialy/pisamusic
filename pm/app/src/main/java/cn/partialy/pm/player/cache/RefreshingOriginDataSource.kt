package cn.partialy.pm.player.cache

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.musicservice.musicServiceMediaHeaders
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/** 严格解析 `pmcache://media/<64 lowercase hex>` 逻辑媒体地址。 */
object LogicalMediaUri {
    private val CACHE_KEY_PATTERN = Regex("[a-f0-9]{64}")

    fun create(cacheKey: String): URI {
        require(CACHE_KEY_PATTERN.matches(cacheKey)) { "invalid cache key" }
        return URI.create("${CacheIdentity.LOGICAL_URI_PREFIX}$cacheKey")
    }

    fun parse(uri: URI): String? {
        if (uri.scheme != SCHEME || uri.host != HOST) return null
        if (uri.userInfo != null || uri.port != -1 || uri.query != null || uri.fragment != null) return null
        val path = uri.path ?: return null
        if (!path.startsWith('/') || path.indexOf('/', startIndex = 1) >= 0) return null
        return path.substring(1).takeIf(CACHE_KEY_PATTERN::matches)
    }

    fun parse(value: String): String? = runCatching { URI(value) }
        .getOrNull()
        ?.let(::parse)

    private const val SCHEME = "pmcache"
    private const val HOST = "media"
}

/** 源站提前断开连接且流内重连未读满预期字节时抛出，阻止 CacheDataSource 误写截断总长。 */
class PrematureEofIOException(
    val cacheKey: String,
    val bytesReadTotal: Long,
    val expectedTotalBytes: Long,
) : IOException(
    "premature EOF for $cacheKey at offset=$bytesReadTotal, expectedTotal=$expectedTotalBytes",
)

/** 刷新链接后返回的资源总长与已有缓存不一致，触发清理旧残片并重新下载。 */
class IncompatibleCacheResourceException(
    val cacheKey: String,
    val previousTotalBytes: Long,
    val actualTotalBytes: Long,
) : IOException(
    "incompatible resource length for $cacheKey: cached=$previousTotalBytes, actual=$actualTotalBytes",
)

/**
 * 仅在 Media3 发现缓存缺口时，把逻辑 URI 换成本次有效的 HTTP URI。
 *
 * 1. 校验 Content-Range 起始偏移与资源总长，拒绝偏移错位或同 key 不同体积资源拼接；
 * 2. 将可信预期总长写入 [expectedLengthStore]，不依赖易被截断的 Media3 metadata；
 * 3. 拦截提前 EOF（-1）：优先在流内携 Range 重连续读，仍未读满时抛出 [PrematureEofIOException]，
 *    防止 CacheDataSource 将当前读取位置写死为资源总长。
 */
@UnstableApi
class RefreshingOriginDataSource private constructor(
    private val registry: OriginUrlRegistry,
    private val httpDataSourceFactory: DataSource.Factory,
    private val expectedLengthStore: ExpectedContentLengthStore,
    private val onIncompatibleResource: (cacheKey: String, newTotalBytes: Long) -> Unit,
    private val uriParser: (String) -> Uri,
    private val uriFormatter: (Uri) -> String,
) : DataSource {
    private val transferListeners = CopyOnWriteArrayList<TransferListener>()
    private var activeDelegate: DataSource? = null
    private var logicalUri: Uri? = null

    private var activeCacheKey: String? = null
    private var activeSongType: SongType? = null
    private var activeDiagnosticTag: cn.partialy.pm.logging.trace.LogTraceTag? = null
    private var rootDataSpec: DataSpec? = null
    private var currentReadOffset: Long = 0L
    private var expectedEndOffsetExclusive: Long? = null
    private var knownTotalResourceBytes: Long? = null
    private var inStreamResumeCount: Int = 0

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
        activeDelegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        close()
        val rawUri = uriFormatter(dataSpec.uri)
        val cacheKey = LogicalMediaUri.parse(rawUri)
            ?: throw IOException("unsupported logical media URI: $rawUri")
        val descriptor = registry.descriptor(cacheKey)
            ?: throw IOException("origin descriptor is not registered for cache key: $cacheKey")

        logicalUri = dataSpec.uri
        activeCacheKey = cacheKey
        activeSongType = descriptor.song.type
        activeDiagnosticTag = descriptor.diagnosticTag?.takeIf {
            it.accountScope == cn.partialy.pm.logging.PmLoggerRuntime.currentAccountScopeOrGuest()
        } ?: cn.partialy.pm.logging.trace.LogTraceTag(
            cn.partialy.pm.logging.trace.LogTrace.newTrace(),
            cn.partialy.pm.logging.LogCategory.PLAYBACK,
            source = descriptor.song.type.name,
            accountScope = cn.partialy.pm.logging.PmLoggerRuntime.currentAccountScopeOrGuest(),
        )
        rootDataSpec = dataSpec
        currentReadOffset = dataSpec.position
        inStreamResumeCount = 0

        return try {
            openSegmentWithValidation(dataSpec, allowTokenRefresh = true)
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            val delegate = activeDelegate ?: throw IOException("data source is not open")
            val bytesRead = delegate.read(buffer, offset, length)
            if (bytesRead > 0) {
                currentReadOffset += bytesRead
                return bytesRead
            }
            if (bytesRead != C.RESULT_END_OF_INPUT) {
                return bytesRead
            }

            val expectedEnd = expectedEndOffsetExclusive
            if (expectedEnd == null || currentReadOffset >= expectedEnd) {
                return C.RESULT_END_OF_INPUT
            }

            val cacheKey = activeCacheKey ?: return C.RESULT_END_OF_INPUT
            val rootSpec = rootDataSpec ?: return C.RESULT_END_OF_INPUT
            if (inStreamResumeCount >= MAX_IN_STREAM_RESUME_ATTEMPTS) {
                throw PrematureEofIOException(
                    cacheKey = cacheKey,
                    bytesReadTotal = currentReadOffset,
                    expectedTotalBytes = knownTotalResourceBytes ?: expectedEnd,
                )
            }

            inStreamResumeCount += 1
            val remainingLength = if (rootSpec.length == C.LENGTH_UNSET.toLong()) {
                C.LENGTH_UNSET.toLong()
            } else {
                (expectedEnd - currentReadOffset).coerceAtLeast(1L)
            }
            val resumeSpec = rootSpec.buildUpon()
                .setPosition(currentReadOffset)
                .setLength(remainingLength)
                .build()
            openSegmentWithValidation(resumeSpec, allowTokenRefresh = true)
        }
    }

    // CacheDataSource 只能看到逻辑 URI，禁止把源站 URL 写入 redirected URI metadata。
    override fun getUri(): Uri? = logicalUri

    override fun getResponseHeaders(): Map<String, List<String>> =
        activeDelegate?.responseHeaders ?: emptyMap()

    override fun close() {
        logicalUri = null
        activeCacheKey = null
        activeDiagnosticTag = null
        activeSongType = null
        rootDataSpec = null
        currentReadOffset = 0L
        expectedEndOffsetExclusive = null
        knownTotalResourceBytes = null
        inStreamResumeCount = 0
        closeDelegate()
    }

    private fun openSegmentWithValidation(
        segmentSpec: DataSpec,
        allowTokenRefresh: Boolean,
    ): Long {
        val cacheKey = activeCacheKey ?: throw IOException("missing cache key")
        val songType = activeSongType ?: throw IOException("missing song type")
        val resolvedUrl = registry.resolveBlocking(cacheKey)
        val openedLength = try {
            openFreshDelegate(segmentSpec.withResolvedUri(resolvedUrl, songType))
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            if (!allowTokenRefresh || (error.responseCode != 401 && error.responseCode != 403)) {
                throw error
            }
            val refreshedUrl = registry.refreshAfterRejectionBlocking(cacheKey, resolvedUrl)
            openFreshDelegate(segmentSpec.withResolvedUri(refreshedUrl, songType))
        }

        val delegate = activeDelegate ?: throw IOException("delegate closed unexpectedly")
        val headers = delegate.responseHeaders
        val contentRange = parseContentRange(headers.firstHeader("Content-Range"))

        val totalResourceBytes: Long?
        val segmentBytesAvailable: Long?

        if (contentRange != null) {
            if (contentRange.start != segmentSpec.position) {
                throw IOException(
                    "unexpected Content-Range start for $cacheKey: expected=${segmentSpec.position}, actual=${contentRange.start}",
                )
            }
            totalResourceBytes = contentRange.totalBytes
            val rangeSpan = contentRange.endInclusive - contentRange.start + 1L
            segmentBytesAvailable = if (segmentSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(segmentSpec.length, rangeSpan)
            } else {
                rangeSpan
            }
        } else {
            if (segmentSpec.position > 0L) {
                throw IOException("origin ignored Range header at position=${segmentSpec.position} for $cacheKey")
            }
            val headerContentLength = headers.firstHeader("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
            val resolvedSegmentLen = openedLength.takeIf { it > 0L } ?: headerContentLength
            totalResourceBytes = if (segmentSpec.length == C.LENGTH_UNSET.toLong()) {
                resolvedSegmentLen
            } else {
                headerContentLength
            }
            segmentBytesAvailable = resolvedSegmentLen
        }

        if (totalResourceBytes != null && totalResourceBytes > 0L) {
            val previousExpected = expectedLengthStore.get(cacheKey)
            if (previousExpected != null && previousExpected > 0L && previousExpected != totalResourceBytes) {
                onIncompatibleResource(cacheKey, totalResourceBytes)
                throw IncompatibleCacheResourceException(cacheKey, previousExpected, totalResourceBytes)
            }
            if (previousExpected == null || previousExpected <= 0L) {
                expectedLengthStore.put(cacheKey, totalResourceBytes)
            }
            knownTotalResourceBytes = totalResourceBytes
        }

        expectedEndOffsetExclusive = segmentBytesAvailable
            ?.takeIf { it > 0L }
            ?.let { segmentSpec.position + it }

        return openedLength
    }

    private fun closeDelegate() {
        val delegate = activeDelegate
        activeDelegate = null
        delegate?.close()
    }

    private fun openFreshDelegate(dataSpec: DataSpec): Long {
        closeDelegate()
        val delegate = cn.partialy.pm.logging.network.Media3DiagnosticDataSource
            .factory(httpDataSourceFactory, activeDiagnosticTag).createDataSource()
        transferListeners.forEach(delegate::addTransferListener)
        activeDelegate = delegate
        return try {
            delegate.open(dataSpec)
        } catch (error: Throwable) {
            activeDelegate = null
            try {
                delegate.close()
            } catch (closeError: Throwable) {
                error.addSuppressed(closeError)
            }
            throw error
        }
    }

    private fun OriginUrlRegistry.resolveBlocking(cacheKey: String): String =
        runBlocking(activeDiagnosticTag?.let { cn.partialy.pm.logging.trace.RequestTraceContext(it) }
            ?: kotlin.coroutines.EmptyCoroutineContext) { resolve(cacheKey) }

    private fun OriginUrlRegistry.refreshAfterRejectionBlocking(
        cacheKey: String,
        rejectedUrl: String,
    ): String = runBlocking(activeDiagnosticTag?.let { cn.partialy.pm.logging.trace.RequestTraceContext(it) }
        ?: kotlin.coroutines.EmptyCoroutineContext) { refreshAfterRejection(cacheKey, rejectedUrl) }

    private fun DataSpec.withResolvedUri(url: String, songType: SongType): DataSpec = buildUpon()
        .setUri(uriParser(url))
        .setHttpRequestHeaders(httpRequestHeaders + musicServiceMediaHeaders(songType, url))
        .build()

    private data class ParsedContentRange(
        val start: Long,
        val endInclusive: Long,
        val totalBytes: Long?,
    )

    private fun parseContentRange(raw: String?): ParsedContentRange? {
        if (raw.isNullOrBlank()) return null
        val match = CONTENT_RANGE_REGEX.matchEntire(raw.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()?.takeIf { it > end }
        return ParsedContentRange(start = start, endInclusive = end, totalBytes = total)
    }

    private fun Map<String, List<String>>.firstHeader(name: String): String? =
        entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    class Factory(
        private val registry: OriginUrlRegistry,
        private val expectedLengthStore: ExpectedContentLengthStore = InMemoryExpectedContentLengthStore(),
        private val onIncompatibleResource: (cacheKey: String, newTotalBytes: Long) -> Unit = { _, _ -> },
        private val httpDataSourceFactory: DataSource.Factory = defaultHttpFactory(),
        private val uriParser: (String) -> Uri = Uri::parse,
        private val uriFormatter: (Uri) -> String = Uri::toString,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = RefreshingOriginDataSource(
            registry = registry,
            httpDataSourceFactory = httpDataSourceFactory,
            expectedLengthStore = expectedLengthStore,
            onIncompatibleResource = onIncompatibleResource,
            uriParser = uriParser,
            uriFormatter = uriFormatter,
        )

        companion object {
            private const val HTTP_TIMEOUT_MILLIS = 20_000

            private fun defaultHttpFactory(): DataSource.Factory =
                DefaultHttpDataSource.Factory()
                    .setConnectTimeoutMs(HTTP_TIMEOUT_MILLIS)
                    .setReadTimeoutMs(HTTP_TIMEOUT_MILLIS)
        }
    }

    companion object {
        private const val MAX_IN_STREAM_RESUME_ATTEMPTS = 2
        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
    }
}
