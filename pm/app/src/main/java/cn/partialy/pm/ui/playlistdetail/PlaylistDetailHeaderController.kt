package cn.partialy.pm.ui.playlistdetail

import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.getSystemService
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPlaylistDetailHeaderBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.widget.PmSearchExpandController
import coil.load
import coil.request.Disposable

sealed interface PlaylistHeaderArtwork {
    data class Remote(
        val url: String,
        @androidx.annotation.DrawableRes val fallbackRes: Int = R.drawable.default_music_cover,
        val source: SongType? = null,
    ) : PlaylistHeaderArtwork
    data class DrawableRes(@androidx.annotation.DrawableRes val resId: Int) : PlaylistHeaderArtwork
    data class LocalPlaylist(val value: String) : PlaylistHeaderArtwork
}

data class PlaylistDetailHeaderState(
    val title: String = "",
    val description: String = "",
    val artwork: PlaylistHeaderArtwork = PlaylistHeaderArtwork.DrawableRes(R.drawable.default_music_cover),
    val trackCountText: String = "",
    val searchExpanded: Boolean = false,
    val searchQuery: String = "",
    val searchEnabled: Boolean = true,
    val collectionVisible: Boolean = false,
    val collectionEnabled: Boolean = false,
    val collected: Boolean = false,
)

internal data class PlaylistDetailHeaderActions(
    val onPlayAll: () -> Unit = {},
    val onToggleCollect: () -> Unit = {},
    val onSearchQueryChanged: (String) -> Unit = {},
    val onSearchCancelled: () -> Unit = {},
)

