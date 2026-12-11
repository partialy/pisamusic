package cn.partialy.pm.network.search

import cn.partialy.pm.model.*
import cn.partialy.pm.network.config.*
import cn.partialy.pm.network.repository.KgLiteRepository
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.musicservice.*
import cn.partialy.pm.network.nativeapi.NativeMusicClient
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

class SongSearchRepository @Inject constructor(
    private val kg: KgRepository, private val kgLite: KgLiteRepository, private val wy: WyRepository, private val kw: KwRepository,
    private val music: MusicServiceRepository, private val config: ConfigManager,
    private val native: NativeMusicClient,
) {
    private suspend fun <T> directOrRemote(directOnly: Boolean, direct: suspend () -> T, remote: suspend () -> T): T =
        try { direct() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            coroutineContext.ensureActive()
            if (directOnly) throw e
            remote()
        }
    internal data class Page(val rows: List<SearchTrackRow>, val hasMore: Boolean)
    internal fun availableSources(): List<SearchSource> {
        val runtime = config.getRuntimeBootstrapState()
        return SearchSource.entries.filter { source ->
            val service = source.musicServiceSource
            if (service != null) music.runtimeFor(service, MusicCapability.SEARCH) != null
            else MusicSourceRuntime.can(source.songType, MusicCapability.SEARCH, runtime, config.isLocalMode()) &&
                (source != SearchSource.KW || runtime.musicSources?.kuwo?.legacySearch != false)
        }
    }
    internal fun lyricSources(): List<SearchSource> = availableSources().filter { source ->
        source in setOf(SearchSource.KG, SearchSource.WY, SearchSource.KUWO_MUSIC_SERVICE, SearchSource.QQ,
            SearchSource.SODA, SearchSource.MIGU, SearchSource.FIVESING, SearchSource.JOOX) &&
            MusicSourceRuntime.can(source.songType, MusicCapability.LYRICS) &&
            (source.musicServiceSource?.let { music.runtimeFor(it, MusicCapability.LYRICS) != null } ?: true)
    }
    internal suspend fun page(source: SearchSource, keyword: String, page: Int, limit: Int,
        runtime: ConfigManager.RuntimeBootstrapState? = null, preview: Boolean = false, directOnly: Boolean = false): Page {
        require(!directOnly || source in setOf(SearchSource.KG, SearchSource.WY))
        val result = when (source) {
            SearchSource.KG -> directOrRemote(directOnly, { native.searchKg(keyword, page, limit) },
                { kg.searchSong(keyword, page, pagesize = limit).getOrThrow() }).let {
                Page((if (preview) it.lists.take(limit) else it.lists).map { row -> row.toSearchTrackRow() }, it.lists.isNotEmpty())
            }
            SearchSource.KGL -> kgLite.searchSong(keyword, page, pagesize = limit).getOrThrow().let {
                val rows = (if (preview) it.lists.take(limit) else it.lists).mapNotNull { row -> row.toKgLiteSearchTrackRow() }
                val hasMore = rows.isNotEmpty() && (it.total <= 0 || page * limit < it.total)
                Page(rows, hasMore)
            }
            SearchSource.WY -> directOrRemote(directOnly, { native.searchWy(keyword, page, limit).result?.songs.orEmpty() },
                { wy.cloudSearch(keyword, limit, (page - 1) * limit).getOrThrow() }).let {
                Page((if (preview) it.take(limit) else it).mapNotNull { row -> row.toSearchTrackRow() }, it.size >= limit)
            }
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
        return if (preview) result.copy(rows = result.rows.take(limit).distinctBy(SearchTrackRow::stableId)) else result
    }
}
