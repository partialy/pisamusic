package cn.partialy.pm.ui.lyricmatch

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.lyric.*
import cn.partialy.pm.model.*
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

internal enum class MatchStatus { LOADING, READY, EMPTY, ERROR }
internal data class MatchCandidate(val row: SearchTrackRow, val revision: Long,
    val status: MatchStatus = MatchStatus.LOADING, val raw: RawLyric? = null, val preview: LyricContent? = null)
internal data class MatchGroup(val source: SearchSource, val revision: Long,
    val status: MatchStatus = MatchStatus.LOADING, val candidates: List<MatchCandidate> = emptyList())
internal data class MatchScreen(val groups: List<MatchGroup> = emptyList(), val saving: Boolean = false,
    val saved: Boolean = false, val invalid: Boolean = false, val saveFailed: Boolean = false)

@HiltViewModel
class LocalLyricMatchViewModel @Inject constructor(
    private val search: SongSearchRepository, private val lyrics: LyricRepository,
    private val matches: LocalLyricMatchRepository, private val music: MusicController,
    private val config: ConfigManager, private val savedState: SavedStateHandle,
) : ViewModel() {
    internal val target = music.currentSong.value?.takeIf {
        it.type == SongType.LOCAL && it.availableForPlayback &&
            songIdentityKey(it) == savedState.get<String>("targetKey")
    }?.copy(embeddedCoverArt = null)
    internal val keyword: String get() = savedState.get<String>("keyword") ?: target?.name.orEmpty()
    private val mutable = MutableStateFlow(MatchScreen(invalid = target == null))
    internal val state = mutable.asStateFlow()
    private val searches = Semaphore(3)
    private val requests = Semaphore(6)
    private val groups = mutableMapOf<SearchSource, Job>()
    private val candidates = mutableMapOf<Pair<SearchSource, String>, Job>()
    private var revision = 0L
    private var started = false

    init {
        viewModelScope.launch {
            music.currentSong.collect {
                if (target == null || it?.let(::songIdentityKey) != songIdentityKey(target)) {
                    cancelQueries()
                    mutable.update { screen -> screen.copy(invalid = true) }
                }
            }
        }
        viewModelScope.launch {
            config.runtimeChanges.collect {
                val allowed = search.lyricSources().toSet()
                val removed = mutable.value.groups.filter { it.source !in allowed }.map { it.source }
                removed.forEach { source -> cancelGroup(source) }
                if (removed.isNotEmpty()) mutable.update { screen -> screen.copy(groups = screen.groups.filter { it.source in allowed }) }
            }
        }
    }
    internal fun start(defaultKeyword: String) {
        if (started) return
        started = true
        query(savedState.get<String>("keyword") ?: defaultKeyword)
    }
    internal fun query(text: String) {
        if (mutable.value.saving || mutable.value.invalid || text.isBlank()) return
        cancelQueries()
        savedState["keyword"] = text.trim()
        val next = search.lyricSources().map { MatchGroup(it, ++revision) }
        mutable.value = MatchScreen(groups = next)
        next.forEach(::launchGroup)
    }
    internal fun retry(source: SearchSource) {
        if (mutable.value.saving || mutable.value.invalid || source !in search.lyricSources()) return
        val old = mutable.value.groups.firstOrNull { it.source == source } ?: return
        cancelGroup(source)
        val next = old.copy(revision = ++revision, status = MatchStatus.LOADING, candidates = emptyList())
        replaceGroup(old.revision, next)
        launchGroup(next)
    }
    private fun launchGroup(group: MatchGroup) {
        val query = keyword
        groups[group.source] = viewModelScope.launch {
            try {
                val result = searches.withPermit {
                    withTimeout(15_000) { search.page(group.source, query, 1, 3, preview = true) }
                }
                ensureActive()
                val items = result.rows.map { MatchCandidate(it, ++revision) }
                val next = group.copy(status = if (items.isEmpty()) MatchStatus.EMPTY else MatchStatus.READY, candidates = items)
                if (!replaceGroup(group.revision, next)) return@launch
                items.forEach { launchCandidate(next, it) }
            } catch (_: TimeoutCancellationException) {
                replaceGroup(group.revision, group.copy(status = MatchStatus.ERROR))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                replaceGroup(group.revision, group.copy(status = MatchStatus.ERROR))
            }
        }
    }
    internal fun retry(group: MatchGroup, item: MatchCandidate) {
        if (mutable.value.saving || mutable.value.invalid) return
        val next = item.copy(revision = ++revision, status = MatchStatus.LOADING, raw = null, preview = null)
        if (replaceCandidate(group, item.revision, next)) launchCandidate(group, next)
    }
    private fun launchCandidate(group: MatchGroup, item: MatchCandidate) {
        val key = group.source to item.row.stableId
        candidates.remove(key)?.cancel()
        candidates[key] = viewModelScope.launch {
            try {
                val raw = requests.withPermit { withTimeout(15_000) { lyrics.fetchMatchCandidate(item.row.toSongInfo()) } }
                val content = withContext(Dispatchers.Default) { raw?.let(::validMatch) }
                ensureActive()
                replaceCandidate(group, item.revision, item.copy(status = if (content == null) MatchStatus.EMPTY else MatchStatus.READY,
                    raw = raw.takeIf { content != null }, preview = content))
            } catch (_: TimeoutCancellationException) {
                replaceCandidate(group, item.revision, item.copy(status = MatchStatus.ERROR))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                replaceCandidate(group, item.revision, item.copy(status = MatchStatus.ERROR))
            }
        }
    }
    private fun replaceGroup(expected: Long, next: MatchGroup): Boolean {
        val screen = mutable.value
        if (screen.invalid || screen.groups.none { it.source == next.source && it.revision == expected }) return false
        mutable.value = screen.copy(groups = screen.groups.map { if (it.source == next.source) next else it })
        return true
    }
    private fun replaceCandidate(group: MatchGroup, expected: Long, next: MatchCandidate): Boolean {
        val current = mutable.value.groups.firstOrNull { it.source == group.source && it.revision == group.revision } ?: return false
        if (current.candidates.none { it.row.stableId == next.row.stableId && it.revision == expected }) return false
        return replaceGroup(group.revision, current.copy(candidates = current.candidates.map { if (it.row.stableId == next.row.stableId) next else it }))
    }
    internal fun canUse(group: MatchGroup, item: MatchCandidate): Boolean =
        !mutable.value.saving && !mutable.value.invalid && item.status == MatchStatus.READY &&
            group.source in search.lyricSources() && mutable.value.groups.any {
                it.source == group.source && it.revision == group.revision && it.candidates.any { c -> c.revision == item.revision && c.status == MatchStatus.READY }
            } && target?.let { songIdentityKey(it) == music.currentSong.value?.let(::songIdentityKey) } == true

    internal fun save(group: MatchGroup, item: MatchCandidate) {
        val local = target ?: return
        val raw = item.raw ?: return
        if (!canUse(group, item)) return
        mutable.update { it.copy(saving = true, saveFailed = false) }
        viewModelScope.launch {
            try {
                matches.save(local, item.row.toSongInfo(), raw)
                cancelQueries()
                mutable.update { it.copy(saving = false, saved = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(saving = false, saveFailed = true) }
            }
        }
    }
    internal fun consumeFailure() { mutable.update { it.copy(saveFailed = false) } }
    private fun cancelGroup(source: SearchSource) {
        groups.remove(source)?.cancel()
        candidates.keys.filter { it.first == source }.forEach { candidates.remove(it)?.cancel() }
    }
    private fun cancelQueries() {
        groups.values.forEach { it.cancel() }; groups.clear()
        candidates.values.forEach { it.cancel() }; candidates.clear()
    }
}
