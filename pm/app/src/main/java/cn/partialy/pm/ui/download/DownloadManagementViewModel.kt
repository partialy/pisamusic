package cn.partialy.pm.ui.download

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.ui.widget.SongListPaging
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DownloadActiveQueueSummary(
    val total: Int = 0,
    val runningCount: Int = 0,
    val queuedCount: Int = 0,
    val pausedCount: Int = 0,
    val saveFailedCount: Int = 0,
    val canPauseAny: Boolean = false,
    val canResumeAny: Boolean = false,
)

internal data class DownloadTaskSections(
    val active: List<DownloadTask> = emptyList(),
    val history: List<DownloadTask> = emptyList(),
) {
    val playableCount: Int = history.count { it.status == DownloadTaskStatus.COMPLETED }

    companion object {
        fun filterHistory(history: List<DownloadTask>, query: String): List<DownloadTask> = if (query.isBlank()) history else history.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.artist.contains(query, ignoreCase = true) ||
                it.fileName?.contains(query, ignoreCase = true) == true
        }

        fun from(tasks: List<DownloadTask>): DownloadTaskSections {
            val (history, active) = tasks.partition { it.status.isTerminal }
            return DownloadTaskSections(active, history)
        }
    }

    val activeSummary: DownloadActiveQueueSummary
        by lazy {
            var running = 0
            var queued = 0
            var paused = 0
            var saveFailed = 0
            var canPause = false
            var canResume = false
            var total = 0
            for (task in active) {
                total++
                when (task.status) {
                    DownloadTaskStatus.PREPARING,
                    DownloadTaskStatus.DOWNLOADING,
                    DownloadTaskStatus.PROCESSING,
                    DownloadTaskStatus.SAVING,
                    -> running++
                    DownloadTaskStatus.QUEUED,
                    DownloadTaskStatus.SAVE_QUEUED,
                    -> queued++
                    DownloadTaskStatus.PAUSED,
                    DownloadTaskStatus.PAUSING,
                    -> paused++
                    DownloadTaskStatus.SAVE_FAILED -> saveFailed++
                    else -> Unit
                }
                if (task.status.canPause) canPause = true
                if (task.status.canResume) canResume = true
            }
            DownloadActiveQueueSummary(
                total = total,
                runningCount = running,
                queuedCount = queued,
                pausedCount = paused,
                saveFailedCount = saveFailed,
                canPauseAny = canPause,
                canResumeAny = canResume,
            )
        }
}

internal data class DownloadHistoryPage(
    val query: String = "",
    val results: List<DownloadTask> = emptyList(),
    val rows: List<DownloadTask> = emptyList(),
    val hasMore: Boolean = false,
    val loading: Boolean = true,
) {
    companion object {
        fun from(query: String, results: List<DownloadTask>, limit: Int) =
            DownloadHistoryPage(query, results, results.take(limit), results.size > limit, loading = false)

        fun preview(previous: List<DownloadTask>, slice: List<DownloadTask>, pageSize: Int) =
            DownloadHistoryPage(rows = previous + slice.take(pageSize), hasMore = slice.size > pageSize, loading = false)
    }
}

internal data class DownloadManagementState(
    val sections: DownloadTaskSections? = null,
    val historyPage: DownloadHistoryPage = DownloadHistoryPage(),
    val page: Int = 0,
    val query: String = "",
    val searchOpen: Boolean = false,
    val editing: Boolean = false,
    val selections: List<Set<String>> = listOf(emptySet(), emptySet()),
    val loadFailed: Boolean = false,
) {
    val activeCount: Int get() = sections?.active?.size ?: 0
    val completedCount: Int get() = sections?.history?.size ?: 0
    val playableCandidateCount: Int get() = sections?.playableCount ?: 0
    val activeSummary: DownloadActiveQueueSummary get() = sections?.activeSummary ?: DownloadActiveQueueSummary()
    val selection: Set<String> get() = selections[page]

    fun visibleTasks(page: Int): List<DownloadTask> =
        if (page == 0) sections?.active.orEmpty() else historyPage.results.takeIf { historyPage.query == query }.orEmpty()

    fun displayedTasks(page: Int): List<DownloadTask> =
        if (page == 0) sections?.active.orEmpty() else historyPage.rows.takeIf { historyPage.query == query }.orEmpty()

    fun loadingPage(page: Int): Boolean = !loadFailed &&
        (if (page == 0) sections == null else historyPage.loading || historyPage.query != query)
}