class PlaylistDetailHeaderController(
    private val binding: ItemPlaylistDetailHeaderBinding,
) {
    var state: PlaylistDetailHeaderState = PlaylistDetailHeaderState()
        private set

    internal var onStateChanged: ((PlaylistDetailHeaderState) -> Unit)? = null

    private var actions = PlaylistDetailHeaderActions()
    private val searchMotion = PmSearchExpandController(binding.playlistSearchBarLayout)
    private var initialized = false
    private var requestSearchFocusOnNextRender = false
    private var searchWatcher: TextWatcher? = null
    private var renderingSearchQuery = false
    private var disposed = false
    private var boundArtwork: PlaylistHeaderArtwork? = null
    private var artworkRequest: Disposable? = null
    private var artworkGeneration = 0

    init {
        binding.headerPlayAllButton.setOnClickListener { actions.onPlayAll() }
        binding.headerCollectButton.setOnClickListener {
            if (state.collectionEnabled) actions.onToggleCollect()
        }
        binding.playlistSearchCancelText.setOnClickListener { actions.onSearchCancelled() }
        binding.playlistSearchClearButton.setOnClickListener {
            binding.playlistSearchInput.text?.clear()
            binding.playlistSearchInput.requestFocus()
        }
        searchWatcher = binding.playlistSearchInput.doAfterTextChanged {
            val text = it?.toString().orEmpty()
            binding.playlistSearchClearButton.isVisible = text.isNotEmpty()
            if (!renderingSearchQuery) actions.onSearchQueryChanged(text)
        }
        binding.playlistSearchInput.setOnEditorActionListener { view, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            view.clearFocus()
            view.context.getSystemService<InputMethodManager>()
                ?.hideSoftInputFromWindow(view.windowToken, 0)
            true
        }
        render()
        initialized = true
    }

    fun updateHeader(
        title: String? = null,
        description: String? = null,
        artwork: PlaylistHeaderArtwork? = null,
        trackCountText: String? = null,
    ) {
        state = state.copy(
            title = title ?: state.title,
            description = description ?: state.description,
            artwork = artwork ?: state.artwork,
            trackCountText = trackCountText ?: state.trackCountText,
        )
        notifyStateChanged()
    }

    fun updateCollectionState(visible: Boolean, enabled: Boolean, collected: Boolean) {
        state = state.copy(
            collectionVisible = visible,
            collectionEnabled = enabled,
            collected = collected,
        )
        notifyStateChanged()
    }

    fun setSearchState(expanded: Boolean, query: String, requestFocus: Boolean = false) {
        state = state.copy(searchExpanded = expanded, searchQuery = query)
        requestSearchFocusOnNextRender = requestFocus
        notifyStateChanged()
    }

    internal fun rememberSearchQuery(query: String) {
        state = state.copy(searchQuery = query)
    }

    fun setSearchEnabled(enabled: Boolean) {
        if (state.searchEnabled == enabled) return
        state = state.copy(
            searchEnabled = enabled,
            searchExpanded = state.searchExpanded && enabled,
            searchQuery = if (enabled) state.searchQuery else "",
        )
        notifyStateChanged()
    }

    internal fun setActions(actions: PlaylistDetailHeaderActions) {
        this.actions = actions
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        searchMotion.dispose()
        artworkGeneration++
        artworkRequest?.dispose()
        artworkRequest = null
        searchWatcher?.let(binding.playlistSearchInput::removeTextChangedListener)
        searchWatcher = null
        binding.playlistSearchInput.setOnEditorActionListener(null)
        binding.headerPlayAllButton.setOnClickListener(null)
        binding.headerCollectButton.setOnClickListener(null)
        binding.playlistSearchClearButton.setOnClickListener(null)
        binding.playlistSearchCancelText.setOnClickListener(null)
        actions = PlaylistDetailHeaderActions()
        onStateChanged = null
    }

    private fun notifyStateChanged() {
        render()
        onStateChanged?.invoke(state)
    }

    private fun render() {
        if (disposed) return

        binding.playlistTitleTextView.text = state.title
        binding.playlistDescTextView.text = state.description
        binding.playlistDescTextView.isVisible = state.description.isNotBlank()

        binding.headerCollectButton.isVisible = state.collectionVisible
        binding.headerCollectButton.isEnabled = state.collectionEnabled
        binding.headerCollectButton.alpha = if (state.collectionEnabled) 1f else 0.62f
        binding.headerCollectButton.text = binding.root.context.getString(
            if (state.collected) R.string.playlist_detail_collected else R.string.collect_playlist,
        )
        binding.headerCollectButton.setIconResource(
            if (state.collected) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24,
        )
        binding.headerCollectButton.setIconTintResource(
            if (state.collected) R.color.red else R.color.home_tab_selected,
        )

        bindArtwork(state.artwork)
        renderSearch()
    }

    private fun renderSearch() {
        if (binding.playlistSearchInput.text.toString() != state.searchQuery) {
            renderingSearchQuery = true
            try {
                binding.playlistSearchInput.setText(state.searchQuery)
                binding.playlistSearchInput.setSelection(state.searchQuery.length)
            } finally {
                renderingSearchQuery = false
            }
        }
        binding.playlistSearchClearButton.isVisible = state.searchQuery.isNotEmpty()
        searchMotion.show(state.searchEnabled && state.searchExpanded, animate = initialized)

        val requestFocus = requestSearchFocusOnNextRender
        requestSearchFocusOnNextRender = false
        if (state.searchExpanded && requestFocus) {
            binding.playlistSearchInput.post {
                if (disposed || !state.searchExpanded) return@post
                binding.playlistSearchInput.requestFocus()
                binding.playlistSearchInput.context.getSystemService<InputMethodManager>()
                    ?.showSoftInput(binding.playlistSearchInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun bindArtwork(artwork: PlaylistHeaderArtwork) {
        if (boundArtwork == artwork) return
        boundArtwork = artwork
        val generation = ++artworkGeneration
        artworkRequest?.dispose()
        if (artwork is PlaylistHeaderArtwork.Remote) {
            val candidates = toHeroCoverCandidates(artwork.source, artwork.url)
            loadRemoteArtwork(candidates, 0, artwork.fallbackRes, generation)
            return
        }
        val source = when (artwork) {
            is PlaylistHeaderArtwork.Remote -> null
            is PlaylistHeaderArtwork.DrawableRes -> artwork.resId
            is PlaylistHeaderArtwork.LocalPlaylist -> localArtworkSource(artwork.value)
        }
        val fallbackRes = (artwork as? PlaylistHeaderArtwork.Remote)?.fallbackRes
            ?: R.drawable.default_music_cover
        artworkRequest = binding.heroCoverImageView.load(source) {
            crossfade(true)
            placeholder(fallbackRes)
            error(fallbackRes)
        }
    }

    private fun loadRemoteArtwork(candidates: List<String>, index: Int, fallbackRes: Int, generation: Int) {
        if (disposed || generation != artworkGeneration) return
        artworkRequest = binding.heroCoverImageView.load(candidates.getOrNull(index)) {
            crossfade(true)
            placeholder(fallbackRes)
            error(fallbackRes)
            fallback(fallbackRes)
            listener(onError = { _, _ ->
                if (index + 1 < candidates.size) {
                    // 等旧请求完成错误分发后再绑定，避免旧请求覆盖新候选。
                    binding.heroCoverImageView.post {
                        loadRemoteArtwork(candidates, index + 1, fallbackRes, generation)
                    }
                }
            })
        }
    }

    private fun localArtworkSource(value: String): Any {
        MinePlaylistCoverResolver.localFileForCover(value)?.let { return it }
        MinePlaylistCoverResolver.localTemplateRes(value)?.let { return it }
        if (value.startsWith("http://") || value.startsWith("https://")) return value
        return MinePlaylistCoverResolver.defaultLocalCoverRes()
    }
}
