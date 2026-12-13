package cn.partialy.pm.player.cache

import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.player.PlayUrlGetter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

internal const val MUSIC_SERVICE_CACHE_SEPARATOR = "|ms="

/** 取链所需的稳定描述；源站 URL 不属于描述的一部分。 */
data class OriginUrlDescriptor(
    val song: SongInfo,
    val qualityKey: String,
    val qualityChoice: DownloadQualityChoice? = playbackQualityChoiceFromKey(qualityKey.substringBefore(MUSIC_SERVICE_CACHE_SEPARATOR)),
    val allowSameSourceFallback: Boolean = true,
    val diagnosticTag: cn.partialy.pm.logging.trace.LogTraceTag? = null,
)

/**
 * 进程内短期源站地址注册表。
 *
 * 每个缓存键独立串行取链，避免同一缓存缺口并发触发多次网络解析。解析结果不会落盘。
 */
@Singleton
class OriginUrlRegistry private constructor(
    private val resolver: suspend (OriginUrlDescriptor) -> String,
    private val routeIdentity: (OriginUrlDescriptor) -> Any?,
    private val nowMillis: () -> Long,
    private val ttlMillis: Long,
    private val allowed: (OriginUrlDescriptor) -> Boolean = { true },
) {
    @Inject
    constructor(playUrlGetter: PlayUrlGetter) : this(
        resolver = { descriptor ->
            if (playUrlGetter.cacheQualityKey(descriptor.song, descriptor.qualityKey) != descriptor.qualityKey) {
                throw IOException("音源地址已变更，请重新加载")
            }
            val accountGeneration = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
            val resolved = playUrlGetter.getUrl(
                descriptor.song,
                descriptor.qualityChoice,
                allowFallback = descriptor.allowSameSourceFallback &&
                    descriptor.qualityChoice !is DownloadQualityChoice.MusicService,
            )
            val rawQuality = descriptor.qualityKey.substringBefore(MUSIC_SERVICE_CACHE_SEPARATOR)
            val effectiveKey = resolved.effectiveQualityKey
            if (rawQuality == "auto" && !effectiveKey.isNullOrBlank()) {
                val effectiveChoice = playbackQualityChoiceFromKey(effectiveKey)
                val shouldRefresh = effectiveChoice == null ||
                    !playUrlGetter.isPlaybackChoiceAllowed(descriptor.song.type, effectiveChoice)
                throw cn.partialy.pm.network.api.PlaybackQualityChangedException(
                    effectiveKey = effectiveKey,
                    resolvedUrl = resolved.url,
                    songKey = "${descriptor.song.type}_${descriptor.song.id}",
                    accountGeneration = accountGeneration,
                    shouldRefreshPolicy = shouldRefresh,
                )
            }
            resolved.url
        },
        routeIdentity = { descriptor -> playUrlGetter.originRouteIdentity(descriptor.song) },
        nowMillis = System::currentTimeMillis,
        ttlMillis = DEFAULT_TTL_MILLIS,
        allowed = { playUrlGetter.isPlaybackCacheKeyAllowed(it.song, it.qualityKey) },
    )

    internal constructor(
        resolver: suspend (OriginUrlDescriptor) -> String,
        nowMillis: () -> Long,
    ) : this(resolver, { null }, nowMillis, DEFAULT_TTL_MILLIS)

    private data class ResolvedOrigin(
        val url: String,
        val resolvedAt: Long,
        val route: Any?,
    )

    private val descriptors = ConcurrentHashMap<String, OriginUrlDescriptor>()
    private val resolvedOrigins = ConcurrentHashMap<String, ResolvedOrigin>()
    private val resolutionLocks = ConcurrentHashMap<String, Mutex>()

    fun register(cacheKey: String, descriptor: OriginUrlDescriptor) {
        require(cacheKey.isNotBlank()) { "cacheKey must not be blank" }
        val account = cn.partialy.pm.logging.PmLoggerRuntime.currentAccountScopeOrGuest()
        val captured = descriptor.diagnosticTag ?: cn.partialy.pm.logging.trace.RequestTraceContext.snapshot()
        descriptors.compute(cacheKey) { _, previous ->
            val tag = captured?.takeIf { it.accountScope == account }
                ?: previous?.diagnosticTag?.takeIf { it.accountScope == account }
                ?: cn.partialy.pm.logging.trace.LogTraceTag(
                    cn.partialy.pm.logging.trace.LogTrace.newTrace(),
                    cn.partialy.pm.logging.LogCategory.PLAYBACK,
                    source = descriptor.song.type.name,
                    accountScope = account,
                )
            descriptor.copy(diagnosticTag = tag)
        }
    }

    fun descriptor(cacheKey: String): OriginUrlDescriptor? = descriptors[cacheKey]

    fun bindResolved(cacheKey: String, url: String) {
        requireAllowed(cacheKey)
        val descriptor = requireNotNull(descriptors[cacheKey])
        resolvedOrigins[cacheKey] = ResolvedOrigin(url.requireHttpUrl(), nowMillis(), routeIdentity(descriptor))
    }

    fun requireAllowed(cacheKey: String) {
        val descriptor = descriptors[cacheKey] ?: throw IOException("播放缓存描述不存在")
        if (!allowed(descriptor)) throw IOException("播放音质策略已变化，请重新播放")
    }

    suspend fun resolve(cacheKey: String): String {
        requireAllowed(cacheKey)
        val descriptor = descriptors[cacheKey]
            ?: throw IOException("origin descriptor is not registered for cache key: $cacheKey")
        resolvedOrigins[cacheKey]?.takeIf { isReusable(it, descriptor) }?.let { return it.url }

        return resolutionLocks.getOrPut(cacheKey) { Mutex() }.withLock {
            requireAllowed(cacheKey)
            resolvedOrigins[cacheKey]?.takeIf { isReusable(it, descriptor) }?.let { return@withLock it.url }
            resolveAndStore(cacheKey, descriptor)
        }
    }

    /**
     * 仅当当前地址仍是本次被源站拒绝的旧地址时刷新。
     *
     * 并发请求若已先完成刷新，后到的旧地址 401/403 直接复用新地址，不能把它再次失效。
     */
    suspend fun refreshAfterRejection(cacheKey: String, rejectedUrl: String): String {
        requireAllowed(cacheKey)
        val descriptor = descriptors[cacheKey]
            ?: throw IOException("origin descriptor is not registered for cache key: $cacheKey")
        return resolutionLocks.getOrPut(cacheKey) { Mutex() }.withLock {
            requireAllowed(cacheKey)
            resolvedOrigins[cacheKey]
                ?.takeIf { isReusable(it, descriptor) }
                ?.takeIf { it.url != rejectedUrl }
                ?.let { return@withLock it.url }
            resolveAndStore(cacheKey, descriptor)
        }
    }

    /** 仅在播放器彻底释放后调用，活跃队列期间不淘汰 descriptor。 */
    fun clear() {
        descriptors.clear()
        resolvedOrigins.clear()
        resolutionLocks.clear()
    }

    private suspend fun resolveAndStore(
        cacheKey: String,
        descriptor: OriginUrlDescriptor,
    ): String {
        val route = routeIdentity(descriptor)
        if (!allowed(descriptor)) throw IOException("播放音质策略已变化")
        val resolvedUrl = resolver(descriptor).requireHttpUrl()
        if (!allowed(descriptor)) throw IOException("播放音质策略已变化")
        resolvedOrigins[cacheKey] = ResolvedOrigin(
            url = resolvedUrl,
            resolvedAt = nowMillis(),
            route = route,
        )
        return resolvedUrl
    }

    private fun isReusable(origin: ResolvedOrigin, descriptor: OriginUrlDescriptor): Boolean {
        val age = nowMillis() - origin.resolvedAt
        return age >= 0L && age < ttlMillis && origin.route == routeIdentity(descriptor)
    }

    private fun String.requireHttpUrl(): String {
        val parsed = runCatching { URI(this) }.getOrNull()
        if (parsed?.scheme !in HTTP_SCHEMES || parsed?.host.isNullOrBlank()) {
            throw IOException("play url resolver returned a non-HTTP URL")
        }
        return this
    }

    companion object {
        const val DEFAULT_TTL_MILLIS = 5 * 60 * 1000L
        private val HTTP_SCHEMES = setOf("http", "https")
    }
}
