package cn.partialy.pm.ui.search

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.LayoutPlaylistSongSearchContentBinding
import cn.partialy.pm.databinding.PlaylistDetailStickyPlayAllBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailSongSnapshot
import cn.partialy.pm.ui.playlistdetail.filterPlaylistSongRows
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 栈内搜索和覆盖层使用相同的候选数据、查询和结果绑定。 */
internal class PlaylistSongSearchResults(
    private val binding: LayoutPlaylistSongSearchContentBinding,
    private val activity: BaseActivity,
    lifecycleOwner: LifecycleOwner,
    private val currentSource: () -> PlaylistSongSearchSource?,
    initialQuery: String = "",
    onClose: () -> Unit,
) {
    private val queryState = MutableStateFlow(initialQuery.trim())
    private val query: String get() = queryState.value

    private var renderedQuery = ""
    private var renderedSnapshot: PlaylistDetailSongSnapshot? = null
    private var renderedLikes: List<SongInfo>? = null

    private val adapter = PlaylistDetailContentAdapter(
        onSongClick = { currentSource()?.onSongClick?.invoke(it) },
        isSongLiked = { activity.loveManager.isSongInLoveList(it) },
        onLoveClick = { currentSource()?.onLoveClick?.invoke(it) },
        onMoreClick = { currentSource()?.onMoreClick?.invoke(it) },
    ).apply {
        stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT
    }

    init {
        lifecycleOwner.observeSongListPlaybackState(activity.musicController, adapter)
        binding.searchResultsRecyclerView.apply {
            applyAppearanceFromPrefs()
            layoutManager = LinearLayoutManager(activity)
            adapter = this@PlaylistSongSearchResults.adapter
            itemAnimator = null
        }
        binding.playAllBar.configureSongSearchPlayAll {
            if (adapter.visibleSongCount > 0 && renderedQuery == query) currentSource()?.onPlayAll?.invoke()
        }
        binding.searchBackButton.setOnClickListener { onClose() }
        binding.clearSearchButton.setOnClickListener {
            binding.searchInput.text?.clear()
            binding.searchInput.requestFocus()
        }
        binding.searchInput.apply {
            isSaveEnabled = false
            if (initialQuery.isNotEmpty()) {
                setText(initialQuery)
                setSelection(initialQuery.length)
                binding.clearSearchButton.isVisible = true
            }
            doAfterTextChanged { editable ->
                binding.clearSearchButton.isVisible = !editable.isNullOrEmpty()
                queryState.value = editable?.toString()?.trim().orEmpty()
                if (query.isEmpty()) clearResults()
            }
            setOnEditorActionListener { view, actionId, _ ->
                if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
                PmImeActions.hide(view, clearFocus = true)
                true
            }
        }
    }

    suspend fun collect(activeSource: PlaylistSongSearchSource): Unit = coroutineScope {
        launch {
            combine(queryState, activeSource.adapter.searchSongs, ::Pair).collectLatest { (query, snapshot) ->
                if (query.isEmpty() || (renderedQuery == query && renderedSnapshot === snapshot)) {
                    return@collectLatest
                }
                if (renderedQuery != query) delay(SEARCH_DEBOUNCE_MS)
                val rows = withContext(Dispatchers.Default) { filterPlaylistSongRows(snapshot.songs, query) }
                if (query != this@PlaylistSongSearchResults.query || currentSource() !== activeSource ||
                    activeSource.adapter.searchSongs.value !== snapshot
                ) {
                    return@collectLatest
                }
                renderedQuery = query
                renderedSnapshot = snapshot
                adapter.setSearchResults(query, rows, snapshot.loading)
                if (!snapshot.loading) {
                    val allow = RecyclerView.Adapter.StateRestorationPolicy.ALLOW
                    if (adapter.stateRestorationPolicy != allow) adapter.stateRestorationPolicy = allow
                }
                binding.searchResultsRecyclerView.isVisible = true
                binding.playAllBar.root.isVisible = !snapshot.loading
                binding.playAllBar.trackCountTextViewSticky.text = activity.getString(
                    R.string.playlist_track_count_compact,
                    rows.size,
                )
            }
        }
        activity.loveManager.loveListFlow.collect { likes ->
            if (renderedLikes !== likes && adapter.visibleSongCount > 0) {
                adapter.notifyItemRangeChanged(0, adapter.visibleSongCount)
            }
            renderedLikes = likes
        }
    }

    fun clear() {
        if (binding.searchInput.text.isNullOrEmpty()) {
            clearResults()
        } else {
            binding.searchInput.text?.clear()
        }
    }

    private fun clearResults() {
        binding.playAllBar.root.isVisible = false
        binding.searchResultsRecyclerView.isVisible = false
        if (renderedSnapshot != null) {
            renderedQuery = ""
            renderedSnapshot = null
            adapter.setSearchResults("", emptyList(), loading = false)
        }
    }

    fun detach() {
        binding.searchResultsRecyclerView.adapter = null
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 80L
    }
}

internal fun PlaylistDetailStickyPlayAllBinding.configureSongSearchPlayAll(onPlayAll: () -> Unit) {
    sortPlaylistButton.isVisible = false
    batchPlaylistButton.isVisible = false
    stickyPlayAllRow.setBackgroundColor(Color.TRANSPARENT)
    stickyPlayAllRow.setOnClickListener { }
    btnPlayAllSticky.setOnClickListener { onPlayAll() }
    ImageViewCompat.setImageTintList(
        btnPlayAllSticky,
        ColorStateList.valueOf(ContextCompat.getColor(root.context, R.color.primary)),
    )
}
