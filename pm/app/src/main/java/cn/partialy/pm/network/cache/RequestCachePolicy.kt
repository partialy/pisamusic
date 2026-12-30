package cn.partialy.pm.network.cache

import cn.partialy.pm.model.ClientRequestCachePolicy

/**
 * 统一公共 JSON 请求缓存档位。
 * 默认值由客户端内置，支持服务端通过 bootstrap.clientRequestCache.tierTtlSec 动态覆盖。
 */
enum class CacheTier(
    val policyKey: String,
    val defaultTtlMs: Long,
    val defaultStaleMs: Long,
) {
    ARCHIVE("archive", 30L * 86_400_000L, 90L * 86_400_000L),
    STATIC("static", 7L * 86_400_000L, 30L * 86_400_000L),
    SEMI_STATIC("semiStatic", 86_400_000L, 7L * 86_400_000L),
    DYNAMIC("dynamic", 2L * 3_600_000L, 86_400_000L),
    VOLATILE("volatile", 5L * 60_000L, 5L * 60_000L),
    DAILY("daily", 86_400_000L, 2L * 86_400_000L),
}

/**
 * 已登记的公共 JSON 业务缓存操作注册表。
 * 业务方只需引用枚举并传递结构化参数，禁止在请求路径中硬编码 TTL。
 */
enum class PublicCacheOperation(
    val policyKey: String,
    val tier: CacheTier,
    val preloadable: Boolean = false,
    val allowStaleOnError: Boolean = true,
    val customDefaultTtlMs: Long? = null,
    val customDefaultStaleMs: Long? = null,
) {
    SONG_SEARCH("songSearch", CacheTier.SEMI_STATIC),
    PLAYLIST_SEARCH("playlistSearch", CacheTier.SEMI_STATIC),
    CATEGORIES("categories", CacheTier.STATIC, preloadable = true),
    CATEGORY_LIST("categoryList", CacheTier.SEMI_STATIC),
    DAILY("daily", CacheTier.DAILY, preloadable = true, allowStaleOnError = false),
    HOT_SEARCH("hotSearch", CacheTier.DYNAMIC, preloadable = true),
    NEW_SONGS("newSongs", CacheTier.DYNAMIC, preloadable = true),
    SUGGEST("suggest", CacheTier.DYNAMIC),
    RECOMMENDED("recommended", CacheTier.DYNAMIC, preloadable = true),
    LYRICS("lyrics", CacheTier.ARCHIVE),
    COMMENTS("comments", CacheTier.VOLATILE, allowStaleOnError = false),
    COMMENT_REPLIES("commentReplies", CacheTier.VOLATILE, allowStaleOnError = false),
    METADATA("metadata", CacheTier.STATIC),
    PLAYLIST_DETAIL("playlistDetail", CacheTier.SEMI_STATIC, allowStaleOnError = false),
    PLAYLIST_TRACKS("playlistTracks", CacheTier.SEMI_STATIC, allowStaleOnError = false),
    FM_CATALOG("fmCatalog", CacheTier.SEMI_STATIC, preloadable = true),
    DISCOVER_LAYOUT("discoverLayout", CacheTier.DYNAMIC, preloadable = true),
    CLOUD_SEARCH("cloudSearch", CacheTier.DYNAMIC),
    CLOUD_TRACK("cloudTrack", CacheTier.DYNAMIC),
    RANKING_FAST("rankingFast", CacheTier.VOLATILE, customDefaultTtlMs = 300_000L, customDefaultStaleMs = 86_400_000L),
    RANKING_MEDIUM("rankingMedium", CacheTier.DYNAMIC, customDefaultTtlMs = 1_200_000L, customDefaultStaleMs = 86_400_000L),
    RANKING_SLOW("rankingSlow", CacheTier.DYNAMIC, customDefaultTtlMs = 3_600_000L, customDefaultStaleMs = 604_800_000L);

    val ttl: Long get() = customDefaultTtlMs ?: tier.defaultTtlMs
    val maxAge: Long get() = customDefaultStaleMs ?: tier.defaultStaleMs
}

/**
 * 统一的请求缓存策略解析器。
 *
 * 非 DAILY 业务 TTL 优先级：
 * sourceTtlSec["$source.$opKey"] > ttlSec[opKey] (>=0) > tierTtlSec[tier.policyKey] (>=0) > tier.defaultTtlMs
 */
