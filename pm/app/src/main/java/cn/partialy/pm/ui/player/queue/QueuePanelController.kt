package cn.partialy.pm.ui.player.queue

import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.LayoutInflater
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.databinding.LayoutQueuePanelPageBinding
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetPlaylistBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.toSongInfo
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueHistorySummary
import cn.partialy.pm.player.queue.QueueMoveResult
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.controller.PlayerQueueAdapter
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.SettingsPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Shared by the embedded player sheet and the modal mini-player sheet. */
internal class QueuePanelController(
    private val activity: ComponentActivity,
    private val binding: BottomSheetPlaylistBinding,
    private val music: MusicController,
    private val together: ListenTogetherManager,
    private val loveManager: LoveManager,
    private val dialog: Dialog? = null,
    private val close: () -> Unit,
    private val onDragging: (Boolean) -> Unit,
) {
    private var opened = false
    private var disposed = false
    private var tab = 0
    private var searchOpen = false
    private var sorting = false
    private var nextCollapsed = false
    private var restoring = false
    private var history: List<QueueHistorySummary> = emptyList()
    private var historyLoaded = false
    private var historyFailed = false
    private var collectJob: Job? = null
    private var historyJob: Job? = null
    private var detail: Dialog? = null
    private val keyword get() = binding.searchInput.text?.toString().orEmpty().trim()
    private val roomActive get() = together.state.value.enabled

    private val mainAdapter = PlayerQueueAdapter(emptyList(), null, ::playSong, ::removeSong, onLoveClick = ::toggleFavorite)
    private val nextAdapter = PlayerQueueAdapter(emptyList(), null,
        { song -> if (!roomActive) { music.removePlayNextItem(songIdentityKey(song)); playSong(song) } },
        { song -> if (!roomActive) music.removePlayNextItem(songIdentityKey(song)) },
        onLoveClick = ::toggleFavorite)
    private val nextHeader = QueueSectionHeaderAdapter(
        onToggle = { if (!sorting) { nextCollapsed = !nextCollapsed; renderQueue() } },
        onAction = { if (!roomActive && !sorting) music.clearPlayNextQueue() },
    )
    private val mainHeader = QueueSectionHeaderAdapter()
    private val queueAdapter = ConcatAdapter(nextHeader, nextAdapter, mainHeader, mainAdapter)
    private val historyAdapter = QueueHistoryAdapter(::showDetail, { restore(it) }, ::deleteHistory)
    private val queuePage = LayoutQueuePanelPageBinding.inflate(LayoutInflater.from(binding.root.context))
    private val historyPage = LayoutQueuePanelPageBinding.inflate(LayoutInflater.from(binding.root.context))
    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            switchTab(position)
        }

        override fun onPageScrollStateChanged(state: Int) {
            if (opened && !disposed && !drag.dragging) {
                onDragging(state != ViewPager2.SCROLL_STATE_IDLE)
            }
        }
    }
    private val searchMotion = PmSearchExpandController(binding.searchBarLayout)
    private fun queueTitle(): String {
        val state = together.state.value
        val count = if (state.enabled) state.queue.items.count { it.song.toSongInfo() != null }
            else music.playList.value.size
        return activity.getString(R.string.queue_panel_count, count)
    }
    private fun renderSegments() {
        binding.queueTabs.submitItems(listOf(
            PmSegmentItem("0", queueTitle()),
            PmSegmentItem("1", activity.getString(R.string.queue_history_tab)),
        ), tab.toString())
    }
    private val drag = QueueDragController(queuePage.playlistRecyclerView, music, mainAdapter, nextAdapter,
        canSort = { opened && sorting && tab == 0 && !roomActive && keyword.isEmpty() },
        onDragging = onDragging,
        onFinished = { result ->
            if (opened && !disposed) {
                when (result) {
                    QueueMoveResult.Busy -> PmMessage.warning(activity, R.string.queue_sort_busy, dialog = dialog)
                    QueueMoveResult.Stale, QueueMoveResult.Invalid, QueueMoveResult.RoomActive ->
                        PmMessage.warning(activity, R.string.queue_sort_changed, dialog = dialog)
                    else -> Unit
                }
                renderQueue()
            }
        },
    )

    fun setup() {
        mainAdapter.onEnterSort = ::enterSortingFromLongPress
        nextAdapter.onEnterSort = ::enterSortingFromLongPress
        queuePage.playlistRecyclerView.layoutManager = LinearLayoutManager(activity)
        queuePage.playlistRecyclerView.adapter = queueAdapter
        historyPage.playlistRecyclerView.layoutManager = LinearLayoutManager(activity)
        historyPage.playlistRecyclerView.adapter = historyAdapter
        queuePage.root.isSaveFromParentEnabled = false
        historyPage.root.isSaveFromParentEnabled = false
        historyPage.queueToolbar.isVisible = false
        // The horizontal pager is not the BottomSheet's vertical scrolling child.
        // Only the currently selected page participates in nested vertical scrolling.
        (binding.queuePager.getChildAt(0) as? RecyclerView)?.isNestedScrollingEnabled = false
        updatePageScrolling()
        binding.queuePager.adapter = PmRetainedViewPagerAdapter(listOf(queuePage.root, historyPage.root))
        binding.queuePager.offscreenPageLimit = 1
        binding.queuePager.setCurrentItem(tab, false)
        binding.queuePager.registerOnPageChangeCallback(pageCallback)
        binding.queueTabs.setStyle(PmSegmentStyle.Standard.copy(equalWidth = false, labelPaddingDp = 11f))
        binding.queueTabs.onItemSelected = { binding.queuePager.setCurrentItem(it.id.toInt(), true) }
        renderSegments()
        queuePage.queueLocateCurrent.setOnClickListener { locateCurrent() }
        binding.sortPlaylistButton.setOnClickListener { setSorting(!sorting); renderQueue() }
        binding.searchPlaylistButton.setOnClickListener { setSearchOpen(!searchOpen, true) }
        binding.searchClearButton.setOnClickListener { binding.searchInput.text?.clear() }
        binding.searchCancelText.setOnClickListener { setSearchOpen(false, true) }
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                binding.searchClearButton.isVisible = !s.isNullOrEmpty()
                if (keyword.isNotEmpty()) setSorting(false)
                render()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.searchInput.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) false else {
                hideKeyboard(); true
            }
        }
        binding.clearPlayList.setOnClickListener {
            if (tab == 1) clearHistory()
            else if (!roomActive && !sorting) { music.clearPlayList(); close() }
        }
        updateSearchTint()
    }

    fun open() {
        if (disposed || opened) return
        opened = true
        updateFavorites(loveManager.loveListFlow.value)
        mainAdapter.setPlaying(tab == 0 && music.isPlaying.value)
        render()
        if (tab == 0) locateCurrent()
        collectJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { music.playList.collect { refresh() } }
                launch { music.playNextQueue.collect { refresh() } }
                launch { music.currentSong.collect { setCurrent(it) } }
                launch { music.isPlaying.collect { mainAdapter.setPlaying(opened && tab == 0 && it) } }
                launch { loveManager.loveListFlow.collect { updateFavorites(it) } }
                launch { together.state.collect {
                    if (roomActive && sorting) setSorting(false)
                    refresh()
                } }
                launch { music.queueHistoryRevision.collect { if (tab == 1) loadHistory() } }
            }
        }
    }

    fun hidden() {
        if (!opened) return
        opened = false
        mainAdapter.setPlaying(false)
        setSorting(false)
        onDragging(false)
        collectJob?.cancel(); collectJob = null
        historyJob?.cancel(); historyJob = null
        detail?.dismiss(); detail = null
        setSearchOpen(false, false)
    }

    fun dispose() {
        if (disposed) return
        hidden()
        disposed = true
        drag.release()
        mainAdapter.onEnterSort = null
        nextAdapter.onEnterSort = null
        searchMotion.dispose()
        binding.queueTabs.onItemSelected = null
        binding.queuePager.unregisterOnPageChangeCallback(pageCallback)
        binding.queuePager.adapter = null
        queuePage.playlistRecyclerView.adapter = null
        historyPage.playlistRecyclerView.adapter = null
    }

    fun refresh() { if (opened && !disposed) render() }

    fun setCurrent(song: SongInfo?) {
        if (!opened || disposed) return
        mainAdapter.setCurrentPlayingSong(song)
        nextAdapter.setCurrentPlayingSong(null)
    }

    private fun switchTab(value: Int) {
        if (tab == value || disposed) return
        setSorting(false)
        tab = value
        updatePageScrolling()
        mainAdapter.setPlaying(opened && tab == 0 && music.isPlaying.value)
        renderSegments()
        setSearchOpen(false, false)
        if (tab == 1) loadHistory() else {
            historyJob?.cancel()
            renderQueue()
        }
    }

    private fun updatePageScrolling() {
        queuePage.playlistRecyclerView.isNestedScrollingEnabled = tab == 0
        historyPage.playlistRecyclerView.isNestedScrollingEnabled = tab == 1
        // Material BottomSheetBehavior resolves its nested child on layout.
        binding.root.requestLayout()
    }

    private fun enterSortingFromLongPress(): Boolean {
        if (!opened || disposed || sorting || tab != 0 || roomActive || keyword.isNotEmpty()) return false
        if (music.playList.value.size < 2 && music.playNextQueue.value.size < 2) return false
        setSorting(true)
        renderQueue()
        return sorting
    }

    private fun setSorting(value: Boolean) {
        val allowed = value && !roomActive && tab == 0 && keyword.isEmpty()
        if (sorting == allowed) return
        sorting = allowed
        binding.queuePager.isUserInputEnabled = !allowed
        if (!allowed) drag.cancel()
        else nextCollapsed = false
        mainAdapter.setSortMode(allowed)
        nextAdapter.setSortMode(allowed)
        binding.sortPlaylistButton.setImageResource(if (allowed) R.drawable.ic_check_24 else R.drawable.ic_sort_24)
        binding.sortPlaylistButton.contentDescription = activity.getString(if (allowed) R.string.queue_sort_done else R.string.queue_sort)
        binding.sortPlaylistButton.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(activity,
            if (allowed) R.color.search_brand else R.color.search_text_secondary))
    }

    private fun setSearchOpen(value: Boolean, animate: Boolean) {
        searchOpen = value
        if (value) setSorting(false)
        searchMotion.show(value, animate = animate)
        updateSearchTint()
        if (value) binding.searchInput.post {
            if (searchOpen && opened) {
                binding.searchInput.requestFocus()
                (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.showSoftInput(binding.searchInput, 0)
            }
        } else {
            binding.searchInput.text?.clear()
            hideKeyboard()
        }
        render()
    }

    private fun hideKeyboard() {
        binding.searchInput.clearFocus()
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
    }

    private fun updateSearchTint() {
        binding.searchPlaylistButton.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(activity,
            if (searchOpen) R.color.search_brand else R.color.search_text_secondary))
    }

    private fun filter(songs: List<SongInfo>) = if (keyword.isEmpty()) songs else songs.filter {
        it.name.contains(keyword, true) || it.artist.contains(keyword, true)
    }

    private fun render() {
        if (disposed || !opened) return
        renderSegments()
        if (tab == 0) renderQueue() else renderHistory()
    }

    private fun renderQueue() {
        if (!opened || tab != 0 || drag.dragging) return
        val state = together.state.value
        val songs = if (state.enabled) state.queue.items.mapNotNull { it.song.toSongInfo() } else music.playList.value
        val next = if (state.enabled) emptyList() else music.playNextQueue.value
        val main = filter(songs)
        val pending = filter(next)
        val showNext = pending.isNotEmpty()
        val visibleNext = if (nextCollapsed && keyword.isEmpty()) emptyList() else pending
        nextHeader.update(if (showNext) activity.getString(R.string.queue_next_title, pending.size) else null,
            if (showNext && !sorting) activity.getString(if (nextCollapsed) R.string.queue_expand else R.string.queue_collapse) else null,
            if (showNext && !sorting && keyword.isEmpty()) activity.getString(R.string.queue_next_clear) else null)
        nextAdapter.updateSongs(visibleNext)
        mainHeader.update(if (showNext) activity.getString(R.string.queue_main_title, main.size) else null)
        mainAdapter.updateSongs(main)
        mainAdapter.setCurrentPlayingSong(music.currentSong.value)
        queuePage.queueToolbar.isVisible = !state.enabled
        queuePage.queueModeLabel.setText(when (music.getPlayMode()) {
            SettingsPrefs.PlayMode.Order -> R.string.queue_mode_order
            SettingsPrefs.PlayMode.Shuffle -> R.string.queue_mode_shuffle
            SettingsPrefs.PlayMode.Single -> R.string.queue_mode_single
        })
        binding.sortPlaylistButton.isVisible = !state.enabled && keyword.isEmpty() && (sorting || songs.size > 1 || next.size > 1)
        binding.clearPlayList.contentDescription = activity.getString(R.string.clear_playlist)
        binding.clearPlayList.isEnabled = !state.enabled && !sorting && songs.isNotEmpty()
        binding.clearPlayList.alpha = if (binding.clearPlayList.isEnabled) 1f else .36f
        val empty = main.isEmpty() && !showNext
        showEmpty(empty, if (keyword.isEmpty()) R.string.playlist_empty_hint else R.string.queue_search_empty,
            if (keyword.isEmpty()) PmStateKind.LIST_EMPTY else PmStateKind.SEARCH_EMPTY)
    }

    private fun locateCurrent() {
        if (tab != 0 || !opened || drag.dragging) return
        val key = music.currentSong.value?.let(::songIdentityKey) ?: return
        val idx = mainAdapter.indexOfKey(key)
        if (idx < 0) return
        val position = nextHeader.itemCount + nextAdapter.itemCount + mainHeader.itemCount + idx
        queuePage.playlistRecyclerView.post {
            if (opened && tab == 0) (queuePage.playlistRecyclerView.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(position, queuePage.playlistRecyclerView.height / 3)
        }
    }

    private fun queueItemId(song: SongInfo): String? = together.state.value.queue.items.firstOrNull {
        it.song.toSongInfo()?.let(::songIdentityKey) == songIdentityKey(song)
    }?.queueItemId

    private fun playSong(song: SongInfo) {
        if (roomActive) queueItemId(song)?.let(together::requestPlayQueueItem)
        else together.requestPlaySong(song)
        close()
    }

    private fun updateFavorites(songs: List<SongInfo>) {
        val keys = songs.mapTo(mutableSetOf(), ::songIdentityKey)
        mainAdapter.updateFavorites(keys)
        nextAdapter.updateFavorites(keys)
    }

    private fun toggleFavorite(song: SongInfo) {
        loveManager.toggleLikeStatus(song)
    }

    private fun removeSong(song: SongInfo) {
        if (roomActive) queueItemId(song)?.let(together::requestRemoveQueueItem)
        else music.removeFromPlayList(song)
    }

    private fun loadHistory() {
        if (!opened || disposed || tab != 1) return
        historyJob?.cancel()
        historyJob = activity.lifecycleScope.launch {
            val loading = if (!historyLoaded) PmMessage.loading(activity, dialog = dialog) else null
            try {
                history = music.listQueueHistory()
                historyLoaded = true
                historyFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                historyLoaded = true
                historyFailed = true
            } finally {
                loading?.dismiss()
            }
            if (opened && tab == 1) renderHistory()
        }
    }

    private fun renderHistory() {
        if (!opened || tab != 1) return
        val items = if (keyword.isEmpty()) history else history.filter {
            it.origin.title.orEmpty().contains(keyword, true) ||
                it.currentSongName.orEmpty().contains(keyword, true)
        }
        historyAdapter.update(items, !roomActive, activity)
        binding.sortPlaylistButton.isVisible = false
        binding.clearPlayList.contentDescription = activity.getString(R.string.queue_history_clear)
        binding.clearPlayList.isEnabled = history.isNotEmpty()
        binding.clearPlayList.alpha = if (history.isNotEmpty()) 1f else .36f
        if (!historyLoaded) {
            historyPage.playlistEmptyText.isVisible = false
            historyPage.playlistRecyclerView.isVisible = false
            return
        }
        val kind = when {
            historyFailed && history.isEmpty() -> PmStateKind.ERROR
            keyword.isNotEmpty() -> PmStateKind.SEARCH_EMPTY
            else -> PmStateKind.LIST_EMPTY
        }
        showEmpty(items.isEmpty(), when (kind) {
            PmStateKind.ERROR -> R.string.queue_history_failed
            PmStateKind.SEARCH_EMPTY -> R.string.queue_search_empty
            else -> R.string.queue_history_empty
        }, kind)
    }

    private fun showEmpty(empty: Boolean, text: Int, kind: PmStateKind) {
        val page = if (tab == 0) queuePage else historyPage
        page.playlistEmptyText.stateKind = kind
        page.playlistEmptyText.setText(text)
        page.playlistEmptyText.isVisible = empty
        page.playlistRecyclerView.isVisible = !empty
    }

    private fun showDetail(item: QueueHistorySummary) {
        detail?.dismiss()
        detail = QueueHistoryDetailSheet.show(activity, music, item, { !roomActive }) { sheet -> restore(item, sheet) }
    }

    private fun restore(item: QueueHistorySummary, detailDialog: Dialog? = null) {
        if (roomActive) {
            PmMessage.warning(activity, R.string.queue_history_room_blocked, dialog = detailDialog ?: dialog)
            return
        }
        if (restoring) return
        restoring = true
        val loading = PmMessage.loading(activity, activity.getString(R.string.queue_history_restoring), dialog = detailDialog ?: dialog)
        music.restoreQueueHistory(item.id) { success ->
            loading.dismiss()
            restoring = false
            if (opened && !disposed) {
                if (success) { detailDialog?.dismiss(); close() }
                else PmMessage.warning(activity, R.string.queue_history_restore_failed, dialog = detailDialog ?: dialog)
            }
        }
    }

    private fun deleteHistory(item: QueueHistorySummary) = confirmDelete(R.string.queue_history_delete_confirm) {
        music.deleteQueueHistory(item.id)
    }

    private fun clearHistory() = confirmDelete(R.string.queue_history_clear_confirm) { music.clearQueueHistory() }

    private fun confirmDelete(message: Int, action: suspend () -> Unit) {
        PmMinimalDialog.show(context = activity, message = activity.getString(message),
            confirmColor = ContextCompat.getColor(activity, R.color.pm_dialog_danger),
            onConfirm = {
                activity.lifecycleScope.launch {
                    try { action(); loadHistory() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { PmMessage.error(activity, R.string.queue_history_delete_failed, dialog = dialog) }
                }
            })
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()
}
