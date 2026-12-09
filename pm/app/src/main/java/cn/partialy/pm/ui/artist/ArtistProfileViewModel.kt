package cn.partialy.pm.ui.artist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.*
import cn.partialy.pm.network.artist.ArtistRepository
import cn.partialy.pm.network.artist.ArtistResolver
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

internal enum class ArtistTab(val label: String) { SONGS("歌曲"), ALBUMS("专辑"), BIOGRAPHY("百科") }

internal data class ArtistSection<T>(
    val items: List<T> = emptyList(),
    val total: Long? = null,
    val nextKey: String? = null,
    val initialized: Boolean = false,
    val loading: Boolean = false,
    val error: Throwable? = null,
)

internal data class ArtistProfileState(
    val ref: ArtistRef? = null,
    val detail: ArtistDetail? = null,
    val detailLoading: Boolean = false,
    val detailError: Throwable? = null,
    val switching: Boolean = false,
    val tab: ArtistTab = ArtistTab.SONGS,
    val role: ArtistRole = ArtistRole.SING,
    val sort: ArtistSongSort = ArtistSongSort.HOT,
    val roles: Set<ArtistRole> = setOf(ArtistRole.SING),
    val songs: ArtistSection<SongInfo> = ArtistSection(),
    val albums: ArtistSection<ArtistAlbum> = ArtistSection(),
    val biography: ArtistBiography? = null,
    val biographyLoading: Boolean = false,
    val biographyError: Throwable? = null,
    val candidates: List<ArtistSummary> = emptyList(),
)

