package cn.partialy.pm.network.search

import cn.partialy.pm.model.*
import cn.partialy.pm.network.config.*
import cn.partialy.pm.network.repository.KgLiteRepository
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.musicservice.*
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import cn.partialy.pm.network.nativeapi.NativeSourceException
import cn.partialy.pm.network.nativeapi.qq.QqNativeClient
import cn.partialy.pm.network.qq.QqTrackMapper
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

class SongSearchRepository @Inject constructor(
    private val kg: KgRepository, private val kgLite: KgLiteRepository, private val wy: WyRepository, private val kw: KwRepository,
    private val music: MusicServiceRepository, private val config: ConfigManager,
    private val native: NativeMusicClient, private val qqNative: QqNativeClient,
) {
    private suspend fun <T> directOrRemote(route: MusicApiRoute, ticket: MusicApiRouteTicket, source: String, direct: suspend () -> T, remote: suspend () -> T): T {
        logMusicApiRoute(ticket, source, MusicApiOperation.SONG_SEARCH, route)
        if (route == MusicApiRoute.PROXY || route == MusicApiRoute.LEGACY) return remote()
        return try { direct() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            coroutineContext.ensureActive()
            config.requireMusicApiRouteCurrent(ticket)
            if (route != MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK ||
                e is NativeSourceException && !MusicApiRoutePolicy.canFallback(e.status)) throw e
            logMusicApiRoute(ticket, source, MusicApiOperation.SONG_SEARCH, MusicApiRoute.PROXY, fallback = true)
            remote()
        }
    }
    internal data class Page(val rows: List<SearchTrackRow>, val hasMore: Boolean)
    internal fun availableSources(): List<SearchSource> {
        val runtime = config.getRuntimeBootstrapState()
        return SearchSource.entries.filter { source ->
            val service = source.musicServiceSource
            if (service != null && service != MusicServiceSource.QQ) music.runtimeFor(service, MusicCapability.SEARCH) != null
            else MusicSourceRuntime.can(source.songType, MusicCapability.SEARCH, runtime, config.isLocalMode()) &&
                (source != SearchSource.KW || runtime.musicSources?.kuwo?.legacySearch != false)
        }
    }
    internal fun lyricSources(): List<SearchSource> = availableSources().filter { source ->
        source in setOf(SearchSource.KG, SearchSource.WY, SearchSource.KUWO_MUSIC_SERVICE, SearchSource.QQ,
            SearchSource.SODA, SearchSource.MIGU, SearchSource.FIVESING, SearchSource.JOOX) &&
            MusicSourceRuntime.can(source.songType, MusicCapability.LYRICS) &&
            (source.musicServiceSource?.takeIf { it != MusicServiceSource.QQ }?.let { music.runtimeFor(it, MusicCapability.LYRICS) != null } ?: true)
    }
    internal suspend fun page(source: SearchSource, keyword: String, page: Int, limit: Int,
        runtime: ConfigManager.RuntimeBootstrapState? = null, preview: Boolean = false, directOnly: Boolean = false): Page {
        require(!directOnly || source in setOf(SearchSource.KG, SearchSource.WY, SearchSource.QQ))
        if (!directOnly && !preview && source in setOf(SearchSource.KG, SearchSource.WY, SearchSource.QQ, SearchSource.KGL)) {
            config.refreshMusicApiRouteIfDue()
        }
        val ticket = config.musicApiRouteTicket()
        val canonicalSource = source.songType.toCanonicalSource()
        val route = MusicApiRoutePolicy.route(ticket, canonicalSource, MusicApiOperation.SONG_SEARCH, directOnly)
        val effectiveRoute = if (preview && route == MusicApiRoute.DIRECT_WITH_SEARCH_FALLBACK) MusicApiRoute.DIRECT else route
        val suffix = if (directOnly) "fixed" else ticket.cacheSuffix
        val result = when (source) {
            SearchSource.KG -> directOrRemote(effectiveRoute, ticket, "kg", { native.searchKg(keyword, page, limit, suffix) },
                { kg.searchSong(keyword, page, pagesize = limit, routeCacheSuffix = ticket.cacheSuffix).getOrThrow() }).let {
                Page((if (preview) it.lists.take(limit) else it.lists).map { row -> row.toSearchTrackRow() }, it.lists.isNotEmpty())
            }
            SearchSource.KGL -> directOrRemote(effectiveRoute, ticket, "kg-lite", { native.searchKl(keyword, page, limit, suffix) },
                { kgLite.searchSong(keyword, page, pagesize = limit).getOrThrow() }).let {
                val rows = (if (preview) it.lists.take(limit) else it.lists).mapNotNull { row -> row.toKgLiteSearchTrackRow() }
                val hasMore = rows.isNotEmpty() && (it.total <= 0 || page * limit < it.total)
                Page(rows, hasMore)
            }
            SearchSource.WY -> directOrRemote(effectiveRoute, ticket, "wy", { native.searchWy(keyword, page, limit, suffix).result?.songs.orEmpty() },
                { wy.cloudSearch(keyword, limit, (page - 1) * limit, routeCacheSuffix = ticket.cacheSuffix).getOrThrow() }).let {
                Page((if (preview) it.take(limit) else it).mapNotNull { row -> row.toSearchTrackRow() }, it.size >= limit)
            }
            SearchSource.QQ -> directOrRemote(effectiveRoute, ticket, "qq", {
                val data = qqNative.searchSongs(keyword, page, limit, suffix)
                val rows = (if (preview) data.song.orEmpty().take(limit) else data.song.orEmpty()).mapNotNull(QqTrackMapper::toSearchTrackRow)
                val hasMore = rows.isNotEmpty() && (data.nextpage ?: -1) > 0
                Page(rows, hasMore)
            }, {
                val active = runtime ?: (music.runtimeFor(MusicServiceSource.QQ, MusicCapability.SEARCH)
                    ?: throw IllegalStateException("QQ 搜索代理地址未配置"))
                val (rows, hasMore) = music.searchPage(MusicServiceSource.QQ, keyword, page, limit, active, preview = preview)
                Page(rows, hasMore)
            })
            SearchSource.KW -> kw.search(keyword, page, limit).getOrThrow().let {
                Page(it.list.mapNotNull { row -> row.toSearchTrackRow() }, it.hasMore)
            }
            else -> {
                val service = requireNotNull(source.musicServiceSource)
                val active = runtime ?: requireNotNull(music.runtimeFor(service, MusicCapability.SEARCH))
                val (rows, hasMore) = music.searchPage(service, keyword, page, limit, active, preview = preview)
                Page(rows, hasMore)
            }
        }
        coroutineContext.ensureActive()
        if (!directOnly && source in setOf(SearchSource.KG, SearchSource.WY, SearchSource.QQ, SearchSource.KGL)) {
            config.requireMusicApiRouteCurrent(ticket)
        }
        return if (preview) result.copy(rows = result.rows.take(limit).distinctBy(SearchTrackRow::stableId)) else result
    }
}
