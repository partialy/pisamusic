package cn.partialy.pm.logging.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.fault.FaultReportRepository
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.db.LogCenterSummary
import cn.partialy.pm.logging.db.LogQueryRepository
import cn.partialy.pm.logging.db.UnifiedLogItem
import cn.partialy.pm.logging.export.LogExporter
import cn.partialy.pm.logging.upload.LogUploadRepository
import cn.partialy.pm.network.auth.AccountSessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import javax.inject.Inject

data class LogCenterUiState(
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val uploading: Boolean = false,
    val items: List<UnifiedLogItem> = emptyList(),
    val hasMore: Boolean = false,
    val summary: LogCenterSummary = LogCenterSummary(0L, 0L, 0L, 0L, 50L * 1024L * 1024L),
    val selectedCategory: LogCategory? = null,
    val minLevel: LogLevel? = null,
    val traceFilter: String = "",
    val isLoggedIn: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class LogCenterViewModel @Inject constructor(
    application: Application,
    private val queryRepository: LogQueryRepository,
    private val exporter: LogExporter,
    private val faultReportRepository: FaultReportRepository,
    private val logUploadRepository: LogUploadRepository,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(LogCenterUiState())
    val uiState: StateFlow<LogCenterUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val loggedIn = AccountSessionStore.read(getApplication()).loggedIn
        _uiState.update { it.copy(loading = true, errorMessage = null, isLoggedIn = loggedIn) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val state = _uiState.value
                    val summary = queryRepository.loadSummary()
                    val page = queryRepository.queryPage(
                        category = state.selectedCategory,
                        minLevel = state.minLevel,
                        traceId = state.traceFilter.ifBlank { null },
                        limit = PAGE_SIZE,
                    )
                    summary to page
                }
            }.onSuccess { (summary, page) ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        items = page,
                        hasMore = page.size >= PAGE_SIZE,
                        summary = summary,
                        errorMessage = null,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        errorMessage = err.message ?: "加载日志失败",
                    )
                }
            }
        }
    }

    fun loadMore() {
        val current = _uiState.value
        if (current.loading || current.loadingMore || !current.hasMore) return
        val last = current.items.lastOrNull() ?: return
        _uiState.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    queryRepository.queryPage(
                        category = current.selectedCategory,
                        minLevel = current.minLevel,
                        traceId = current.traceFilter.ifBlank { null },
                        beforeOccurredAt = last.occurredAt,
                        beforeStableKey = last.stableKey,
                        limit = PAGE_SIZE,
                    )
                }
            }.onSuccess { more ->
                _uiState.update {
                    it.copy(
                        loadingMore = false,
                        items = it.items + more,
                        hasMore = more.size >= PAGE_SIZE,
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(loadingMore = false) }
            }
        }
    }

    fun selectCategory(category: LogCategory?) {
        if (_uiState.value.selectedCategory == category) return
        _uiState.update { it.copy(selectedCategory = category) }
        refresh()
    }

    fun selectMinLevel(level: LogLevel?) {
        if (_uiState.value.minLevel == level) return
        _uiState.update { it.copy(minLevel = level) }
        refresh()
    }

    fun applyTraceFilter(traceId: String) {
        val trimmed = traceId.trim()
        if (_uiState.value.traceFilter == trimmed) return
        _uiState.update { it.copy(traceFilter = trimmed) }
        refresh()
    }

    fun clearCurrentLogs(onDone: (Boolean) -> Unit) {
        val category = _uiState.value.selectedCategory
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                queryRepository.clearLogs(category = category)
            }
            onDone(ok)
            refresh()
        }
    }

    suspend fun loadTraceTimeline(traceId: String): List<UnifiedLogItem> = withContext(Dispatchers.IO) {
        queryRepository.queryFullTrace(traceId)
    }

    suspend fun exportZip(outputStream: OutputStream): Int = withContext(Dispatchers.IO) {
        val state = _uiState.value
        exporter.exportToZip(
            outputStream = outputStream,
            category = state.selectedCategory,
            minLevel = state.minLevel,
            traceId = state.traceFilter.ifBlank { null },
        )
    }

    fun submitPendingReports(onResult: (Result<Int>) -> Unit) {
        if (!AccountSessionStore.read(getApplication()).loggedIn) {
            onResult(Result.failure(IllegalStateException("请先登录后再上报诊断日志")))
            return
        }
        if (_uiState.value.uploading) return
        _uiState.update { it.copy(uploading = true) }
        viewModelScope.launch {
            val result = runCatching {
                var uploadedTotal = 0
                var legacyError: Throwable? = null
                var genericError: Throwable? = null

                try {
                    val legacy = faultReportRepository.submitPending()
                    uploadedTotal += legacy.acceptedCount + legacy.duplicateCount + legacy.uploadedTraceCount
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: IllegalArgumentException) {
                    // 无旧故障/换源待上报属于正常空态，继续上报通用事件。
                } catch (err: Throwable) {
                    legacyError = err
                }

                try {
                    val batch = logUploadRepository.uploadBatch(triggerMode = "manual")
                    if (batch != null) {
                        uploadedTotal += batch.acceptedIds.size + batch.duplicateIds.size
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Throwable) {
                    genericError = err
                }

                if (uploadedTotal == 0) {
                    val err = genericError ?: legacyError
                    if (err != null) throw err
                    throw IllegalStateException("暂无待上报的诊断日志")
                }
                uploadedTotal
            }
            _uiState.update { it.copy(uploading = false) }
            onResult(result)
            refresh()
        }
    }

    fun uploadTrace(traceId: String, onResult: (Result<Int>) -> Unit) {
        if (!AccountSessionStore.read(getApplication()).loggedIn) {
            onResult(Result.failure(IllegalStateException("请先登录后再上报诊断日志")))
            return
        }
        if (_uiState.value.uploading) return
        _uiState.update { it.copy(uploading = true) }
        viewModelScope.launch {
            val result = runCatching {
                val batch = logUploadRepository.uploadTrace(traceId)
                    ?: throw IllegalStateException("该链路暂无可上报的诊断日志")
                batch.acceptedIds.size + batch.duplicateIds.size
            }
            _uiState.update { it.copy(uploading = false) }
            onResult(result)
            refresh()
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
    }
}
