package cn.partialy.pm.ui.artist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.*
import cn.partialy.pm.network.artist.ArtistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class ArtistAlbumState(
    val album: ArtistAlbum? = null,
    val detail: ArtistAlbumDetail? = null,
    val songs: ArtistSection<SongInfo> = ArtistSection(),
    val detailError: Throwable? = null,
)

@HiltViewModel
internal class ArtistAlbumDetailViewModel @Inject constructor(private val repository: ArtistRepository) : ViewModel() {
    private val mutable = MutableStateFlow(ArtistAlbumState())
    val state = mutable.asStateFlow()
    private var detailJob: Job? = null
    private var songsJob: Job? = null
    private var generation = 0L

    fun start(album: ArtistAlbum) {
        if (mutable.value.album != null) return
        mutable.value = ArtistAlbumState(album)
        refresh()
    }

    fun refresh() {
        val album = mutable.value.album ?: return
        val token = ++generation
        detailJob?.cancel(); songsJob?.cancel()
        detailJob = viewModelScope.launch {
            try {
                val detail = repository.albumDetail(album.key, album)
                if (token == generation) mutable.value = mutable.value.copy(detail = detail, album = detail.album, detailError = null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (token == generation) mutable.value = mutable.value.copy(detailError = error) }
        }
        load(reset = true, fresh = true)
    }

    fun next() { load(reset = false) }

    private fun load(reset: Boolean, fresh: Boolean = false) {
        val key = mutable.value.album?.key ?: return
        val old = mutable.value.songs
        if (!reset && (old.loading || !old.initialized || old.nextKey == null)) return
        val token = generation
        mutable.value = mutable.value.copy(songs = old.copy(loading = true, error = null))
        songsJob = viewModelScope.launch {
            try {
                val page = repository.albumTracks(key, if (reset) null else old.nextKey, fresh = fresh)
                if (token == generation) mutable.value = mutable.value.copy(songs = merge(old, page, reset) { it.type to it.id })
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (token == generation) mutable.value = mutable.value.copy(songs = old.copy(loading = false, error = error)) }
        }
    }
}
