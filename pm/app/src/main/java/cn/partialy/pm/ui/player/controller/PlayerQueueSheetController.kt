package cn.partialy.pm.ui.player.controller

import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.toSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import kotlinx.coroutines.launch

/**
 * 播放页底部播放队列面板控制器：管理展开/收起、常规/一起听队列同步、队列内搜索与定位。
 */
internal class PlayerQueueSheetController(
    private val activity: ComponentActivity,
    private val binding: ActivityPlayerBinding,
    private val musicController: MusicController,
    private val listenTogetherManager: ListenTogetherManager,
) {
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<FrameLayout>
    private lateinit var adapter: PlayerQueueAdapter
    private var searchMotion: PmSearchExpandController? = null
    private var searchOpen: Boolean = false
    private var allPlaylistSongs: List<SongInfo> = emptyList()

    fun setup() {
        setupBottomSheet()
        adapter = PlayerQueueAdapter(
            songs = emptyList(),
            currentPlayingKey = musicController.currentSong.value?.let(::songIdentityKey),
            onItemClick = { song ->
                activity.lifecycleScope.launch {
                    val state = listenTogetherManager.state.value
                    val queueItemId = findListenTogetherQueueItemId(song)
                    if (state.enabled && queueItemId != null) {
                        listenTogetherManager.requestPlayQueueItem(queueItemId)
                    } else {
                        listenTogetherManager.requestPlaySong(song)
                    }
                    bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
                }
            },
            onRemoveClick = { song ->
                val state = listenTogetherManager.state.value
                if (state.enabled) {
                    findListenTogetherQueueItemId(song)?.let {
                        listenTogetherManager.requestRemoveQueueItem(it)
                    }
                } else {
                    musicController.removeFromPlayList(song)
                }
            },
        )
        binding.playlistBottomSheet.playlistRecyclerView.apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = this@PlayerQueueSheetController.adapter
        }
        activity.lifecycleScope.launch {
            musicController.playList.collect {
                refreshQueue()
            }
        }
    }

    fun open() {
        refreshQueue()
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
        scrollToNowPlaying()
    }

    fun refreshQueue() {
        val state = listenTogetherManager.state.value
        val songs = if (state.enabled) {
            state.queue.items.mapNotNull { it.song.toSongInfo() }
        } else {
            musicController.playList.value
        }
        updatePlaylist(songs)
    }

    fun setCurrentPlayingSong(song: SongInfo?) {
        if (::adapter.isInitialized) {
            adapter.setCurrentPlayingSong(song)
        }
    }

    fun handleBackPressed(): Boolean {
        if (!::bottomSheetBehavior.isInitialized) return false
        if (bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN) {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
            return true
        }
        return false
    }

    fun release() {
        searchMotion?.dispose()
        searchMotion = null
        hideSoftKeyboard()
    }

    private fun updatePlaylist(songs: List<SongInfo>) {
        allPlaylistSongs = songs
        if (!::adapter.isInitialized) return
        val keyword = binding.playlistBottomSheet.searchInput.text?.toString().orEmpty().trim()
        val displaySongs = if (keyword.isNotEmpty()) {
            songs.filter {
                it.name.contains(keyword, ignoreCase = true) ||
                    it.artist.contains(keyword, ignoreCase = true)
            }
        } else {
            songs
        }
        adapter.updateSongs(displaySongs)
        activity.findViewById<TextView>(R.id.playingQueueTitle)?.text =
            if (listenTogetherManager.state.value.enabled) {
                activity.getString(R.string.listen_together_queue_title, songs.size)
            } else {
                activity.getString(R.string.player_queue_title, songs.size)
            }
        val togetherEnabled = listenTogetherManager.state.value.enabled
        binding.playlistBottomSheet.clearPlayList.isEnabled = !togetherEnabled
        binding.playlistBottomSheet.clearPlayList.alpha = if (togetherEnabled) 0.36f else 1f
        if (songs.isEmpty()) {
            binding.playlistBottomSheet.playlistEmptyText.stateKind = if (keyword.isNotEmpty()) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
            binding.playlistBottomSheet.playlistEmptyText.visibility = View.VISIBLE
            binding.playlistBottomSheet.playlistRecyclerView.visibility = View.GONE
        } else {
            binding.playlistBottomSheet.playlistEmptyText.visibility = View.GONE
            binding.playlistBottomSheet.playlistRecyclerView.visibility = View.VISIBLE
        }
    }

    private fun findListenTogetherQueueItemId(song: SongInfo): String? =
        listenTogetherManager.state.value.queue.items.firstOrNull { item ->
            val queueSong = item.song.toSongInfo()
            queueSong != null && queueSong.type == song.type && queueSong.id == song.id
        }?.queueItemId

    private fun scrollToNowPlaying() {
        val rv = binding.playlistBottomSheet.playlistRecyclerView
        val state = listenTogetherManager.state.value
        val songs = if (state.enabled) {
            state.queue.items.mapNotNull { it.song.toSongInfo() }
        } else {
            musicController.playList.value
        }
        if (songs.isEmpty()) return
        val currentKey = musicController.currentSong.value?.let(::songIdentityKey) ?: return
        val idx = songs.indexOfFirst { songIdentityKey(it) == currentKey }
        if (idx < 0) return

        rv.post {
            (rv.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(idx, rv.height / 3)
                ?: rv.scrollToPosition(idx)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun setupBottomSheet() {
        val bottomSheet = binding.standardBottomSheet
        val screenHeight = activity.resources.displayMetrics.heightPixels
        val sheetHeight = (screenHeight * 0.7f).toInt()
        (bottomSheet.layoutParams as CoordinatorLayout.LayoutParams).height = sheetHeight

        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
        bottomSheetBehavior.maxHeight = sheetHeight
        bottomSheetBehavior.apply {
            isFitToContents = true
            isHideable = true
            state = BottomSheetBehavior.STATE_HIDDEN
            peekHeight = (screenHeight * 0.4).toInt()
        }

        val title = activity.findViewById<TextView>(R.id.playingQueueTitle)
        title?.text = activity.getString(R.string.player_queue_title, musicController.playList.value.size)

        binding.playlistBottomSheet.clearPlayList.setOnClickListener {
            if (listenTogetherManager.state.value.enabled) {
                PmMessage.warning(activity, R.string.listen_together_clear_queue_unsupported)
            } else {
                musicController.clearPlayList()
                bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
            }
        }

        binding.dimOverlay.setOnClickListener {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }

        binding.playlistBottomSheet.root.setOnClickListener { }

        setupPlaylistSearch()

        bottomSheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                when (newState) {
                    BottomSheetBehavior.STATE_HIDDEN -> {
                        if (searchOpen) hidePlaylistSearch(animate = false)
                        binding.dimOverlay.animate()
                            .alpha(0f)
                            .setDuration(200)
                            .withEndAction { binding.dimOverlay.visibility = View.GONE }
                    }
                    else -> {
                        if (binding.dimOverlay.visibility == View.GONE) {
                            binding.dimOverlay.alpha = 0f
                            binding.dimOverlay.visibility = View.VISIBLE
                            binding.dimOverlay.animate().alpha(1f).setDuration(200)
                        }
                    }
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                if (slideOffset >= 0) {
                    binding.dimOverlay.visibility = View.VISIBLE
                    binding.dimOverlay.alpha = slideOffset
                } else {
                    binding.dimOverlay.visibility = View.GONE
                }
            }
        })
    }

    private fun setupPlaylistSearch() {
        val searchButton = binding.playlistBottomSheet.searchPlaylistButton
        val searchBar = binding.playlistBottomSheet.searchBarLayout
        val searchInput = binding.playlistBottomSheet.searchInput
        val clearButton = binding.playlistBottomSheet.searchClearButton
        val cancelText = binding.playlistBottomSheet.searchCancelText
        searchMotion = PmSearchExpandController(searchBar)
        updateSearchButtonTint(active = false)

        searchButton.setOnClickListener {
            if (!searchOpen) {
                setPlaylistSearchOpen(open = true, animate = true)
            } else {
                hidePlaylistSearch(animate = true)
            }
        }

        clearButton.setOnClickListener {
            searchInput.text?.clear()
            searchInput.requestFocus()
        }

        cancelText.setOnClickListener {
            hidePlaylistSearch(animate = true)
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString().orEmpty()
                clearButton.isVisible = query.isNotEmpty()
                applyPlaylistSearchFilter(query)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            searchInput.clearFocus()
            hideSoftKeyboard()
            true
        }
    }

    private fun setPlaylistSearchOpen(open: Boolean, animate: Boolean) {
        searchOpen = open
        updateSearchButtonTint(active = open)
        searchMotion?.show(open, animate = animate)
        if (open) {
            val searchInput = binding.playlistBottomSheet.searchInput
            searchInput.post {
                if (!searchOpen) return@post
                searchInput.requestFocus()
                showSoftKeyboard(searchInput)
            }
        }
    }

    private fun hidePlaylistSearch(animate: Boolean = false) {
        searchOpen = false
        updateSearchButtonTint(active = false)
        searchMotion?.show(false, animate = animate)
        binding.playlistBottomSheet.searchInput.text?.clear()
        binding.playlistBottomSheet.searchInput.clearFocus()
        binding.playlistBottomSheet.searchClearButton.isVisible = false
        hideSoftKeyboard()
        applyPlaylistSearchFilter("")
    }

    private fun updateSearchButtonTint(active: Boolean) {
        val tintColor = ContextCompat.getColor(
            activity,
            if (active) R.color.search_brand else R.color.search_text_secondary,
        )
        binding.playlistBottomSheet.searchPlaylistButton.isSelected = active
        binding.playlistBottomSheet.searchPlaylistButton.imageTintList = ColorStateList.valueOf(tintColor)
    }

    private fun applyPlaylistSearchFilter(keyword: String) {
        if (!::adapter.isInitialized) return
        val trimmed = keyword.trim()
        val filtered = if (trimmed.isEmpty()) {
            allPlaylistSongs
        } else {
            allPlaylistSongs.filter { song ->
                song.name.contains(trimmed, ignoreCase = true) ||
                    song.artist.contains(trimmed, ignoreCase = true)
            }
        }
        adapter.updateSongs(filtered)
    }

    private fun showSoftKeyboard(view: View) {
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.showSoftInput(view, 0)
    }

    private fun hideSoftKeyboard() {
        activity.currentFocus?.let { view ->
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }
}
