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

internal data class ArtistSearchState(
    val source: SongType? = null,
    val keyword: String = "",
    val page: ArtistSection<ArtistSummary> = ArtistSection(),
) {
    val direct: ArtistSummary? get() = page.items.firstOrNull { normalizeArtistName(it.ref.name) == normalizeArtistName(keyword) }
}

@HiltViewModel
internal class ArtistSearchViewModel @Inject constructor(private val repository: ArtistRepository) : ViewModel() {
    private val mutable = MutableStateFlow(ArtistSearchState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var generation = 0L
    fun start(source: SongType?, keyword: String) {
        val normalized = keyword.trim()
        if (mutable.value.source == source && mutable.value.keyword == normalized) return
        job?.cancel()
        generation++
        mutable.value = ArtistSearchState(source, normalized)
        if (source != null && repository.available(source) && normalized.isNotBlank()) load(true)
    }
    fun next() = load(false)
    fun retry() = load(!mutable.value.page.initialized)
    private fun load(reset: Boolean) {
        val current = mutable.value
        val source = current.source ?: return
        if (current.keyword.isBlank() || !repository.available(source) || current.page.loading) return
        if (!reset && current.page.nextKey == null) return
        val token = generation
        mutable.value = current.copy(page = current.page.copy(loading = true, error = null))
        job = viewModelScope.launch {
            try {
                val result = repository.search(source, current.keyword, if (reset) null else current.page.nextKey)
                if (token == generation) mutable.value = current.copy(page = merge(current.page, result, reset) { it.ref.key })
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) {
                if (token == generation) mutable.value = current.copy(page = current.page.copy(loading = false, error = e))
            }
        }
    }
}
