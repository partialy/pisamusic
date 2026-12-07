package cn.partialy.pm.ui.dialog

import android.content.Context
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetPlaylistBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.toSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.controller.PlayerQueueAdapter
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 迷你播放器通用的播放队列 BottomSheet，复用播放页队列列表布局与交互。
 */
internal object PlayerQueueBottomSheet {

    fun show(
        activity: ComponentActivity,
        musicController: MusicController,
        listenTogetherManager: ListenTogetherManager,
    ): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetPlaylistBinding.inflate(dialog.layoutInflater)
        binding.root.setBackgroundResource(R.drawable.bg_bottom_sheet)
        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        PmMessage.register(dialog)

        var searchOpen = false
        var allSongs: List<SongInfo> = emptyList()
        val searchMotion = PmSearchExpandController(binding.searchBarLayout)

        fun hideKeyboard() {
            val focus = dialog.currentFocus ?: binding.searchInput
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(focus.windowToken, 0)
        }

        fun findListenTogetherQueueItemId(song: SongInfo): String? =
            listenTogetherManager.state.value.queue.items.firstOrNull { item ->
                val queueSong = item.song.toSongInfo()
                queueSong != null && queueSong.type == song.type && queueSong.id == song.id
            }?.queueItemId

        val adapter = PlayerQueueAdapter(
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
                    dialog.dismiss()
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

        binding.playlistRecyclerView.layoutManager = LinearLayoutManager(activity)
        binding.playlistRecyclerView.adapter = adapter

        fun applyFilterAndEmptyState(songs: List<SongInfo>) {
            allSongs = songs
            val keyword = binding.searchInput.text?.toString().orEmpty().trim()
            val displaySongs = if (keyword.isNotEmpty()) {
                songs.filter {
                    it.name.contains(keyword, ignoreCase = true) ||
                        it.artist.contains(keyword, ignoreCase = true)
                }
            } else {
                songs
            }
            adapter.updateSongs(displaySongs)

            val togetherEnabled = listenTogetherManager.state.value.enabled
            binding.playingQueueTitle.text = if (togetherEnabled) {
                activity.getString(R.string.listen_together_queue_title, songs.size)
            } else {
                activity.getString(R.string.player_queue_title, songs.size)
            }
            binding.clearPlayList.isEnabled = !togetherEnabled
            binding.clearPlayList.alpha = if (togetherEnabled) 0.36f else 1f

            if (displaySongs.isEmpty()) {
                binding.playlistEmptyText.stateKind =
                    if (keyword.isNotEmpty()) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
                binding.playlistEmptyText.visibility = View.VISIBLE
                binding.playlistRecyclerView.visibility = View.GONE
            } else {
                binding.playlistEmptyText.visibility = View.GONE
                binding.playlistRecyclerView.visibility = View.VISIBLE
            }
        }

        fun refreshQueue() {
            val state = listenTogetherManager.state.value
            val songs = if (state.enabled) {
                state.queue.items.mapNotNull { it.song.toSongInfo() }
            } else {
                musicController.playList.value
            }
            applyFilterAndEmptyState(songs)
        }

        fun scrollToNowPlaying() {
            val songs = allSongs
            if (songs.isEmpty()) return
            val currentKey = musicController.currentSong.value?.let(::songIdentityKey) ?: return
            val idx = songs.indexOfFirst { songIdentityKey(it) == currentKey }
            if (idx < 0) return
            val rv = binding.playlistRecyclerView
            rv.post {
                (rv.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(idx, rv.height / 3)
                    ?: rv.scrollToPosition(idx)
            }
        }

        fun updateSearchButtonTint(active: Boolean) {
            val tintColor = ContextCompat.getColor(
                activity,
                if (active) R.color.search_brand else R.color.search_text_secondary,
            )
            binding.searchPlaylistButton.isSelected = active
            binding.searchPlaylistButton.imageTintList = ColorStateList.valueOf(tintColor)
        }

        fun setSearchOpen(open: Boolean, animate: Boolean) {
            searchOpen = open
            updateSearchButtonTint(open)
            searchMotion.show(open, animate = animate)
            if (open) {
                binding.searchInput.post {
                    if (!searchOpen) return@post
                    binding.searchInput.requestFocus()
                    (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                        ?.showSoftInput(binding.searchInput, 0)
                }
            } else {
                binding.searchInput.text?.clear()
                binding.searchInput.clearFocus()
                binding.searchClearButton.isVisible = false
                hideKeyboard()
                applyFilterAndEmptyState(allSongs)
            }
        }

        updateSearchButtonTint(false)
        binding.searchPlaylistButton.setOnClickListener {
            setSearchOpen(!searchOpen, animate = true)
        }
        binding.searchClearButton.setOnClickListener {
            binding.searchInput.text?.clear()
            binding.searchInput.requestFocus()
        }
        binding.searchCancelText.setOnClickListener {
            setSearchOpen(false, animate = true)
        }
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                binding.searchClearButton.isVisible = !s.isNullOrEmpty()
                applyFilterAndEmptyState(allSongs)
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            binding.searchInput.clearFocus()
            hideKeyboard()
            true
        }

        binding.clearPlayList.setOnClickListener {
            if (listenTogetherManager.state.value.enabled) {
                PmMessage.warning(activity, R.string.listen_together_clear_queue_unsupported, dialog = dialog)
            } else {
                musicController.clearPlayList()
                dialog.dismiss()
            }
        }

        refreshQueue()

        val collectJob: Job = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    musicController.playList.collect { refreshQueue() }
                }
                launch {
                    listenTogetherManager.state.collect { refreshQueue() }
                }
                launch {
                    musicController.currentSong.collect { song ->
                        adapter.setCurrentPlayingSong(song)
                    }
                }
            }
        }

        val lifecycleObserver = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                if (dialog.isShowing) dialog.dismiss()
            }
        }
        activity.lifecycle.addObserver(lifecycleObserver)

        dialog.setOnShowListener {
            val sheet = dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            val sheetHeight = (activity.resources.displayMetrics.heightPixels * 0.7f).toInt()
            sheet?.let {
                it.layoutParams = (it.layoutParams ?: ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    sheetHeight,
                )).apply { height = sheetHeight }
                BottomSheetBehavior.from(it).apply {
                    skipCollapsed = true
                    maxHeight = sheetHeight
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
            scrollToNowPlaying()
        }

        dialog.setOnDismissListener {
            collectJob.cancel()
            activity.lifecycle.removeObserver(lifecycleObserver)
            searchMotion.dispose()
            hideKeyboard()
        }

        dialog.show()
        return dialog
    }
}