@HiltViewModel
internal class ArtistProfileViewModel @Inject constructor(
    private val repository: ArtistRepository,
    private val resolver: ArtistResolver,
) : ViewModel() {
    private val mutable = MutableStateFlow(ArtistProfileState())
    val state = mutable.asStateFlow()
    private val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = messages.asSharedFlow()
    private var generation = 0L
    private var detailJob: Job? = null
    private var songsJob: Job? = null
    private var albumsJob: Job? = null
    private var biographyJob: Job? = null
    private var switchJob: Job? = null
    private var switchGeneration = 0L
    private var songsGeneration = 0L
    private var rolesJob: Job? = null
    private var pendingRestoredRole: ArtistRole? = null
    private val songStates = mutableMapOf<Pair<ArtistRole, ArtistSongSort>, ArtistSection<SongInfo>>()

    fun start(ref: ArtistRef, tab: ArtistTab = ArtistTab.SONGS,
              role: ArtistRole = ArtistRole.SING, sort: ArtistSongSort = ArtistSongSort.HOT) {
        if (mutable.value.ref != null) return
        open(ref)
        selectSongs(ArtistRole.SING, sort)
        pendingRestoredRole = role.takeIf { it != ArtistRole.SING && ref.key.source == SongType.QQ }
        selectTab(tab)
    }

    private fun update(block: (ArtistProfileState) -> ArtistProfileState) { mutable.value = block(mutable.value) }

    private fun open(ref: ArtistRef, detail: ArtistDetail? = null, candidates: List<ArtistSummary> = emptyList()) {
        generation++
        detailJob?.cancel(); songsJob?.cancel(); albumsJob?.cancel(); biographyJob?.cancel(); rolesJob?.cancel()
        songStates.clear()
        pendingRestoredRole = null
        mutable.value = ArtistProfileState(ref = ref, detail = detail, candidates = candidates)
        loadDetail(detail)
        loadSongs(reset = true)
    }

    private fun loadDetail(existing: ArtistDetail? = null, fresh: Boolean = false) {
        val key = mutable.value.ref?.key ?: return
        if (!repository.available(key.source)) return
        val token = generation
        detailJob?.cancel()
        update { it.copy(detailLoading = true, detailError = null) }
        detailJob = viewModelScope.launch {
            try {
                val detail = existing ?: repository.detail(key, fresh)
                if (token != generation) return@launch
                update { current ->
                    val stats = detail.summary.stats
                    val merged = stats.copy(songCount = stats.songCount ?: current.songs.total.takeIf { current.role == ArtistRole.SING },
                        albumCount = stats.albumCount ?: current.albums.total)
                    current.copy(ref = detail.summary.ref, detail = detail.copy(summary = detail.summary.copy(stats = merged)), detailLoading = false)
                }
                if (key.source == SongType.WY) {
                    val count = try { repository.fanCount(key) } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { null }
                    if (token == generation && count != null) update { current ->
                        current.copy(detail = current.detail?.let {
                            it.copy(summary = it.summary.copy(stats = it.summary.stats.copy(fanCount = count)))
                        })
                    }
                }
                if (token == generation && key.source == SongType.QQ) {
                    rolesJob?.cancel()
                    rolesJob = viewModelScope.launch {
                        try {
                            val roles = repository.availableRoles(key)
                            if (token == generation) {
                                update { it.copy(roles = roles) }
                                val restored = pendingRestoredRole
                                pendingRestoredRole = null
                                if (restored != null && restored in roles) selectSongs(restored, mutable.value.sort)
                            }
                        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) {}
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (token == generation) update { it.copy(detailLoading = false, detailError = error) } }
        }
    }

    fun selectTab(tab: ArtistTab) {
        update { it.copy(tab = tab) }
        val current = mutable.value
        when (tab) {
            ArtistTab.SONGS -> if (!current.songs.initialized && !current.songs.loading) loadSongs(reset = true)
            ArtistTab.ALBUMS -> if (!current.albums.initialized && !current.albums.loading) loadAlbums(reset = true)
            ArtistTab.BIOGRAPHY -> if (current.biography == null && !current.biographyLoading) loadBiography()
        }
    }

    fun selectSongs(role: ArtistRole, sort: ArtistSongSort) {
        val current = mutable.value
        if (role !in current.roles || (role == current.role && sort == current.sort)) return
        pendingRestoredRole = null
        songsJob?.cancel()
        songsGeneration++
        songStates[current.role to current.sort] = current.songs.copy(loading = false)
        val page = songStates[role to sort] ?: ArtistSection()
        update { it.copy(role = role, sort = sort, songs = page) }
        if (!page.initialized) loadSongs(reset = true)
    }

    fun next(tab: ArtistTab = mutable.value.tab) {
        when (tab) {
            ArtistTab.SONGS -> loadSongs(reset = false)
            ArtistTab.ALBUMS -> loadAlbums(reset = false)
            ArtistTab.BIOGRAPHY -> Unit
        }
    }

    fun refresh(tab: ArtistTab = mutable.value.tab) {
        loadDetail(fresh = true)
        when (tab) {
            ArtistTab.SONGS -> loadSongs(reset = true, fresh = true)
            ArtistTab.ALBUMS -> loadAlbums(reset = true, fresh = true)
            ArtistTab.BIOGRAPHY -> loadBiography(fresh = true)
        }
    }

    private fun loadSongs(reset: Boolean, fresh: Boolean = false) {
        val current = mutable.value
        val key = current.ref?.key ?: return
        if (!repository.available(key.source)) {
            update { it.copy(songs = it.songs.copy(loading = false, error = IllegalStateException("当前音源已停用"))) }
            return
        }
        val old = current.songs
        if (!reset && (old.loading || !old.initialized || old.nextKey == null)) return
        if (reset) songsJob?.cancel()
        val cursor = if (reset) null else old.nextKey
        val token = generation
        val request = ++songsGeneration
        val role = current.role
        val sort = current.sort
        update { it.copy(songs = old.copy(loading = true, error = null)) }
        songsJob = viewModelScope.launch {
            try {
                val page = repository.songs(key, role, sort, cursor, fresh = fresh)
                if (token != generation || request != songsGeneration || mutable.value.role != role || mutable.value.sort != sort) return@launch
                val next = merge(old, page, reset) { it.type to it.id }
                songStates[role to sort] = next
                update { it.copy(songs = next) }
                if (role == ArtistRole.SING && page.total != null) update { value ->
                    value.copy(detail = value.detail?.let {
                        it.copy(summary = it.summary.copy(stats = it.summary.stats.copy(songCount = page.total)))
                    })
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (token == generation && request == songsGeneration && mutable.value.role == role && mutable.value.sort == sort) {
                    update { it.copy(songs = old.copy(loading = false, error = error)) }
                }
            }
        }
    }

    private fun loadAlbums(reset: Boolean, fresh: Boolean = false) {
        val current = mutable.value
        val key = current.ref?.key ?: return
        val old = current.albums
        if (!reset && (old.loading || !old.initialized || old.nextKey == null)) return
        if (reset) albumsJob?.cancel()
        val token = generation
        update { it.copy(albums = old.copy(loading = true, error = null)) }
        albumsJob = viewModelScope.launch {
            try {
                val page = repository.albums(key, if (reset) null else old.nextKey, fresh = fresh)
                if (token != generation) return@launch
                update { it.copy(albums = merge(old, page, reset) { album -> album.key }) }
                if (page.total != null) update { value ->
                    value.copy(detail = value.detail?.let {
                        it.copy(summary = it.summary.copy(stats = it.summary.stats.copy(albumCount = page.total)))
                    })
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (token == generation) update { it.copy(albums = old.copy(loading = false, error = error)) } }
        }
    }

    private fun loadBiography(fresh: Boolean = false) {
        val ref = mutable.value.ref ?: return
        val token = generation
        biographyJob?.cancel()
        update { it.copy(biographyLoading = true, biographyError = null) }
        biographyJob = viewModelScope.launch {
            try {
                val detail = mutable.value.detail ?: repository.detail(ref.key, fresh)
                val bio = repository.biography(detail, fresh)
                if (token == generation) update { it.copy(biography = bio, biographyLoading = false) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (token == generation) update { it.copy(biographyLoading = false, biographyError = error) } }
        }
    }

    fun switchSource(target: SongType) {
        val ref = mutable.value.ref ?: return
        if (!repository.available(target)) return
        switchJob?.cancel()
        val request = ++switchGeneration
        if (ref.key.source == target) { update { it.copy(switching = false) }; return }
        val token = generation
        update { it.copy(switching = true) }
        switchJob = viewModelScope.launch {
            try {
                val matches = resolver.exact(target, ref.name)
                if (token != generation || request != switchGeneration) return@launch
                if (matches.isEmpty()) { messages.tryEmit("未找到同名歌手"); return@launch }
                val selected = matches.first().ref
                val detail = repository.detail(selected.key)
                if (token == generation && request == switchGeneration) open(detail.summary.ref, detail, matches)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (token == generation && request == switchGeneration) messages.tryEmit("切换音源失败") }
            finally { if (token == generation && request == switchGeneration) update { it.copy(switching = false) } }
        }
    }

    fun switchCandidate(ref: ArtistRef) {
        val current = mutable.value
        if (ref.key == current.ref?.key || ref.key.source != current.ref?.key?.source) return
        val token = generation
        switchJob?.cancel()
        val request = ++switchGeneration
        update { it.copy(switching = true) }
        switchJob = viewModelScope.launch {
            try {
                val detail = repository.detail(ref.key)
                if (token == generation && request == switchGeneration) open(detail.summary.ref, detail, current.candidates)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (token == generation && request == switchGeneration) messages.tryEmit("歌手查询失败") }
            finally { if (token == generation && request == switchGeneration) update { it.copy(switching = false) } }
        }
    }
}

internal fun <T, K> merge(old: ArtistSection<T>, page: ArtistPage<T>, reset: Boolean, key: (T) -> K): ArtistSection<T> {
    val combined = ((if (reset) emptyList() else old.items) + page.items).distinctBy(key)
    val progress = reset || (combined.size > old.items.size && page.nextKey != old.nextKey)
    return ArtistSection(combined, page.total ?: old.total, page.nextKey.takeIf { page.hasMore && progress },
        initialized = true, error = if (!reset && page.hasMore && !progress) IllegalStateException("分页没有新数据") else null)
}
