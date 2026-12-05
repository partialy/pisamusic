package cn.partialy.pm.ui.local.viewModels

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.local.LocalTrackBadges
import cn.partialy.pm.ui.local.LocalTrackMetadata
import cn.partialy.pm.ui.playlistdetail.PlaylistSortOrder
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.LocalSongStore
import cn.partialy.pm.utils.localdata.LocalMusicFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Collator
import java.util.Locale
import javax.inject.Inject

internal enum class LocalMusicTab { ALL, ARTISTS, ALBUMS, FOLDERS }

internal data class LocalMusicGroup(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val folders: List<LocalMusicFolder> = emptyList(),
    val tracks: List<LocalLibraryTrack>,
)

internal data class LocalMusicLibrary(
    val tracks: List<LocalLibraryTrack>,
    val artists: List<LocalMusicGroup>,
    val albums: List<LocalMusicGroup>,
    val folders: List<LocalMusicGroup>,
) {
    fun groups(tab: LocalMusicTab): List<LocalMusicGroup> = when (tab) {
        LocalMusicTab.ALL -> emptyList()
        LocalMusicTab.ARTISTS -> artists
        LocalMusicTab.ALBUMS -> albums
        LocalMusicTab.FOLDERS -> folders
    }

    companion object {
        val Empty = LocalMusicLibrary(emptyList(), emptyList(), emptyList(), emptyList())

        fun from(tracks: List<LocalLibraryTrack>): LocalMusicLibrary {
            val artists = tracks.groupBy { it.song.artist.trim().takeUnless { name -> name.equals("<unknown>", true) }.orEmpty() }
                .map { (name, songs) -> LocalMusicGroup("artist:$name", name, tracks = songs) }
            val albums = tracks.groupBy { track ->
                val title = track.song.album.orEmpty().trim().takeUnless { it.equals("<unknown>", true) }.orEmpty()
                title to if (title.isEmpty()) "" else track.song.artist
            }.map { (key, songs) ->
                LocalMusicGroup("album:${key.first.length}:${key.first}:${key.second}", key.first, tracks = songs)
            }
            val folders = tracks.flatMap { track ->
                val known = track.folders.map { it.key }.distinct()
                val keys = known.ifEmpty { listOf(track.parentPath?.let { "file:$it" } ?: "unknown") }
                keys.map { it to track }
            }.groupBy({ it.first }, { it.second }).map { (key, songs) ->
                val sources = songs.flatMap { it.folders }.filter { it.key == key }.distinctBy { it.treeUri }
                val first = sources.firstOrNull()
                val path = if (key.startsWith("file:")) songs.first().parentPath else first?.path
                LocalMusicGroup(key, first?.name ?: path?.let { File(it).name }.orEmpty(), path, sources, songs)
            }
            return LocalMusicLibrary(tracks, artists, albums, folders)
        }
    }
}

