package cn.partialy.pm.player.cache

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class Media3CacheResourceSnapshot(
    val cacheKey: String,
    val totalBytes: Long,
    val cachedBytes: Long,
    val status: PlaybackCacheStatus,
)

/** Media3 Span 的唯一事实来源，并在模块生命周期内只持有一个 [SimpleCache]。 */
@Singleton
@UnstableApi
class Media3CacheStore @Inject constructor(
    @ApplicationContext context: Context,
    private val expectedLengthStore: ExpectedContentLengthStore,
) {
    private val applicationContext = context.applicationContext
    private val cacheResource = ReopenableSingletonResource(
        create = ::createCache,
        close = SimpleCache::release,
    )

    fun snapshot(cacheKey: String): Media3CacheResourceSnapshot = cacheResource.use { cache ->
        snapshot(cache, cacheKey)
    }

    private fun snapshot(cache: SimpleCache, cacheKey: String): Media3CacheResourceSnapshot {
        val rawMetadataLength = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
        val metadataLength = rawMetadataLength
            .takeUnless { it == C.LENGTH_UNSET.toLong() || it <= 0L }
            ?: 0L
        val expectedLength = (expectedLengthStore.get(cacheKey) ?: 0L).coerceAtLeast(0L)

        // 若 Media3 曾因提前 EOF 写入缩短后的 exo_len，则用可信预期总长立即修复元数据
        if (expectedLength > 0L && metadataLength in 1L until expectedLength) {
            val mutations = ContentMetadataMutations()
            ContentMetadataMutations.setContentLength(mutations, expectedLength)
            cache.applyContentMetadataMutations(cacheKey, mutations)
        }

        val totalBytes = maxOf(metadataLength, expectedLength)
        val contiguousBytes = if (totalBytes > 0L) {
            cache.getCachedLength(cacheKey, 0L, totalBytes)
        } else {
            0L
        }
        val status = CacheCoverage.evaluate(totalBytes, contiguousBytes)
        val cachedBytes = if (status == PlaybackCacheStatus.READY) {
            totalBytes
        } else {
            cache.getCachedBytes(cacheKey, 0L, Long.MAX_VALUE).coerceAtLeast(0L)
        }
        return Media3CacheResourceSnapshot(
            cacheKey = cacheKey,
            totalBytes = totalBytes,
            cachedBytes = cachedBytes,
            status = status,
        )
    }

    /**
     * 针对历史遗留或已知歌曲时长的截断自愈：
     * 1. 若已知预期总长且当前记录被缩短，回写完整总长使后续读取继续补齐；
     * 2. 若无预期总长但缓存体积明显低于歌曲已知时长对应的最小合理字节数（或提前结束时强制重置），清除单曲异常缓存。
     */
    fun repairTruncatedResource(
        cacheKey: String,
        expectedDurationMs: Long?,
        forceResetIfUnverified: Boolean = false,
    ): Boolean = cacheResource.use { cache ->
        val rawMetadataLength = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
        val metadataLength = rawMetadataLength
            .takeUnless { it == C.LENGTH_UNSET.toLong() || it <= 0L }
            ?: 0L
        val expectedLength = (expectedLengthStore.get(cacheKey) ?: 0L).coerceAtLeast(0L)
        if (expectedLength > 0L && metadataLength in 1L until expectedLength) {
            val mutations = ContentMetadataMutations()
            ContentMetadataMutations.setContentLength(mutations, expectedLength)
            cache.applyContentMetadataMutations(cacheKey, mutations)
            return@use true
        }
        if (expectedLength == 0L && metadataLength > 0L) {
            val belowMinBitrate = expectedDurationMs != null &&
                expectedDurationMs >= MIN_DURATION_CHECK_MS &&
                metadataLength < (expectedDurationMs / 1000L) * MIN_PLAUSIBLE_BYTES_PER_SEC
            if (belowMinBitrate || forceResetIfUnverified) {
                cache.removeResource(cacheKey)
                return@use true
            }
        }
        false
    }

    fun snapshot(): PlaybackCacheSnapshot = cacheResource.use(::snapshot)

    private fun snapshot(cache: SimpleCache): PlaybackCacheSnapshot {
        val entries = cache.keys.map { cacheKey -> snapshot(cache, cacheKey) }
        return PlaybackCacheSnapshot(
            usedBytes = cache.cacheSpace.coerceAtLeast(0L),
            entryCount = entries.size,
            readyCount = entries.count { it.status == PlaybackCacheStatus.READY },
            partialCount = entries.count { it.status == PlaybackCacheStatus.PARTIAL },
        )
    }

    fun remove(cacheKey: String): PlaybackCacheSnapshot = cacheResource.use { cache ->
        if (cacheKey.isNotBlank()) {
            cache.removeResource(cacheKey)
            expectedLengthStore.remove(cacheKey)
        }
        snapshot(cache)
    }

    fun clear(): PlaybackCacheSnapshot = cacheResource.use { cache ->
        cache.keys.toList().forEach(cache::removeResource)
        expectedLengthStore.clear()
        snapshot(cache)
    }

    fun mediaSourceFactory(registry: OriginUrlRegistry): MediaSource.Factory {
        val cache = cacheResource.get()
        val upstreamFactory = createValidatedOriginFactory(cache, registry)
        val cacheDataSourceFactory: (String) -> DataSource = { _ ->
            CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(CACHE_FRAGMENT_BYTES),
            )
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        }
        val directDataSourceFactory = DefaultDataSource.Factory(applicationContext)
        val routingDataSourceFactory = DataSource.Factory {
            PlaybackRoutingDataSource(
                cacheDataSourceFactory = cacheDataSourceFactory,
                directDataSourceFactory = directDataSourceFactory,
                context = applicationContext,
                registry = registry,
            )
        }
        return ProgressiveMediaSource.Factory(routingDataSourceFactory)
            .setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                    if (PlaceholderMediaException.find(loadErrorInfo.exception) != null ||
                        cn.partialy.pm.network.auth.GuestPlaybackQuotaException.find(loadErrorInfo.exception) != null ||
                        cn.partialy.pm.network.api.PlaybackQualityChangedException.find(loadErrorInfo.exception) != null ||
                        cn.partialy.pm.player.source.NoAvailableSourceException.find(loadErrorInfo.exception) != null
                    ) {
                        return C.TIME_UNSET
                    }
                    return super.getRetryDelayMsFor(loadErrorInfo)
                }
            })
    }

    /**
     * 创建后台整首全速缓存写入器：
     * - 与播放器共用同一个 [SimpleCache] 与 [OriginUrlRegistry]（避免重复取链扣次）；
     * - 使用 512 KB 分片快速提交释放写锁，且不设置 FLAG_IGNORE_CACHE_ON_ERROR，确保断流保留已写入分片。
     */
    fun createFullCacheWriter(
        cacheKey: String,
        registry: OriginUrlRegistry,
        progressListener: CacheWriter.ProgressListener? = null,
    ): CacheWriter {
        val cache = cacheResource.get()
        val writerDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(CACHE_FRAGMENT_BYTES),
            )
            .setUpstreamDataSourceFactory(createValidatedOriginFactory(cache, registry))
            .createDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(LogicalMediaUri.create(cacheKey).toString())
            .setKey(cacheKey)
            .build()
        return CacheWriter(
            writerDataSource,
            dataSpec,
            ByteArray(FULL_CACHE_BUFFER_BYTES),
            progressListener,
        )
    }

    fun release() {
        cacheResource.release()
    }

    private fun createValidatedOriginFactory(
        cache: SimpleCache,
        registry: OriginUrlRegistry,
    ): RefreshingOriginDataSource.Factory = RefreshingOriginDataSource.Factory(
        registry = registry,
        expectedLengthStore = expectedLengthStore,
        onIncompatibleResource = { key, newTotalBytes ->
            cache.removeResource(key)
            expectedLengthStore.put(key, newTotalBytes)
        },
    )

    private fun createCache(): SimpleCache {
        val cache = SimpleCache(
            File(applicationContext.cacheDir, AUDIO_CACHE_DIR).apply { mkdirs() },
            LeastRecentlyUsedCacheEvictor(SettingsPrefs.getAudioCacheMaxBytes(applicationContext)),
            StandaloneDatabaseProvider(applicationContext),
        )
        return try {
            // 兼容旧版本曾写入的真实重定向地址：只移除 metadata，不删除 Span 或目录记录。
            cache.keys.forEach { cacheKey ->
                val metadata = cache.getContentMetadata(cacheKey)
                if (ContentMetadata.getRedirectedUri(metadata) != null) {
                    val mutations = ContentMetadataMutations()
                    ContentMetadataMutations.setRedirectedUri(mutations, null)
                    cache.applyContentMetadataMutations(cacheKey, mutations)
                }
            }
            cache
        } catch (error: Throwable) {
            try {
                cache.release()
            } catch (releaseError: Throwable) {
                error.addSuppressed(releaseError)
            }
            throw error
        }
    }

    companion object {
        private const val AUDIO_CACHE_DIR = "audio_player_cache"
        private const val CACHE_FRAGMENT_BYTES = 512L * 1024L
        private const val FULL_CACHE_BUFFER_BYTES = 128 * 1024
        private const val MIN_DURATION_CHECK_MS = 15_000L
        private const val MIN_PLAUSIBLE_BYTES_PER_SEC = 4 * 1024L
    }
}

