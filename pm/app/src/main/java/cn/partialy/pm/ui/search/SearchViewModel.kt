package cn.partialy.pm.ui.search

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.PmLogger
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.trace.LogTrace
import cn.partialy.pm.logging.trace.diagnosticScope
import cn.partialy.pm.logging.trace.TraceContext
import cn.partialy.pm.model.HotSearchInfo
import cn.partialy.pm.model.SearchPlaylistInfo
import cn.partialy.pm.model.SearchPlaylistResponse
import cn.partialy.pm.model.SearchTrackRow
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MUSIC_SERVICE_MAX_SEARCH_PAGE
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.search.*
import cn.partialy.pm.network.wy.WyRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    application: Application,
    private val kgRepository: KgRepository,
    private val wyRepository: WyRepository,
    private val kwRepository: KwRepository,
    private val musicServiceRepository: MusicServiceRepository,
    private val configManager: ConfigManager,
    private val songSearch: SongSearchRepository,
    private val pmLogger: PmLogger,
) : AndroidViewModel(application) {

    private val _searchResults = MutableLiveData<List<SearchTrackRow>>()
    val searchResults: LiveData<List<SearchTrackRow>> = _searchResults

    private val _searchPlaylistResults = MutableLiveData<List<SearchPlaylistInfo>>()
    val searchPlaylistResults: LiveData<List<SearchPlaylistInfo>> = _searchPlaylistResults

    private val _suggestions = MutableLiveData<List<String>>()
    val suggestions: LiveData<List<String>> = _suggestions

    private val _hotSearchKeywords = MutableLiveData<List<HotSearchInfo>>()
    val hotSearchKeywords: LiveData<List<HotSearchInfo>> = _hotSearchKeywords

    private val _guessKeywords = MutableLiveData<List<SearchHotItem>>(emptyList())
    val guessKeywords: LiveData<List<SearchHotItem>> = _guessKeywords

    private val _hotRankKeywords = MutableLiveData<List<SearchHotItem>>(emptyList())
    val hotRankKeywords: LiveData<List<SearchHotItem>> = _hotRankKeywords

    private var hotSearchPool: List<SearchHotItem> = emptyList()

    private val _isLoading = MutableLiveData(false)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _isLoadingMore = MutableLiveData(false)
    val isLoadingMore: LiveData<Boolean> = _isLoadingMore

    private val _searchFailed = MutableLiveData(false)
    val searchFailed: LiveData<Boolean> = _searchFailed
    var trackSearchError: Throwable? = null
        private set

    private val _isPlaylistLoading = MutableLiveData(false)
    val isPlaylistLoading: LiveData<Boolean> = _isPlaylistLoading

    private val _isPlaylistLoadingMore = MutableLiveData(false)
    val isPlaylistLoadingMore: LiveData<Boolean> = _isPlaylistLoadingMore

    private val _playlistSearchFailed = MutableLiveData(false)
    val playlistSearchFailed: LiveData<Boolean> = _playlistSearchFailed
    var playlistSearchError: Throwable? = null
        private set

    private val _searchHistory = MutableLiveData<List<String>>()
    val searchHistory: LiveData<List<String>> = _searchHistory

    private val _searchSource = MutableLiveData<SearchSource?>()
    internal val searchSource: LiveData<SearchSource?> = _searchSource

    private val _availableSources = MutableLiveData<List<SearchSource>>(emptyList())
    internal val availableSources: LiveData<List<SearchSource>> = _availableSources

    private var userChangedSourceInSession = false
    private var transientOverrideInSession = false

    private val maxHistorySize = 20

    private var currentKeyword = ""
    private var moreLoading = false
    private var isLastPage = false

    private var songPage = 1
    private var searchJob: Job? = null
    private var searchGeneration = 0
    private var musicSearchRuntime: ConfigManager.RuntimeBootstrapState? = null

    private var playlistPage = 1
    private var playlistTotal = 0
    private var playlistLastPage = false
    private var playlistKeyword = ""
    private var playlistMoreLoading = false
    private var playlistSearchJob: Job? = null
    private var playlistSearchGeneration = 0
    private var suggestionJob: Job? = null

    fun currentSearchKeyword(): String = currentKeyword

    private data class SearchRuntimeKey(
        val endpoints: ConfigManager.RuntimeEndpoints,
        val kgSearch: Boolean,
        val availableSources: List<SearchSource>,
    )

    init {
        val initialSources = availableSearchSources()
        _availableSources.value = initialSources
        _searchSource.value = SearchSourcePolicy.resolveInitial(
            persistedSourceName = readPersistedSourceName(),
            availableSources = initialSources,
        )
        viewModelScope.launch {
            var previous: SearchRuntimeKey? = null
            configManager.runtimeChanges
                .collect { state ->
                    val currentKey = SearchRuntimeKey(
                        endpoints = state.endpoints,
                        kgSearch = MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH, state),
                        availableSources = availableSearchSources(),
                    )
                    if (currentKey == previous) return@collect
                    if (!currentKey.kgSearch) {
                        suggestionJob?.cancel()
                        _suggestions.value = emptyList()
                        _hotSearchKeywords.value = emptyList()
                        hotSearchPool = emptyList()
                        _guessKeywords.value = emptyList()
                        _hotRankKeywords.value = emptyList()
                    }
                    val selected = _searchSource.value
                    refreshSearchSources()
                    if (previous != null && selected != null && selected == _searchSource.value) {
                        if (currentKeyword.isNotBlank()) search(currentKeyword, isNewSearch = true, recordHistory = false)
                    }
                    previous = currentKey
                }
        }
    }

    internal fun availableSearchSources(): List<SearchSource> = songSearch.availableSources()

    fun refreshSearchSources() {
        val available = availableSearchSources()
        if (_availableSources.value != available) {
            _availableSources.value = available
        }
        val current = _searchSource.value
        val target = SearchSourcePolicy.resolveOnRefresh(
            current = current,
            persistedSourceName = readPersistedSourceName(),
            availableSources = available,
            userChangedInSession = userChangedSourceInSession,
            transientOverrideInSession = transientOverrideInSession,
        )
        if (target == current) return
        if (target != null) {
            applySearchSource(target)
        } else {
            ++searchGeneration
            searchJob?.cancel()
            suggestionJob?.cancel()
            moreLoading = false
            isLastPage = true
            _suggestions.value = emptyList()
            _searchResults.value = emptyList()
            _isLoadingMore.value = false
            _isLoading.value = false
            _searchFailed.value = false
            resetPlaylistSearchState()
            _searchSource.value = null
        }
    }

    internal fun setSearchSource(
        source: SearchSource,
        persist: Boolean = true,
        reSearchIfKeywordPresent: Boolean = true,
    ) {
        if (source !in availableSearchSources()) return
        if (persist) {
            userChangedSourceInSession = true
            transientOverrideInSession = false
            savePersistedSource(source)
        } else {
            transientOverrideInSession = true
        }
        if (_searchSource.value == source) return
        applySearchSource(source, reSearchIfKeywordPresent = reSearchIfKeywordPresent)
    }

    private fun applySearchSource(
        source: SearchSource,
        reSearchIfKeywordPresent: Boolean = true,
    ) {
        suggestionJob?.cancel()
        suggestionJob = null
        _searchSource.value = source
        _suggestions.value = emptyList()
        if (reSearchIfKeywordPresent && currentKeyword.isNotEmpty()) {
            search(currentKeyword, isNewSearch = true, recordHistory = false)
        } else {
            _searchResults.value = emptyList()
        }
    }

    private fun searchSourcePrefs(): SharedPreferences =
        getApplication<Application>().getSharedPreferences(SEARCH_SOURCE_PREFS, Context.MODE_PRIVATE)

    private fun readPersistedSourceName(): String? =
        searchSourcePrefs().getString(KEY_SELECTED_SEARCH_SOURCE, null)

    private fun savePersistedSource(source: SearchSource) {
        searchSourcePrefs().edit()
            .putString(KEY_SELECTED_SEARCH_SOURCE, source.name)
            .apply()
    }

    fun loadHotSearchKeywords() {
        if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH)) return
        viewModelScope.launch {
            try {
                val result = kgRepository.getHotSongs()
                result.onSuccess { response ->
                    _hotSearchKeywords.value = response.list
                    val pool = SearchDiscoverySampler.flattenPool(response.list)
                    hotSearchPool = pool
                    val sample = SearchDiscoverySampler.sampleInitial(pool)
                    _guessKeywords.value = sample.guessItems
                    _hotRankKeywords.value = sample.hotRankItems
                }
                result.onFailure { e ->
                    println("获取hot失败：$e")
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /** 仅重新随机抽取「猜你喜欢」6 条，保持「大家都在搜」15 条不变。 */
    fun refreshGuessKeywords() {
        val pool = hotSearchPool
        if (pool.isEmpty()) {
            loadHotSearchKeywords()
            return
        }
        _guessKeywords.value = SearchDiscoverySampler.refreshGuess(
            pool = pool,
            currentGuess = _guessKeywords.value.orEmpty(),
            hotRankItems = _hotRankKeywords.value.orEmpty(),
        )
    }

    private var songDiagnosticTrace: TraceContext? = null
    private var songDiagnosticAccount: String? = null
    private var playlistDiagnosticTrace: TraceContext? = null
    private var playlistDiagnosticAccount: String? = null

    fun getSuggestions(keyword: String) {
        suggestionJob?.cancel()
        suggestionJob = null
        if (keyword.isBlank() || !MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH)) {
            _suggestions.value = emptyList()
            return
        }
        if (_searchSource.value != SearchSource.KG) {
            _suggestions.value = emptyList()
            return
        }

        _suggestions.value = emptyList()
        val sugTrace = LogTrace.newTrace()
        val sugStartMs = System.currentTimeMillis()
        val accountScope = PmLoggerRuntime.currentAccountScope(getApplication())
        pmLogger.info(
            category = LogCategory.SEARCH,
            eventName = "suggestion_start",
            fields = mapOf("keyword_len" to keyword.length, "source" to "KG"),
            trace = sugTrace,
            source = "KG",
            accountScope = accountScope,
        )
        suggestionJob = viewModelScope.launch(diagnosticScope(sugTrace, LogCategory.SEARCH, "KG", accountScope)) {
            try {
                val result = kgRepository.getLinkKeyword(keyword)
                val dur = (System.currentTimeMillis() - sugStartMs).coerceAtLeast(0L)
                result.onSuccess { keywords ->
                    _suggestions.value = keywords
                    pmLogger.info(
                        category = LogCategory.SEARCH,
                        eventName = "suggestion_end",
                        fields = mapOf("result_count" to keywords.size, "keyword_len" to keyword.length),
                        trace = sugTrace,
                        outcome = "success",
                        source = "KG",
                        durationMs = dur,
                        accountScope = accountScope,
                    )
                }.onFailure { err ->
                    pmLogger.warn(
                        category = LogCategory.SEARCH,
                        eventName = "suggestion_end",
                        fields = mapOf("keyword_len" to keyword.length),
                        trace = sugTrace,
                        outcome = "failed",
                        source = "KG",
                        accountScope = accountScope,
                        throwable = err,
                    )
                }
            } catch (cancelled: CancellationException) {
                pmLogger.info(
                    category = LogCategory.SEARCH,
                    eventName = "suggestion_cancel",
                    trace = sugTrace,
                    outcome = "cancelled",
                    source = "KG",
                    durationMs = (System.currentTimeMillis() - sugStartMs).coerceAtLeast(0L),
                    accountScope = accountScope,
                )
                throw cancelled
            }
        }
    }

    /**
     * @param recordHistory 为 false 时用于切换音源后的自动刷新，避免重复写入历史
     */
    fun search(keyword: String, isNewSearch: Boolean = true, recordHistory: Boolean = true) {
        val source = _searchSource.value?.takeIf { it in availableSearchSources() } ?: return
        // 加载更多时避免重入；新关键词搜索必须允许打断上一次请求
        if (!isNewSearch && (moreLoading || isLastPage)) return
        moreLoading = true

        if (isNewSearch) {
            searchGeneration++
            searchJob?.cancel()
            songPage = 1
            musicSearchRuntime = null
            isLastPage = false
            currentKeyword = keyword
            _searchFailed.value = false
            _searchResults.value = emptyList()
            resetPlaylistSearchState()
            if (recordHistory) {
                addKeywordToHistory(keyword)
            }
        }

        trackSearchError = null
        val firstLoad = isNewSearch || _searchResults.value.isNullOrEmpty()
        _isLoading.value = firstLoad
        _isLoadingMore.value = !firstLoad
        val generation = searchGeneration
        val targetPage = songPage
        val accountScope = PmLoggerRuntime.currentAccountScope(getApplication())
        val trace = if (isNewSearch || songDiagnosticTrace == null || songDiagnosticAccount != accountScope) {
            LogTrace.newTrace("search_$generation").also { songDiagnosticTrace = it; songDiagnosticAccount = accountScope }
        } else LogTrace.childSpan(requireNotNull(songDiagnosticTrace))
        val startAtMs = System.currentTimeMillis()
        pmLogger.info(
            category = LogCategory.SEARCH,
            eventName = if (isNewSearch) "search_submit" else "page_load",
            fields = mapOf(
                "source" to source.name,
                "page" to targetPage,
                "generation" to generation,
                "keyword_len" to keyword.length,
                "is_new_search" to isNewSearch,
            ),
            trace = trace,
            source = source.name,
            accountScope = accountScope,
        )
        searchJob = viewModelScope.launch(diagnosticScope(trace, LogCategory.SEARCH, source.name, accountScope)) {
            try {
                pmLogger.info(
                    category = LogCategory.SEARCH,
                    eventName = "search_start",
                    fields = mapOf("source" to source.name, "page" to targetPage, "generation" to generation),
                    trace = trace,
                    source = source.name,
                    accountScope = accountScope,
                )
                val service = source.musicServiceSource
                val success = if (service != null) {
                    searchMusicService(service, keyword, isNewSearch)
                } else when (source.songType) {
                    SongType.KG -> searchKg(keyword, isNewSearch)
                    SongType.KGL -> searchKgLite(keyword, isNewSearch)
                    SongType.WY -> searchWy(keyword, isNewSearch)
                    SongType.KW -> searchLegacyKw(keyword, isNewSearch)
                    else -> error("未配置搜索音源：$source")
                }
                ensureActive()
                _searchFailed.value = !success
                val dur = (System.currentTimeMillis() - startAtMs).coerceAtLeast(0L)
                if (success) {
                    pmLogger.info(
                        category = LogCategory.SEARCH,
                        eventName = "search_success",
                        fields = mapOf(
                            "source" to source.name,
                            "page" to targetPage,
                            "generation" to generation,
                            "result_count" to (_searchResults.value?.size ?: 0),
                        ),
                        trace = trace,
                        outcome = "success",
                        source = source.name,
                        durationMs = dur,
                        accountScope = accountScope,
                    )
                } else {
                    pmLogger.warn(
                        category = LogCategory.SEARCH,
                        eventName = "search_failed",
                        fields = mapOf("source" to source.name, "page" to targetPage, "generation" to generation),
                        trace = trace,
                        outcome = "failed",
                        source = source.name,
                        accountScope = accountScope,
                    )
                }
            } catch (cancelled: CancellationException) {
                pmLogger.info(
                    category = LogCategory.SEARCH,
                    eventName = "search_cancelled",
                    fields = mapOf("source" to source.name, "page" to targetPage, "generation" to generation),
                    trace = trace,
                    outcome = "cancelled",
                    source = source.name,
                    durationMs = (System.currentTimeMillis() - startAtMs).coerceAtLeast(0L),
                    accountScope = accountScope,
                )
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                trackSearchError = error
                _searchFailed.value = true
                pmLogger.error(
                    category = LogCategory.SEARCH,
                    eventName = "search_failed",
                    fields = mapOf("source" to source.name, "page" to targetPage, "generation" to generation),
                    trace = trace,
                    outcome = "failed",
                    source = source.name,
                    errorCode = error::class.java.simpleName,
                    accountScope = accountScope,
                    throwable = error,
                )
            } finally {
                if (generation == searchGeneration) {
                    moreLoading = false
                    _isLoadingMore.value = false
                    _isLoading.value = false
                }
            }
        }
    }

    private fun mergeRows(isNewSearch: Boolean, chunk: List<SearchTrackRow>) {
        val newList = if (isNewSearch) {
            chunk
        } else {
            (_searchResults.value ?: emptyList()) + chunk
        }
        _searchResults.value = newList
    }

    private suspend fun searchKg(keyword: String, isNewSearch: Boolean): Boolean {
        val result = songSearch.page(SearchSource.KG, keyword, songPage, SEARCH_PAGE_SIZE)
        mergeRows(isNewSearch, result.rows)
        songPage++
        isLastPage = !result.hasMore
        return true
    }
    private suspend fun searchKgLite(keyword: String, isNewSearch: Boolean): Boolean {
        val result = songSearch.page(SearchSource.KGL, keyword, songPage, SEARCH_PAGE_SIZE)
        val previous = if (isNewSearch || songPage == 1) emptyList() else _searchResults.value.orEmpty()
        val merged = (previous + result.rows).distinctBy(SearchTrackRow::stableId)
        _searchResults.value = merged
        songPage++
        isLastPage = !result.hasMore || (songPage > 2 && merged.size == previous.size)
        return true
    }
    private suspend fun searchWy(keyword: String, isNewSearch: Boolean): Boolean {
        val result = songSearch.page(SearchSource.WY, keyword, songPage, SEARCH_PAGE_SIZE)
        mergeRows(isNewSearch, result.rows)
        songPage++
        isLastPage = !result.hasMore
        return true
    }
    private suspend fun searchLegacyKw(keyword: String, isNewSearch: Boolean): Boolean {
        val result = songSearch.page(SearchSource.KW, keyword, songPage, SEARCH_PAGE_SIZE)
        val rows = result.rows
        val previous = if (isNewSearch || songPage == 1) emptyList() else _searchResults.value.orEmpty()
        val merged = (previous + rows).distinctBy(SearchTrackRow::stableId)
        _searchResults.value = merged
        songPage++
        isLastPage = !result.hasMore || merged.size == previous.size
        return true
    }
    private suspend fun searchMusicService(source: MusicServiceSource, keyword: String, isNewSearch: Boolean): Boolean {
        val runtime = musicServiceRepository.runtimeFor(source, MusicCapability.SEARCH) ?: return false
        val firstPage = isNewSearch || runtime != musicSearchRuntime
        var page = if (firstPage) 1 else songPage
        // 千千在上游分页后过滤 VIP 歌曲，尝试跨过空页再判断搜索结束。
        val lastProbePage = if (source == MusicServiceSource.QIANQIAN) {
            (page + 2).coerceAtMost(MUSIC_SERVICE_MAX_SEARCH_PAGE)
        } else page
        var pageResult = songSearch.page(SearchSource.entries.first { it.musicServiceSource == source }, keyword, page, SEARCH_PAGE_SIZE, runtime)
        var rows = pageResult.rows
        while (rows.isEmpty() && page < lastProbePage) {
            pageResult = songSearch.page(SearchSource.entries.first { it.musicServiceSource == source }, keyword, ++page, SEARCH_PAGE_SIZE, runtime)
            rows = pageResult.rows
        }
        coroutineContext.ensureActive()
        musicSearchRuntime = runtime
        val previous = if (firstPage || songPage == 1) emptyList() else _searchResults.value.orEmpty()
        val merged = (previous + rows).distinctBy(SearchTrackRow::stableId)
        _searchResults.value = merged
        songPage = page + 1
        isLastPage = source == MusicServiceSource.JAMENDO || source == MusicServiceSource.JOOX || !pageResult.hasMore ||
            ((source == MusicServiceSource.KUWO || source == MusicServiceSource.QQ) && merged.size == previous.size) || page >= MUSIC_SERVICE_MAX_SEARCH_PAGE
        return true
    }

    internal fun songPageRequestKey(): Pair<Int, Int> = searchGeneration to songPage

    internal fun playlistPageRequestKey(): Pair<Int, Int> = playlistSearchGeneration to playlistPage

    internal fun songPageFooterState(): SearchPageFooterState = footerState(
        hasResults = !_searchResults.value.isNullOrEmpty(),
        lastPage = isLastPage,
        loading = _isLoadingMore.value == true,
        failed = _searchFailed.value == true,
    )

    internal fun playlistPageFooterState(): SearchPageFooterState = footerState(
        hasResults = !_searchPlaylistResults.value.isNullOrEmpty(),
        lastPage = playlistLastPage,
        loading = _isPlaylistLoadingMore.value == true,
        failed = _playlistSearchFailed.value == true,
    )

    private fun footerState(hasResults: Boolean, lastPage: Boolean, loading: Boolean, failed: Boolean): SearchPageFooterState =
        when {
            !hasResults || lastPage -> SearchPageFooterState.HIDDEN
            loading -> SearchPageFooterState.LOADING
            failed -> SearchPageFooterState.RETRY
            else -> SearchPageFooterState.READY
        }

    fun loadMoreResults(fromButton: Boolean = false) {
        if (!moreLoading && !isLastPage && currentKeyword.isNotEmpty() &&
            (fromButton || _searchFailed.value != true)
        ) {
            search(currentKeyword, isNewSearch = false, recordHistory = false)
        }
    }

    private fun resetPlaylistSearchState() {
        playlistSearchGeneration++
        playlistSearchJob?.cancel()
        playlistPage = 1
        playlistTotal = 0
        playlistLastPage = false
        playlistKeyword = ""
        playlistMoreLoading = false
        _isPlaylistLoading.value = false
        _isPlaylistLoadingMore.value = false
        playlistSearchError = null
        _playlistSearchFailed.value = false
        _searchPlaylistResults.value = emptyList()
    }

    fun hasPlaylistSearch(): Boolean = playlistKeyword.isNotBlank()

    fun ensurePlaylistSearch(keyword: String) {
        if (keyword.isNotBlank() && playlistKeyword != keyword) searchPlaylist(keyword)
    }

    fun searchPlaylist(keyword: String, isNewSearch: Boolean = true) {
        if (!isNewSearch && playlistMoreLoading) return
        if (isNewSearch) {
            resetPlaylistSearchState()
            if (keyword.isEmpty()) return
            playlistKeyword = keyword
        } else if (playlistKeyword.isEmpty()) {
            return
        }
        val source = _searchSource.value
        if (source == null || source !in availableSearchSources() || !source.supportsPlaylistSearch) {
            playlistLastPage = true
            _isPlaylistLoading.value = false
            _isPlaylistLoadingMore.value = false
            _playlistSearchFailed.value = false
            return
        }
        if (playlistLastPage) return

        playlistMoreLoading = true
        val firstLoad = isNewSearch || _searchPlaylistResults.value.isNullOrEmpty()
        _isPlaylistLoading.value = firstLoad
        _isPlaylistLoadingMore.value = !firstLoad
        val generation = playlistSearchGeneration
        val accountScope = PmLoggerRuntime.currentAccountScope(getApplication())
        val trace = if (isNewSearch || playlistDiagnosticTrace == null || playlistDiagnosticAccount != accountScope) {
            LogTrace.newTrace().also { playlistDiagnosticTrace = it; playlistDiagnosticAccount = accountScope }
        } else LogTrace.childSpan(requireNotNull(playlistDiagnosticTrace))
        playlistSearchJob = viewModelScope.launch(diagnosticScope(trace, LogCategory.SEARCH, source.name, accountScope)) {
            pmLogger.info(LogCategory.SEARCH, "playlist_search_start", trace = trace, source = source.name, accountScope = accountScope)
            try {
                val pageSize = SEARCH_PAGE_SIZE
                val result = when (source) {
                    SearchSource.KG -> kgRepository.searchPlaylist(playlistKeyword, playlistPage, pageSize)
                    SearchSource.WY -> wyRepository.cloudSearchPlaylist(
                        keywords = playlistKeyword,
                        limit = pageSize,
                        offset = (playlistPage - 1) * pageSize,
                    )
                    else -> source.musicServiceSource?.let { service ->
                        val items = musicServiceRepository.searchPlaylists(service, playlistKeyword, pageSize).mapNotNull { row ->
                            val id = row.id ?: return@mapNotNull null
                            SearchPlaylistInfo(id, row.name.orEmpty().ifBlank { id }, row.cover.orEmpty(),
                                row.trackCount?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0,
                                playCount = row.playCount?.coerceAtLeast(0) ?: 0, source = source.songType, description = row.description.orEmpty())
                        }.distinctBy { it.id }
                        Result.success(SearchPlaylistResponse(items, 1, pageSize, items.size))
                    }
                }
                ensureActive()
                playlistSearchError = null
                if (result == null) {
                    playlistLastPage = true
                    if (isNewSearch) {
                        _playlistSearchFailed.value = true
                    }
                    return@launch
                }
                result.onSuccess { response ->
                    val newList = if (isNewSearch) {
                        response.lists
                    } else {
                        (_searchPlaylistResults.value ?: emptyList()) + response.lists
                    }
                    _searchPlaylistResults.value = newList
                    playlistTotal = response.total
                    playlistPage++
                    playlistLastPage = response.lists.isEmpty() ||
                        (playlistTotal > 0 && newList.size >= playlistTotal)
                    _playlistSearchFailed.value = false
                    pmLogger.info(LogCategory.SEARCH, "playlist_search_success", trace = trace, source = source.name, accountScope = accountScope)
                }
                result.onFailure {
                    playlistSearchError = it
                    _playlistSearchFailed.value = true
                    pmLogger.warn(LogCategory.SEARCH, "playlist_search_failed", trace = trace, source = source.name, accountScope = accountScope, throwable = it)
                }
            } catch (cancelled: CancellationException) {
                pmLogger.info(LogCategory.SEARCH, "playlist_search_cancelled", trace = trace, source = source.name, accountScope = accountScope)
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                playlistSearchError = error
                _playlistSearchFailed.value = true
                pmLogger.warn(LogCategory.SEARCH, "playlist_search_failed", trace = trace, source = source.name, accountScope = accountScope, throwable = error)
            } finally {
                if (generation == playlistSearchGeneration) {
                    playlistMoreLoading = false
                    _isPlaylistLoading.value = false
                    _isPlaylistLoadingMore.value = false
                }
            }
        }
    }

    fun loadMorePlaylistResults(fromButton: Boolean = false) {
        if (!playlistMoreLoading && !playlistLastPage && playlistKeyword.isNotEmpty() &&
            (fromButton || _playlistSearchFailed.value != true)
        ) {
            searchPlaylist(playlistKeyword, isNewSearch = false)
        }
    }

    private fun addKeywordToHistory(keyword: String) {
        viewModelScope.launch {
            val prefs = getApplication<Application>().getSharedPreferences("search_history", Context.MODE_PRIVATE)

            val historySet = readSearchHistory(prefs).toMutableList()

            historySet.remove(keyword)

            historySet.add(0, keyword)

            if (historySet.size > maxHistorySize) {
                historySet.removeAt(historySet.size - 1)
            }

            writeSearchHistory(prefs, historySet)

            _searchHistory.value = historySet
        }
    }

    fun loadSearchHistory() {
        viewModelScope.launch {
            val prefs = getApplication<Application>().getSharedPreferences("search_history", Context.MODE_PRIVATE)
            val historyList = readSearchHistory(prefs)
            writeSearchHistory(prefs, historyList)
            _searchHistory.value = historyList
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            val prefs = getApplication<Application>().getSharedPreferences("search_history", Context.MODE_PRIVATE)
            prefs.edit()
                .remove(HISTORY_KEY_ORDERED)
                .remove(HISTORY_KEY_LEGACY)
                .apply()
            _searchHistory.value = emptyList()
        }
    }

    fun deleteHistoryItem(keyword: String) {
        viewModelScope.launch {
            val prefs = getApplication<Application>().getSharedPreferences("search_history", Context.MODE_PRIVATE)
            val historySet = readSearchHistory(prefs).toMutableList()

            historySet.remove(keyword)

            writeSearchHistory(prefs, historySet)
            _searchHistory.value = historySet
        }
    }

    private fun readSearchHistory(prefs: SharedPreferences): List<String> {
        val orderedJson = prefs.getString(HISTORY_KEY_ORDERED, null)
        if (!orderedJson.isNullOrBlank()) {
            return runCatching {
                Json.decodeFromString<List<String>>(orderedJson)
            }.getOrDefault(emptyList())
                .normalizedHistory()
        }

        val legacyHistory = prefs.getStringSet(HISTORY_KEY_LEGACY, emptySet())
            ?.toList()
            .orEmpty()
        return legacyHistory
            .asReversed()
            .normalizedHistory()
    }

    private fun writeSearchHistory(
        prefs: SharedPreferences,
        history: List<String>,
    ) {
        prefs.edit()
            .putString(HISTORY_KEY_ORDERED, Json.encodeToString(history.normalizedHistory()))
            .remove(HISTORY_KEY_LEGACY)
            .apply()
    }

    private fun List<String>.normalizedHistory(): List<String> =
        filter { it.isNotBlank() }
            .distinct()
            .take(maxHistorySize)

    companion object {
        private const val HISTORY_KEY_LEGACY = "history"
        private const val HISTORY_KEY_ORDERED = "history_ordered"
        private const val SEARCH_SOURCE_PREFS = "search_source_prefs"
        private const val KEY_SELECTED_SEARCH_SOURCE = "selected_search_source"
        private const val SEARCH_PAGE_SIZE = 20
    }
}
