package cn.partialy.pm.network.search

import cn.partialy.pm.model.*
import cn.partialy.pm.network.config.*
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.musicservice.*
import javax.inject.Inject
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

class SongSearchRepository @Inject constructor(
    private val kg: KgRepository, private val wy: WyRepository, private val kw: KwRepository,
    private val music: MusicServiceRepository, private val config: ConfigManager,
) {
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
        runtime: ConfigManager.RuntimeBootstrapState? = null, preview: Boolean = false): Page {
        val result = when (source) {
            SearchSource.KG -> kg.searchSong(keyword, page, pagesize = limit).getOrThrow().let {
                Page((if (preview) it.lists.take(limit) else it.lists).map { row -> row.toSearchTrackRow() }, it.lists.isNotEmpty())
            }
            SearchSource.WY -> wy.cloudSearch(keyword, limit, (page - 1) * limit).getOrThrow().let {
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