@HiltViewModel
class LocalMusicViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val songStore: LocalSongStore,
    private val metadata: LocalTrackMetadata,
    private val lyrics: LyricRepository,
    manualMatches: cn.partialy.pm.lyric.LocalLyricMatchRepository,
) : ViewModel() {
    private val mutableLibrary = MutableStateFlow(LocalMusicLibrary.Empty)
    internal val library = mutableLibrary.asStateFlow()
    private val mutableBadges = MutableStateFlow<Map<String, LocalTrackBadges>>(emptyMap())
    internal val badges = mutableBadges.asStateFlow()
    private val mutableLoading = MutableStateFlow(false)
    val loading = mutableLoading.asStateFlow()
    private val mutableLoadFailed = MutableStateFlow(false)
    val loadFailed = mutableLoadFailed.asStateFlow()
    private var loadJob: Job? = null
    private var badgeJob: Job? = null
    private val collator = Collator.getInstance(Locale.CHINESE)

    var cloud: Boolean
        get() = saved["cloud"] ?: false
        set(value) { saved["cloud"] = value }
    var cloudPlatform: Int
        get() = saved["cloudPlatform"] ?: 0
        set(value) { saved["cloudPlatform"] = value }
    var cloudEditing: Boolean
        get() = saved["cloudEditing"] ?: false
        set(value) { saved["cloudEditing"] = value }
    internal var localTab: LocalMusicTab
        get() = LocalMusicTab.entries[saved["localTab"] ?: 0]
        set(value) { saved["localTab"] = value.ordinal }
    var groupKey: String?
        get() = saved["groupKey"]
        set(value) { saved["groupKey"] = value }
    var search: String
        get() = saved[searchKey("text")] ?: ""
        set(value) { saved[searchKey("text")] = value }
    var searchOpen: Boolean
        get() = saved[searchKey("open")] ?: false
        set(value) { saved[searchKey("open")] = value }
    var sort: PlaylistSortOrder
        get() = PlaylistSortOrder.entries[saved[searchKey("sort")] ?: 0]
        set(value) { saved[searchKey("sort")] = value.ordinal }

    private fun searchKey(suffix: String): String = "search:${if (groupKey == null) "all" else "group"}:$suffix"

    init {
        viewModelScope.launch {
            var seen = emptyMap<String, Long>()
            manualMatches.versions.collectLatest { versions ->
                val changed = versions.filter { (key, version) -> seen[key] != version }.keys
                seen = versions
                if (changed.isNotEmpty()) readBadges(mutableLibrary.value.tracks, changed)
            }
        }
    }

    internal fun visibleTracks(group: LocalMusicGroup? = null): List<LocalLibraryTrack> {
        val tracks = group?.tracks ?: mutableLibrary.value.tracks
        val wanted = search.trim()
        val filtered = if (wanted.isEmpty()) tracks else tracks.filter {
            it.song.name.contains(wanted, true) || it.song.artist.contains(wanted, true)
        }
        return when (sort) {
            PlaylistSortOrder.DEFAULT -> filtered
            PlaylistSortOrder.TITLE_ASC -> filtered.sortedWith { a, b -> collator.compare(a.song.name, b.song.name) }
            PlaylistSortOrder.ARTIST_ASC -> filtered.sortedWith { a, b -> collator.compare(a.song.artist, b.song.artist) }
        }
    }

    fun reload() {
        loadJob?.cancel()
        badgeJob?.cancel()
        mutableLoading.value = true
        loadJob = viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.IO) { LocalMusicLibrary.from(songStore.queryLibrary()) }
                mutableBadges.value = emptyMap()
                mutableLibrary.value = next
                readBadges(next.tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableLoadFailed.value = true
            } finally {
                if (kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isCancelled != true) {
                    mutableLoading.value = false
                }
            }
        }
    }

    fun acknowledgeLoadFailure() {
        mutableLoadFailed.value = false
    }

    private fun readBadges(tracks: List<LocalLibraryTrack>, changedReferences: Set<String>? = null) {
        badgeJob?.cancel()
        badgeJob = viewModelScope.launch(Dispatchers.IO) {
            val next = if (changedReferences == null) mutableMapOf() else mutableBadges.value.toMutableMap()
            var publishAt = 16
            tracks.forEachIndexed { index, track ->
                ensureActive()
                val key = LocalMediaIndexDbStore.mediaKey(track.song.type, track.song.id)
                if (changedReferences == null || key in changedReferences || track.song.id !in next) {
                    val profile = metadata.read(track)
                    val hasLyrics = profile.readable && runCatching { lyrics.loadLyrics(track.song).hasLyrics }.getOrDefault(false)
                    ensureActive()
                    next[track.song.id] = LocalTrackBadges(profile.grade, hasLyrics, profile.readable)
                }
                if (index + 1 == publishAt) {
                    mutableBadges.value = next.toMap()
                    publishAt *= 2
                }
            }
            ensureActive()
            mutableBadges.value = next.toMap()
        }
    }
}
