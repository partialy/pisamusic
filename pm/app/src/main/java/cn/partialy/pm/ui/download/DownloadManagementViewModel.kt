package cn.partialy.pm.ui.download

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DownloadActiveQueueSummary(
    val total: Int = 0,
    val runningCount: Int = 0,
    val queuedCount: Int = 0,
    val pausedCount: Int = 0,
    val saveFailedCount: Int = 0,
    val canPauseAny: Boolean = false,
    val canResumeAny: Boolean = false,
)

data class DownloadManagementState(
    val tasks: List<DownloadTask> = emptyList(),
    val page: Int = 0,
    val query: String = "",
    val searchOpen: Boolean = false,
    val editing: Boolean = false,
    val selections: List<Set<String>> = listOf(emptySet(), emptySet()),
) {
    fun visibleTasks(page: Int): List<DownloadTask> = tasks.filter { task ->
        task.status.isTerminal == (page == 1) && (
            page == 0 ||
                query.isBlank() ||
                task.title.contains(query, ignoreCase = true) ||
                task.artist.contains(query, ignoreCase = true) ||
                task.fileName?.contains(query, ignoreCase = true) == true
            )
    }

    val activeTasks: List<DownloadTask> get() = tasks.filter { !it.status.isTerminal }
    val completedTasks: List<DownloadTask> get() = tasks.filter { it.status.isTerminal }
    val activeCount: Int get() = activeTasks.size
    val completedCount: Int get() = completedTasks.size
    val playableCandidateCount: Int get() = completedTasks.count { it.status == DownloadTaskStatus.COMPLETED }
    val selection: Set<String> get() = selections[page]

    val activeSummary: DownloadActiveQueueSummary
        get() {
            var running = 0
            var queued = 0
            var paused = 0
            var saveFailed = 0
            var canPause = false
            var canResume = false
            var total = 0
            for (task in tasks) {
                if (task.status.isTerminal) continue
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
            return DownloadActiveQueueSummary(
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

/** 选择属于页面而非过滤结果，搜索改变不丢失隐藏条目的选择。 */
@HiltViewModel
class DownloadManagementViewModel @Inject constructor(
    repository: DownloadTaskRepository,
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
    val state = combine(repository.tasks, ui) { tasks, current ->
        current.copy(
            tasks = tasks,
            selections = current.selections.mapIndexed { page, ids ->
                ids.intersect(tasks.filter { it.status.isTerminal == (page == 1) }.map { it.id }.toSet())
            },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ui.value.copy(tasks = repository.tasks.value))

    fun selectPage(page: Int) {
        if (ui.value.editing) return
        val coerced = page.coerceIn(0, 1)
        savedState["page"] = coerced
        if (coerced == 0 && (ui.value.searchOpen || ui.value.query.isNotEmpty())) {
            savedState["search_open"] = false
            savedState["query"] = ""
            ui.value = ui.value.copy(page = coerced, searchOpen = false, query = "")
        } else {
            ui.value = ui.value.copy(page = coerced)
        }
    }

    fun setSearchOpen(open: Boolean) {
        savedState["search_open"] = open
        if (!open) {
            savedState["query"] = ""
            ui.value = ui.value.copy(searchOpen = false, query = "")
        } else {
            ui.value = ui.value.copy(searchOpen = true)
        }
    }

    fun search(query: String) {
        savedState["query"] = query
        ui.value = ui.value.copy(query = query)
    }

    fun edit(enabled: Boolean, task: DownloadTask? = null) {
        val current = state.value
        val selections = current.selections.toMutableList()
        if (!enabled) {
            selections[current.page] = emptySet()
        } else if (task != null) {
            selections[current.page] = selections[current.page] + task.id
        }
        ui.value = ui.value.copy(editing = enabled, selections = selections)
    }

    fun toggle(id: String) {
        if (!ui.value.editing) return
        val current = state.value
        updateSelection(if (id in current.selection) current.selection - id else current.selection + id)
    }

    fun selectAll() = updateSelection(state.value.selection + state.value.visibleTasks(state.value.page).map { it.id })

    fun invert() {
        val current = state.value
        val visible = current.visibleTasks(current.page).map { it.id }.toSet()
        updateSelection((current.selection - visible) + (visible - current.selection))
    }

    private fun updateSelection(ids: Set<String>) {
        val selections = state.value.selections.toMutableList()
        selections[ui.value.page] = ids
        ui.value = ui.value.copy(selections = selections)
    }
}
