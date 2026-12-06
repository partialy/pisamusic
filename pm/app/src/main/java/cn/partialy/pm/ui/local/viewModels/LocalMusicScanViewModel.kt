package cn.partialy.pm.ui.local.viewModels

import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.ui.local.LocalScanResultFilter
import cn.partialy.pm.utils.LocalMusicScanProgress
import cn.partialy.pm.utils.LocalMusicTreeLimitException
import cn.partialy.pm.utils.LocalSongImportResult
import cn.partialy.pm.utils.LocalSongProvider
import cn.partialy.pm.utils.LocalSongScanCandidate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import java.util.concurrent.atomic.AtomicLong

@HiltViewModel
class LocalMusicScanViewModel @Inject constructor(
    private val songs: LocalSongProvider,
) : ViewModel() {
    sealed interface State {
        data object Initial : State
        data class Scanning(val target: ScanTarget, val progress: LocalMusicScanProgress) : State
        data class Results(
            val target: ScanTarget, val candidates: List<LocalSongScanCandidate>, val importFailed: Boolean = false,
        ) : State
        data class Importing(val results: Results) : State
        data class Imported(val summary: LocalSongImportResult) : State
        data class Failed(val target: ScanTarget, val reason: ScanFailure) : State
    }

    enum class ScanFailure { PERMISSION, LIMIT, READ }
    data class ScanTarget(val tree: Uri?, val filterShort: Boolean)

    private val mutableState = MutableStateFlow<State>(State.Initial)
    val state = mutableState.asStateFlow()
    val selectedKeys = mutableSetOf<String>()
    var query: String = ""
    var resultFilter: LocalScanResultFilter = LocalScanResultFilter.ALL
    private var job: Job? = null
    private val generation = AtomicLong()

    fun scan(target: ScanTarget) {
        if (mutableState.value is State.Importing) return
        job?.cancel()
        val scanId = generation.incrementAndGet()
        selectedKeys.clear()
        query = ""
        resultFilter = LocalScanResultFilter.ALL
        mutableState.value = State.Scanning(target, LocalMusicScanProgress(null, 0, 0, 0))
        job = viewModelScope.launch {
            try {
                val candidates = withContext(Dispatchers.IO) {
                    var lastUpdate = 0L
                    val progress: (LocalMusicScanProgress) -> Unit = { progress ->
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastUpdate > 140) {
                            lastUpdate = now
                            mutableState.update { state ->
                                if (generation.get() == scanId && state is State.Scanning) State.Scanning(target, progress)
                                else state
                            }
                        }
                    }
                    if (target.tree == null) songs.scanMediaStoreSongs(target.filterShort, progress)
                    else songs.scanDocumentTreeSongs(target.tree, target.filterShort, progress)
                }
                candidates.filterNot { it.isExisting || it.filteredOut }.mapTo(selectedKeys) { it.scanKey }
                mutableState.value = State.Results(target, candidates)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = when (e) {
                    is SecurityException -> ScanFailure.PERMISSION
                    is LocalMusicTreeLimitException -> ScanFailure.LIMIT
                    else -> ScanFailure.READ
                }
                mutableState.value = State.Failed(target, failure)
            }
        }
    }

    fun cancel() {
        if (mutableState.value is State.Importing) return
        generation.incrementAndGet()
        job?.cancel()
        resultFilter = LocalScanResultFilter.ALL
        mutableState.value = State.Initial
    }

    fun import() {
        val results = mutableState.value as? State.Results ?: return
        val keys = selectedKeys.toSet()
        if (keys.isEmpty()) return
        mutableState.value = State.Importing(results.copy(importFailed = false))
        job = viewModelScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) { songs.importScannedSongs(results.candidates, keys) }
                if (summary.importedCount == 0 && summary.skippedCount == 0 && summary.unavailableCount > 0) {
                    mutableState.value = State.Failed(results.target, ScanFailure.READ)
                } else {
                    mutableState.value = State.Imported(summary)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.value = results.copy(importFailed = true)
            }
        }
    }

    fun acknowledgeImportError() {
        mutableState.update { if (it is State.Results && it.importFailed) it.copy(importFailed = false) else it }
    }
}
