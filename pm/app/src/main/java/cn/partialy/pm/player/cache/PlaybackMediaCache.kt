package cn.partialy.pm.player.cache

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType

data class PlaybackSwitchedMediaInfo(
    val actualSource: SongType,
    val actualSongId: String,
    val qualityKey: String,
    val isSwitched: Boolean,
    val policyRevision: Int = 0,
    val fromCache: Boolean = false,
    val actualSong: SongInfo? = null,
)

/**
 * 播放器、缓存管理和自动回退共同依赖的唯一缓存边界。
 *
 * 调用方不应感知物理缓存、播放地址刷新或目录索引的实现细节。
 */
@UnstableApi
interface PlaybackMediaCache {
    fun mediaItem(song: SongInfo, qualityKey: String): MediaItem

    fun mediaItemForActualSource(
        displaySong: SongInfo,
        actualSong: SongInfo,
        actualQualityKey: String,
        preResolvedUrl: String? = null,
        allowSameSourceFallback: Boolean = true,
        policyRevision: Int = 0,
        fromCache: Boolean = false,
    ): MediaItem = mediaItem(actualSong, actualQualityKey)

    fun isPhysicalCacheReady(actualSong: SongInfo, actualQualityKey: String): Boolean = false

    fun rememberPlaybackMapping(origin: SongInfo, requestedKey: String, actual: SongInfo, actualKey: String) {}
    fun cachedMappings(origin: SongInfo, requestedKey: String): List<PlaybackCacheCatalogCandidate> = emptyList()
    fun cachedSongVariants(song: SongInfo): List<PlaybackCacheCatalogCandidate> = emptyList()
    fun queryCachedSongs(keyword: String, offset: Int, limit: Int, status: PlaybackCacheStatus? = null): PlaybackCacheQueryPage =
        PlaybackCacheQueryPage(emptyList(), offset, false)

    fun switchedMediaInfoOf(mediaItem: MediaItem): PlaybackSwitchedMediaInfo? = null

    /** 确认指定档位的源站地址，复用进程内短期地址注册表。 */
    suspend fun prepareOrigin(song: SongInfo, qualityKey: String)

    fun bindResolvedOrigin(song: SongInfo, qualityKey: String, url: String) { error("Resolved origin binding unsupported") }

    fun placeholderMediaItem(song: SongInfo): MediaItem

    /** 返回该在线媒体项冻结的规范化实际音质；身份不一致或无法解析时返回 null。 */
    fun qualityKeyOf(song: SongInfo, mediaItem: MediaItem): String?

    fun mediaSourceFactory(): MediaSource.Factory

    fun cacheKeyOf(song: SongInfo, qualityKey: String): String

    fun register(song: SongInfo, qualityKey: String): PlaybackCacheIdentity

    fun syncEntry(song: SongInfo, qualityKey: String): PlaybackCacheEntry

    /** 命中完整本地缓存起播时递增命中次数；若物理缓存未就绪则忽略。 */
    fun recordCacheHit(cacheKey: String) {}

    /** 删除单条本地播放缓存（同时清理物理分片、目录及别名映射）并返回最新快照。 */
    fun removeCachedSong(cacheKey: String): PlaybackCacheSnapshot = snapshot()

    fun readySongs(
        qualityKeyOf: (SongInfo) -> String,
        limit: Int = 200,
    ): List<SongInfo>

    fun snapshot(): PlaybackCacheSnapshot

    fun clear(): PlaybackCacheSnapshot

    fun scheduleFullCache(
        song: SongInfo,
        qualityKey: String,
        startDelayMs: Long = 350L,
    ) {}

    fun cancelFullCache(cacheKey: String? = null) {}

    fun repairTruncatedResource(
        song: SongInfo,
        qualityKey: String,
        expectedDurationMs: Long?,
        forceResetIfUnverified: Boolean = false,
    ): Boolean = false

    /** renderer 重建时释放当前缓存实例，后续操作仍可按需重开。 */
    fun release()

    /** 播放器最终退出；等待在途门面操作后关闭，之后不可重开。 */
    fun shutdown()
}
