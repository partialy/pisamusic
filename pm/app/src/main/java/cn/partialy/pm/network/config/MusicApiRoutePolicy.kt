package cn.partialy.pm.network.config

import cn.partialy.pm.model.BootstrapMusicSources

internal enum class MusicApiRoute { DIRECT, PROXY, DIRECT_WITH_SEARCH_FALLBACK, LEGACY, SERVER }
internal enum class MusicApiOperation {
    SONG_SEARCH, SUGGEST, HOT_SEARCH, MATCH, PERSONAL_CLOUD, PLAYBACK_LINK, DOWNLOAD_LINK, SYSTEM,
    COMMENTS, QUALITY_INFO, HOT_RANK, PLAYLIST, PLAYLIST_SEARCH, ACCOUNT_PLAYLIST,
    DAILY, ARTIST, ALBUM, METADATA, LYRICS, FAVORITE, ACCOUNT, REFRESH, LOGIN, SHARE_PARSE, HOME
}

internal data class MusicApiRouteTicket(val mode: String, val revision: Long) {
    val cacheSuffix: String get() = "$mode|$revision"
}

internal object MusicApiRoutePolicy {
    val plannedSources = setOf("kg", "kg-lite", "wy", "kw", "qq", "migu")
    private val migrated = mapOf(
        MusicApiOperation.SONG_SEARCH to setOf("kg", "wy"),
        MusicApiOperation.SUGGEST to setOf("kg"),
        MusicApiOperation.HOT_SEARCH to setOf("kg"),
    )
    fun ticket(sources: BootstrapMusicSources?) = MusicApiRouteTicket(
        if (sources?.apiRouteMode == "proxy") "proxy" else "direct",
        sources?.apiRouteRevision?.coerceAtLeast(0) ?: 0,
    )
    fun route(ticket: MusicApiRouteTicket, source: String, operation: MusicApiOperation, directOnly: Boolean = false): MusicApiRoute {
        if (operation in setOf(MusicApiOperation.PLAYBACK_LINK, MusicApiOperation.DOWNLOAD_LINK, MusicApiOperation.SYSTEM)) return MusicApiRoute.SERVER
        if (operation in setOf(MusicApiOperation.MATCH, MusicApiOperation.PERSONAL_CLOUD)) {
            return if (source in setOf("kg", "wy")) MusicApiRoute.DIRECT else MusicApiRoute.LEGACY
        }
        if (source !in plannedSources || source !in migrated[operation].orEmpty()) return MusicApiRoute.LEGACY
        if (directOnly) return MusicApiRoute.DIRECT
        if (ticket.mode == "proxy") return MusicApiRoute.PROXY
        return if (operation == MusicApiOperation.SONG_SEARCH) MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK else MusicApiRoute.DIRECT
    }
    fun canFallback(status: Int?): Boolean = status == null || status in 500..599 || status == 408
}

internal fun logMusicApiRoute(ticket: MusicApiRouteTicket, source: String, operation: MusicApiOperation, route: MusicApiRoute, fallback: Boolean = false) {
    runCatching {
        val parent = cn.partialy.pm.logging.trace.RequestTraceContext.snapshot()
        cn.partialy.pm.logging.PmLoggerRuntime.getOrNull()?.info(
            category = cn.partialy.pm.logging.LogCategory.SEARCH,
            eventName = "music_api_route", message = "音乐接口路由",
            fields = mapOf("route_mode" to ticket.mode, "api_route" to route.name.lowercase(),
                "route_operation" to operation.name.lowercase(), "route_reason" to if (fallback) "search-fallback" else "configured"),
            trace = parent?.context, source = source.uppercase(),
            accountScope = parent?.accountScope ?: cn.partialy.pm.logging.PmLoggerRuntime.currentAccountScopeOrGuest(),
        )
    }
}
