package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapMusicSources

internal enum class MusicApiRoute { DIRECT, PROXY, DIRECT_WITH_SEARCH_FALLBACK, LEGACY, SERVER }
internal enum class MusicApiOperation {
    SONG_SEARCH, SUGGEST, HOT_SEARCH, MATCH, PERSONAL_CLOUD, PLAYBACK_LINK, DOWNLOAD_LINK, SYSTEM,
    COMMENTS, QUALITY_INFO, HOT_RANK, PLAYLIST, PLAYLIST_SEARCH, PLAYLIST_CATEGORIES, PLAYLIST_DETAIL, PLAYLIST_TRACKS, PLAYLIST_LIST, ACCOUNT_PLAYLIST,
    DAILY, ARTIST, ALBUM, METADATA, METADATA_AUX, LYRICS, FAVORITE, ACCOUNT, REFRESH, LOGIN, SHARE_PARSE, HOME
}

internal data class MusicApiRouteTicket(val mode: String, val revision: Long) {
    val cacheSuffix: String get() = "$mode|$revision"
}

internal data class MusicApiRouteDecision(
    val source: String,
    val protocolSource: String,
    val operation: MusicApiOperation,
    val route: MusicApiRoute,
    val revision: Long,
    val allowFallback: Boolean,
    val cacheNamespace: String,
)

internal object MusicApiRoutePolicy {
    val plannedSources = setOf("kg", "kg-lite", "wy", "kw", "qq", "migu")
    private val kgProtocolOperationsForKl = setOf(
        MusicApiOperation.COMMENTS,
        MusicApiOperation.LYRICS,
        MusicApiOperation.SUGGEST,
        MusicApiOperation.HOT_SEARCH,
        MusicApiOperation.METADATA,
    )
    private val migrated = mapOf(
        MusicApiOperation.SONG_SEARCH to setOf("kg", "wy", "qq", "kg-lite"),
        MusicApiOperation.SUGGEST to setOf("kg"),
        MusicApiOperation.HOT_SEARCH to setOf("kg"),
        MusicApiOperation.COMMENTS to setOf("kg", "wy", "qq", "kg-lite"),
        MusicApiOperation.LYRICS to setOf("kg", "wy", "qq", "kg-lite"),
        MusicApiOperation.QUALITY_INFO to setOf("kg", "wy", "qq", "kg-lite"),
        MusicApiOperation.PLAYLIST_SEARCH to setOf("kg", "wy", "qq"),
        MusicApiOperation.PLAYLIST_CATEGORIES to setOf("kg", "wy", "qq"),
        MusicApiOperation.METADATA to setOf("kg", "kg-lite", "wy", "qq"),
        MusicApiOperation.METADATA_AUX to setOf("kg"),
        MusicApiOperation.PLAYLIST_DETAIL to setOf("kg", "wy"),
        MusicApiOperation.PLAYLIST_TRACKS to setOf("kg", "wy", "qq"),
        MusicApiOperation.PLAYLIST_LIST to setOf("kg", "wy", "qq"),
        MusicApiOperation.HOME to setOf("kg", "wy"),
        MusicApiOperation.ARTIST to setOf("kg", "wy", "qq"),
        MusicApiOperation.ALBUM to setOf("kg", "wy", "qq"),
    )

    fun protocolSource(source: String, operation: MusicApiOperation): String =
        if (source == "kg-lite" && operation in kgProtocolOperationsForKl) "kg" else source

    fun ticket(sources: BootstrapMusicSources?) = MusicApiRouteTicket(
        if (sources?.apiRouteMode == "proxy") "proxy" else "direct",
        sources?.apiRouteRevision?.coerceAtLeast(0) ?: 0,
    )

    fun route(ticket: MusicApiRouteTicket, source: String, operation: MusicApiOperation, directOnly: Boolean = false): MusicApiRoute {
        if (operation in setOf(MusicApiOperation.PLAYBACK_LINK, MusicApiOperation.DOWNLOAD_LINK, MusicApiOperation.SYSTEM)) return MusicApiRoute.SERVER
        if (operation == MusicApiOperation.MATCH) {
            return if (source in setOf("kg", "wy", "qq")) MusicApiRoute.DIRECT else MusicApiRoute.LEGACY
        }
        if (operation == MusicApiOperation.PERSONAL_CLOUD) {
            return if (source in setOf("kg", "wy")) MusicApiRoute.DIRECT else MusicApiRoute.LEGACY
        }
        if (source !in plannedSources || source !in migrated[operation].orEmpty()) return MusicApiRoute.LEGACY
        if (directOnly) return MusicApiRoute.DIRECT
        if (ticket.mode == "proxy") return MusicApiRoute.PROXY
        return if (operation == MusicApiOperation.SONG_SEARCH) MusicApiOperation.SONG_SEARCH.let { MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK } else MusicApiRoute.DIRECT
    }

    fun decide(
        ticket: MusicApiRouteTicket,
        source: String,
        operation: MusicApiOperation,
        directOnly: Boolean = false,
    ): MusicApiRouteDecision {
        val resolvedRoute = route(ticket, source, operation, directOnly)
        val proto = protocolSource(source, operation)
        val allowFallback = resolvedRoute == MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK
        val ns = "$source|$proto|${resolvedRoute.name.lowercase()}|${ticket.cacheSuffix}"
        return MusicApiRouteDecision(
            source = source,
            protocolSource = proto,
            operation = operation,
            route = resolvedRoute,
            revision = ticket.revision,
            allowFallback = allowFallback,
            cacheNamespace = ns,
        )
    }

    fun canFallback(status: Int?): Boolean = status != null && (status in 500..599 || status == 408)
}

internal fun logMusicApiRoute(
    ticket: MusicApiRouteTicket,
    source: String,
    operation: MusicApiOperation,
    route: MusicApiRoute,
    fallback: Boolean = false,
    protocolSource: String = MusicApiRoutePolicy.protocolSource(source, operation),
    hostname: String? = null,
    cacheStatus: String? = null,
    elapsedMs: Long? = null,
    fallbackReason: String? = null,
) {
    runCatching {
        val parent = cn.partialy.pm.logging.trace.RequestTraceContext.snapshot()
        val fields = buildMap {
            put("route_mode", ticket.mode)
            put("api_route", route.name.lowercase())
            put("route_operation", operation.name.lowercase())
            put("protocol_source", protocolSource)
            put("route_reason", if (fallback) (fallbackReason ?: "search-fallback") else "configured")
            if (!hostname.isNullOrBlank()) put("hostname", hostname)
            if (!cacheStatus.isNullOrBlank()) put("cache_status", cacheStatus)
            if (elapsedMs != null && elapsedMs >= 0) put("elapsed_ms", elapsedMs.toString())
        }
        cn.partialy.pm.logging.PmLoggerRuntime.getOrNull()?.info(
            category = cn.partialy.pm.logging.LogCategory.SEARCH,
            eventName = "music_api_route", message = "音乐接口路由",
            fields = fields,
            trace = parent?.context, source = source.uppercase(),
            accountScope = parent?.accountScope ?: cn.partialy.pm.logging.PmLoggerRuntime.currentAccountScopeOrGuest(),
        )
    }
}
