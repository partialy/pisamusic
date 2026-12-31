package cn.partialy.pm.player.source

import cn.partialy.pm.model.SongType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.TimeSource

@Singleton
class PlaybackSourceStateStore @Inject constructor() {
    enum class LoadingKind { SOURCE, CUSTOM_SOURCE, KUGOU_FALLBACK }

    data class LoadingPhase(
        val kind: LoadingKind,
        val startedAt: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow(),
    )

    data class LoadingRequest(
        val id: Long,
        val songKey: String,
        val usesCustomSource: Boolean,
        val phase: LoadingPhase,
    )

    private val lock = Any()
    private var loadingSequence = 0L
    private val _loading = MutableStateFlow<LoadingRequest?>(null)
    val loading: StateFlow<LoadingRequest?> = _loading.asStateFlow()

    fun beginLoading(songKey: String, usesCustomSource: Boolean = false): Long = synchronized(lock) {
        val id = ++loadingSequence
        _loading.value = LoadingRequest(id, songKey, usesCustomSource, LoadingPhase(LoadingKind.SOURCE))
        id
    }

    fun updateLoadingKind(id: Long?, kind: LoadingKind) = synchronized(lock) {
        val current = _loading.value
        if (current != null && current.id == id && current.phase.kind != kind) {
            _loading.value = current.copy(phase = LoadingPhase(kind))
        }
    }

    fun endLoading(id: Long) = synchronized(lock) {
        if (_loading.value?.id == id) _loading.value = null
    }
    private val _activeSource = MutableStateFlow<ActivePlaybackSourceState?>(null)
    val activeSource: StateFlow<ActivePlaybackSourceState?> = _activeSource.asStateFlow()

    @Volatile
    private var currentGeneration: Long = 0L

    @Volatile
    private var _listenTogetherActive: Boolean = false
    val isListenTogetherActive: Boolean get() = _listenTogetherActive

    fun setListenTogetherActive(active: Boolean) {
        _listenTogetherActive = active
    }

    fun nextGeneration(): Long = synchronized(lock) {
        currentGeneration += 1L
        currentGeneration
    }

    fun commit(state: ActivePlaybackSourceState): Boolean = synchronized(lock) {
        if (state.generation < currentGeneration) return false
        currentGeneration = state.generation
        _activeSource.value = state
        true
    }

    fun clearForSongChange(nextGeneration: Long? = null): Long = synchronized(lock) {
        val gen = nextGeneration ?: (currentGeneration + 1L)
        if (gen >= currentGeneration) {
            currentGeneration = gen
            _activeSource.value = null
        }
        currentGeneration
    }

    fun clear() = synchronized(lock) {
        currentGeneration += 1L
        _activeSource.value = null
    }

    fun isCurrentSongSwitched(mediaId: String): Boolean {
        val current = _activeSource.value ?: return false
        return current.mediaId == mediaId && current.isSwitched && current.actualSource != SongType.LOCAL
    }
}