object RequestCachePolicyResolver {
    const val DAY_MS = 86_400_000L
    const val SHANGHAI_OFFSET_MS = 8L * 3_600_000L
    const val MAX_TTL_SEC = 7_776_000L
    const val MAX_NEGATIVE_CACHE_MS = 120_000L
    const val MIN_CLEANUP_INTERVAL_MIN = 60
    const val MAX_CLEANUP_INTERVAL_MIN = 1440
    const val DEFAULT_CLEANUP_INTERVAL_MIN = 120

    private val NAMESPACE_PREFIXES = setOf(
        "true", "false", "ms", "music-service", "local", "online", "artist-v4", "native-v4",
    )

    fun resolveSource(namespace: String, explicitSource: String? = null): String {
        val explicit = explicitSource?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return explicit
        val parts = namespace.split('|', limit = 3)
        val first = parts.firstOrNull().orEmpty().trim().lowercase()
        return if (first in NAMESPACE_PREFIXES) {
            parts.getOrNull(1).orEmpty().trim().lowercase()
        } else {
            first
        }
    }

    fun resolveTtlMs(
        operation: PublicCacheOperation,
        policy: ClientRequestCachePolicy,
        namespace: String,
        explicitSource: String? = null,
    ): Long {
        if (operation == PublicCacheOperation.DAILY) return operation.tier.defaultTtlMs
        val source = resolveSource(namespace, explicitSource)
        val sourceOverride = if (source.isNotEmpty()) {
            policy.sourceTtlSec?.get("$source.${operation.policyKey}")
                ?.takeIf { it in 0L..MAX_TTL_SEC }
        } else {
            null
        }
        val opOverride = policy.ttlSec?.get(operation.policyKey)
            ?.takeIf { it in 0L..MAX_TTL_SEC }
        val tierOverride = policy.tierTtlSec?.get(operation.tier.policyKey)
            ?.takeIf { it in 0L..MAX_TTL_SEC }
        val seconds = sourceOverride ?: opOverride ?: tierOverride
        return seconds?.times(1000L) ?: operation.ttl
    }

    fun isAllowed(
        operation: PublicCacheOperation,
        policy: ClientRequestCachePolicy,
        localEnabled: Boolean,
        namespace: String,
        explicitSource: String? = null,
    ): Boolean {
        if (!policy.enabled || !policy.pmEnabled || !localEnabled) return false
        val source = resolveSource(namespace, explicitSource)
        return if (operation == PublicCacheOperation.DAILY) {
            policy.dailyEnabled && policy.sourceTtlSec?.get("$source.daily") != 0L
        } else {
            resolveTtlMs(operation, policy, namespace, explicitSource) > 0L
        }
    }

    fun resolveExpiryMs(
        operation: PublicCacheOperation,
        createdAt: Long,
        policy: ClientRequestCachePolicy,
        namespace: String,
        explicitSource: String? = null,
    ): Long {
        return if (operation == PublicCacheOperation.DAILY) {
            nextShanghaiMidnightMs(createdAt)
        } else {
            createdAt + resolveTtlMs(operation, policy, namespace, explicitSource)
        }
    }

    fun resolveStaleUntilMs(
        operation: PublicCacheOperation,
        createdAt: Long,
        policy: ClientRequestCachePolicy,
        namespace: String,
        explicitSource: String? = null,
    ): Long {
        val ttlMs = resolveTtlMs(operation, policy, namespace, explicitSource)
        return createdAt + maxOf(operation.maxAge, ttlMs)
    }

    fun isStaleAllowed(operation: PublicCacheOperation, policy: ClientRequestCachePolicy): Boolean =
        policy.staleOnError && operation.allowStaleOnError

    fun nextShanghaiMidnightMs(timestampMs: Long): Long =
        ((timestampMs + SHANGHAI_OFFSET_MS) / DAY_MS + 1L) * DAY_MS - SHANGHAI_OFFSET_MS

    fun shanghaiDayIndex(timestampMs: Long): Long =
        (timestampMs + SHANGHAI_OFFSET_MS) / DAY_MS

    fun cleanupIntervalMs(policy: ClientRequestCachePolicy): Long {
        val minutes = policy.cleanupIntervalMin
            .takeIf { it > 0 }
            ?: DEFAULT_CLEANUP_INTERVAL_MIN
        return minutes.coerceIn(MIN_CLEANUP_INTERVAL_MIN, MAX_CLEANUP_INTERVAL_MIN) * 60_000L
    }

    fun diskBudgetBytes(policy: ClientRequestCachePolicy): Long =
        policy.pmDiskMb.coerceIn(10, 500).toLong() * 1024L * 1024L
}