/** 选择属于页面而非过滤结果，搜索改变不丢失隐藏条目的选择。 */
@HiltViewModel
class DownloadManagementViewModel @Inject constructor(
    private val repository: DownloadTaskRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val initialQuery: String = savedState["query"] ?: ""
    private val ui = MutableStateFlow(
        DownloadManagementState(
            page = savedState["page"] ?: 0,
            query = initialQuery,
            searchOpen = savedState["search_open"] ?: initialQuery.isNotEmpty(),
        ),
    )
    private val sections = MutableStateFlow<DownloadTaskSections?>(null)
    private val preview = MutableStateFlow<DownloadHistoryPage?>(null)
    private var previewJob: Job? = null
    private val historyLimit = MutableStateFlow(SongListPaging.PAGE_SIZE)
    private val historyResults = combine(
        sections.map { it?.history }.distinctUntilChanged(),
        ui.map { it.query }.distinctUntilChanged(),
    ) { tasks, query ->
        query to tasks?.let { DownloadTaskSections.filterHistory(it, query) }
    }
    private val historyPage = combine(historyResults, preview, historyLimit) { (query, results), firstPage, limit ->
        when {
            results != null -> DownloadHistoryPage.from(query, results, limit)
            firstPage != null && query.isBlank() -> firstPage.copy(query = query)
            else -> DownloadHistoryPage(query)
        }
    }
    internal val state = combine(sections, historyPage, ui) { tasks, history, current ->
        current.copy(
            sections = tasks,
            historyPage = history,
            selections = if (tasks == null) current.selections else current.selections.mapIndexed { page, ids ->
                if (ids.isEmpty()) ids else {
                    val available = if (page == 0) tasks.active else tasks.history
                    available.mapNotNullTo(mutableSetOf()) { it.id.takeIf(ids::contains) }
                }
            },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, ui.value)

    internal val selectedPage: Int get() = ui.value.page

    init {
        loadPreview()
        viewModelScope.launch {
            try {
                repository.observeTaskSnapshot()
                    .map(DownloadTaskSections::from)
                    .flowOn(Dispatchers.Default)
                    .collect {
                        sections.value = it
                        previewJob?.cancel()
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ui.value = ui.value.copy(loadFailed = true)
            }
        }
    }

    private fun loadPreview() {
        if (previewJob?.isActive == true) return
        val previous = preview.value?.rows.orEmpty()
        previewJob = viewModelScope.launch {
            val size = SongListPaging.PAGE_SIZE
            try {
                val rows = repository.readCompletedPreview(size + 1, previous.lastOrNull())
                preview.value = DownloadHistoryPage.preview(previous, rows, size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The restored snapshot can still supply the list.
            }
        }
    }

    internal fun loadMore(lastVisible: Int) {
        val current = state.value
        val history = current.historyPage
        if (current.query != history.query || !history.hasMore) return
        if (!SongListPaging.shouldLoadMore(lastVisible, history.rows.size)) return
        val requested = history.rows.size + SongListPaging.PAGE_SIZE
        if (sections.value == null) {
            if (preview.value?.rows?.size != history.rows.size) return
            loadPreview()
        } else if (history.rows.size < historyLimit.value) {
            return
        }
        historyLimit.value = maxOf(historyLimit.value, requested)
    }

    fun selectPage(page: Int) {
        if (ui.value.editing) return
        val coerced = page.coerceIn(0, 1)
        savedState["page"] = coerced
        if (coerced == 0 && (ui.value.searchOpen || ui.value.query.isNotEmpty())) {
            savedState["search_open"] = false
            savedState["query"] = ""
            historyLimit.value = SongListPaging.PAGE_SIZE
            ui.value = ui.value.copy(page = coerced, searchOpen = false, query = "")
        } else {
            ui.value = ui.value.copy(page = coerced)
        }
    }

    fun setSearchOpen(open: Boolean) {
        savedState["search_open"] = open
        if (!open) {
            savedState["query"] = ""
            if (ui.value.query.isNotEmpty()) historyLimit.value = SongListPaging.PAGE_SIZE
            ui.value = ui.value.copy(searchOpen = false, query = "")
        } else {
            ui.value = ui.value.copy(searchOpen = true)
        }
    }

    fun search(query: String) {
        if (query == ui.value.query) return
        savedState["query"] = query
        historyLimit.value = SongListPaging.PAGE_SIZE
        ui.value = ui.value.copy(query = query)
    }

    fun edit(enabled: Boolean, task: DownloadTask? = null) {
        if (enabled && sections.value == null) return
        val current = ui.value
        val selections = current.selections.toMutableList()
        if (!enabled) {
            selections[current.page] = emptySet()
        } else if (task != null) {
            selections[current.page] = selections[current.page] + task.id
        }
        ui.value = current.copy(editing = enabled, selections = selections)
    }

    fun toggle(id: String) {
        val current = ui.value
        if (!current.editing) return
        updateSelection(if (id in current.selection) current.selection - id else current.selection + id)
    }

    fun selectAll() = changeVisibleSelection(invert = false)

    fun invert() = changeVisibleSelection(invert = true)

    private fun changeVisibleSelection(invert: Boolean) {
        val current = ui.value
        val snapshot = state.value
        if (!current.editing || current.query != snapshot.query || current.page != snapshot.page) return
        viewModelScope.launch {
            val selected = withContext(Dispatchers.Default) {
                val ids = snapshot.visibleTasks(current.page).mapTo(mutableSetOf()) { it.id }
                if (invert) (snapshot.selection - ids) + (ids - snapshot.selection)
                else snapshot.selection + ids
            }
            if (ui.value === current) updateSelection(selected)
        }
    }

    private fun updateSelection(ids: Set<String>) {
        val current = ui.value
        val selections = current.selections.toMutableList()
        selections[current.page] = ids
        ui.value = current.copy(selections = selections)
    }
}