/** 队列占位项（pm://placeholder/...）被底层预加载打开时抛出的受控异常，禁止重试且不计入故障。 */
class PlaceholderMediaException(uri: String) : IOException("placeholder media item is not directly playable: $uri") {
    companion object {
        fun find(error: Throwable?): PlaceholderMediaException? =
            generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
                .take(16)
                .filterIsInstance<PlaceholderMediaException>()
                .firstOrNull()
    }
}

/** 逻辑在线 URI 进入缓存链路，本地 content/file URI 直接读取。 */
@UnstableApi
private class PlaybackRoutingDataSource(
    private val cacheDataSourceFactory: (String) -> DataSource,
    private val directDataSourceFactory: DataSource.Factory,
    private val context: Context,
    private val registry: OriginUrlRegistry,
) : DataSource {
    private val transferListeners = mutableListOf<TransferListener>()
    private var activeDelegate: DataSource? = null
    private var localLease: java.io.Closeable? = null

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
        activeDelegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        close()
        val rawUri = dataSpec.uri.toString()
        if (rawUri.startsWith(cn.partialy.pm.player.MediaItemFactory.PLACEHOLDER_URI_PREFIX)) {
            throw PlaceholderMediaException(rawUri)
        }
        val cacheKey = LogicalMediaUri.parse(rawUri)
        return try {
            val uri = dataSpec.uri
            cacheKey?.let(registry::requireAllowed)
            val reference = when (uri.scheme) {
                "content" -> uri.toString()
                "file", null -> uri.path?.takeIf { it.startsWith("/") }
                else -> null
            }
            if (reference != null) {
                localLease = cn.partialy.pm.download.storage.DownloadReferenceLeases.read(context, reference)
                    ?: throw IOException("文件正在修复或删除")
                if (cn.partialy.pm.download.task.UriRepairJournal.hasUnresolved(context, reference)) {
                    throw IOException("文件修复尚未恢复")
                }
                val expectedSignature = dataSpec.key
                    ?.takeIf { it.startsWith(cn.partialy.pm.localmedia.OfflineSongFile.MEDIA_KEY_PREFIX) }
                    ?.removePrefix(cn.partialy.pm.localmedia.OfflineSongFile.MEDIA_KEY_PREFIX)
                    ?.takeIf(String::isNotBlank)
                if (expectedSignature != null &&
                    cn.partialy.pm.localmedia.LocalFileSignature.reference(context, reference) != expectedSignature) {
                    throw IOException("本地音频文件已变化")
                }
            }
                        val delegate = when{
                uri.scheme==cn.partialy.pm.customsource.security.CustomPlaybackHandles.SCHEME -> cn.partialy.pm.customsource.security.CustomPlaybackDataSource()
                cacheKey!=null -> cacheDataSourceFactory(cacheKey)
                else -> directDataSourceFactory.createDataSource()
            }
            transferListeners.forEach(delegate::addTransferListener)
            activeDelegate = delegate
            delegate.open(dataSpec)
        } catch (error: Throwable) {
            try { close() } catch (closeError: Throwable) { error.addSuppressed(closeError) }
            throw error
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        activeDelegate?.read(buffer, offset, length)
            ?: throw IOException("data source is not open")

    override fun getUri(): Uri? = activeDelegate?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        activeDelegate?.responseHeaders ?: emptyMap()

    override fun close() {
        val delegate = activeDelegate
        activeDelegate = null
        try { delegate?.close() } finally {
            localLease?.close()
            localLease = null
        }
    }
}
