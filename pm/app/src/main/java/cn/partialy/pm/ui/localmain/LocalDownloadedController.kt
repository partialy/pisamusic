package cn.partialy.pm.ui.localmain

import android.app.Dialog
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.FragmentLocalLibraryBinding
import cn.partialy.pm.download.AudioMetadataRepairer
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.task.DeleteDownloadTasksUseCase
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskAvailability
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.download.DownloadManagementViewModel
import cn.partialy.pm.ui.download.DownloadTaskActionMenu
import cn.partialy.pm.ui.download.DownloadTaskAdapter
import cn.partialy.pm.ui.download.DownloadTaskDetailDialog
import cn.partialy.pm.ui.download.DownloadTaskFileInfo
import cn.partialy.pm.ui.download.DownloadTaskFileReader
import cn.partialy.pm.ui.message.MessageType
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.SongCoverUrl
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 纯本地模式「已下载」页控制器：
 * - 复用 [DownloadManagementViewModel] 已完成历史数据流，仅过滤本地文件可用的 [DownloadTaskStatus.COMPLETED] 任务；
 * - 彻底移除「下载中」队列与在线重下动作；
 * - 支持播放全部、单曲播放、折叠搜索、排序与内联批量删除。
 */
internal class LocalDownloadedController(
    private val fragment: Fragment,
    private val binding: FragmentLocalLibraryBinding,
    private val viewModel: DownloadManagementViewModel,
    private val repository: DownloadTaskRepository,
    private val repairer: AudioMetadataRepairer,
    private val deletion: DeleteDownloadTasksUseCase,
    private val musicController: MusicController,
    private val listenTogether: ListenTogetherManager,
    private val host: LocalMainHost,
    private val onStateChanged: () -> Unit,
) {
    private val context get() = fragment.requireContext()
    private val pageBinding get() = binding.downloadedPage

    private lateinit var adapter: DownloadTaskAdapter
    private var availableTasks: List<DownloadTask> = emptyList()
    private var displayedTasks: List<DownloadTask> = emptyList()
    private var loading: Boolean = true
    private var active: Boolean = false
    private var query: String = ""
    var sortMode: LocalDownloadedSortMode = LocalDownloadedSortMode.DEFAULT
        private set
    var editing: Boolean = false
        private set
    private val selectedIds = linkedSetOf<String>()

    private var availabilityJob: Job? = null
    private var playJob: Job? = null
    private var actionJob: Job? = null
    private var actionDialog: Dialog? = null
    private var popup: PmAnchoredPopupHandle? = null

    val visibleCount: Int get() = displayedTasks.size
    val totalAvailableCount: Int get() = availableTasks.size
    val isPopupShowing: Boolean get() = popup?.isShowing == true

    fun setup() {
        adapter = DownloadTaskAdapter(
            scope = fragment.viewLifecycleOwner.lifecycleScope,
            onTaskClick = { anchor, task ->
                if (editing) toggleSelection(task.id) else onTaskClick(anchor, task)
            },
            onTaskLongClick = { task ->
                if (!editing) enterEditing(initialTaskId = task.id)
            },
            onTrailingClick = { anchor, task ->
                if (editing) toggleSelection(task.id) else showTaskMenu(anchor, task.id)
            },
            onToggleSelection = ::toggleSelection,
        ).apply {
            stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        }

        pageBinding.pageRecycler.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@LocalDownloadedController.adapter
            itemAnimator = null
            applyAppearanceFromPrefs()
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) dismissPopup()
                }
            })
        }

        pageBinding.pageEmptyPrimaryBtn.setText(R.string.local_main_downloaded_try_reconnect)
        pageBinding.pageEmptyPrimaryBtn.setOnClickListener { host.requestReconnect() }
        pageBinding.pageEmptySecondaryBtn.isVisible = false

        binding.editCloseButton.setOnClickListener { exitEditing() }
        binding.editDoneButton.setOnClickListener { exitEditing() }
        binding.batchSelectAllBtn.setOnClickListener { selectAll() }
        binding.batchInvertBtn.setOnClickListener { invertSelection() }
        binding.batchDeleteBtn.setOnClickListener { confirmDeleteSelected() }

        val owner = fragment.viewLifecycleOwner
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state
                        .map { it.sections?.history }
                        .distinctUntilChanged()
                        .collectLatest { history ->
                            if (history == null) {
                                loading = true
                                render()
                            } else {
                                filterAvailableTasks(history)
                            }
                        }
                }
                launch {
                    musicController.currentSong.collect { syncAdapterState() }
                }
                launch {
                    musicController.isPlaying.collect { syncAdapterState() }
                }
            }
        }
    }

    fun setActive(isActive: Boolean) {
        active = isActive
        pageBinding.root.isVisible = isActive
        if (::adapter.isInitialized) {
            adapter.setPageActive(isActive && fragment.isResumed)
        }
        if (!isActive) {
            dismissPopup()
            if (editing) exitEditing()
        } else {
            render()
        }
    }

    fun onResume() {
        pageBinding.pageRecycler.applyAppearanceFromPrefs()
        if (::adapter.isInitialized) {
            adapter.setPageActive(active && fragment.isResumed)
            adapter.invalidateFileStatusCache()
        }
        viewModel.state.value.sections?.history?.let(::filterAvailableTasks)
    }

    fun onPause() {
        if (::adapter.isInitialized) adapter.setPageActive(false)
        dismissPopup()
    }

    fun applyBottomPadding(bottomPaddingPx: Int) {
        pageBinding.pageRecycler.updatePadding(bottom = bottomPaddingPx)
        binding.downloadedBatchBar.updatePadding(bottom = (bottomPaddingPx - dp(16)).coerceAtLeast(dp(10)))
    }

    fun setSearchQuery(newQuery: String) {
        if (query == newQuery) return
        query = newQuery
        applyFilterAndSort()
    }

    fun showSortPicker(anchor: View) {
        val options = listOf(
            PmAnchoredSelectOption(LocalDownloadedSortMode.DEFAULT, context.getString(R.string.library_sort_default)),
            PmAnchoredSelectOption(LocalDownloadedSortMode.TITLE_ASC, context.getString(R.string.library_sort_song_asc)),
            PmAnchoredSelectOption(LocalDownloadedSortMode.TITLE_DESC, context.getString(R.string.library_sort_song_desc)),
            PmAnchoredSelectOption(LocalDownloadedSortMode.ARTIST_ASC, context.getString(R.string.library_sort_artist_asc)),
            PmAnchoredSelectOption(LocalDownloadedSortMode.ARTIST_DESC, context.getString(R.string.library_sort_artist_desc)),
        )
        popup = PmAnchoredSelect.show(
            anchor = anchor,
            options = options,
            selectedValue = sortMode,
            minWidthDp = 124,
            maxWidthDp = 188,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            onSelected = { mode ->
                if (mode != sortMode) {
                    sortMode = mode
                    applyFilterAndSort()
                    onStateChanged()
                }
            },
        )
    }

    fun playAll() {
        if (listenTogether.state.value.enabled) {
            PmMessage.warning(fragment, R.string.listen_together_local_unsupported)
            return
        }
        val targets = displayedTasks
        if (targets.isEmpty()) return
        playJob?.cancel()
        playJob = fragment.viewLifecycleOwner.lifecycleScope.launch {
            val appCtx = context.applicationContext
            val queue = withContext(Dispatchers.IO) {
                buildLocalQueue(appCtx, targets, startIndex = 0)
            }
            if (!fragment.isAdded || queue.isEmpty()) {
                if (fragment.isAdded) PmMessage.warning(fragment, R.string.download_ui_file_unplayable)
                return@launch
            }
            musicController.setPlayListLazy(queue, startIndex = 0, sourceId = "local_downloaded")
        }
    }

    fun enterEditing(initialTaskId: String? = null) {
        if (availableTasks.isEmpty()) return
        dismissPopup()
        editing = true
        selectedIds.clear()
        if (initialTaskId != null) selectedIds.add(initialTaskId)
        host.setBottomChromeVisible(false)
        renderEditingChrome()
        syncAdapterState()
        onStateChanged()
    }

    fun exitEditing() {
        if (!editing) return
        editing = false
        selectedIds.clear()
        dismissPopup()
        host.setBottomChromeVisible(true)
        renderEditingChrome()
        syncAdapterState()
        onStateChanged()
    }

    fun dismissPopup() {
        popup?.dismissImmediate()
        popup = null
    }

    fun dispose() {
        availabilityJob?.cancel()
        playJob?.cancel()
        actionJob?.cancel()
        actionDialog?.dismiss()
        dismissPopup()
        if (::adapter.isInitialized) adapter.setPageActive(false)
        pageBinding.pageRecycler.adapter = null
    }

    private fun filterAvailableTasks(history: List<DownloadTask>) {
        availabilityJob?.cancel()
        availabilityJob = fragment.viewLifecycleOwner.lifecycleScope.launch {
            val appCtx = context.applicationContext
            val available = withContext(Dispatchers.IO) {
                history.filter { task ->
                    task.status == DownloadTaskStatus.COMPLETED &&
                        !task.finalReference.isNullOrBlank() &&
                        DownloadTaskAvailability.stat(appCtx, task).availability ==
                        DownloadArtifactAvailability.AVAILABLE
                }
            }
            availableTasks = available
            selectedIds.retainAll(available.mapTo(hashSetOf()) { it.id })
            loading = false
            applyFilterAndSort()
        }
    }

    private fun applyFilterAndSort() {
        displayedTasks = LocalDownloadedFilter.filterAndSort(availableTasks, query, sortMode)
        if (::adapter.isInitialized) {
            adapter.submitTasks(displayedTasks)
            syncAdapterState()
        }
        render()
        onStateChanged()
    }

    private fun render() {
        if (!active) return
        val hasRows = displayedTasks.isNotEmpty()
        pageBinding.pageLoading.isVisible = loading && !hasRows
        pageBinding.pageRecycler.isVisible = hasRows
        pageBinding.pageEmpty.isVisible = !loading && !hasRows

        if (!loading && !hasRows) {
            val isSearch = query.isNotBlank()
            pageBinding.pageEmptyIllustration.stateKind =
                if (isSearch) PmStateKind.SEARCH_EMPTY else PmStateKind.LIST_EMPTY
            pageBinding.pageEmptyTitle.setText(
                if (isSearch) R.string.local_main_downloaded_search_empty
                else R.string.local_main_downloaded_empty_title,
            )
            pageBinding.pageEmptyHint.isVisible = !isSearch
            pageBinding.pageEmptyHint.setText(R.string.local_main_downloaded_empty_hint)
            pageBinding.pageEmptyActions.isVisible = !isSearch
        }
        renderEditingChrome()
    }

    private fun renderEditingChrome() {
        val showEdit = active && editing
        binding.downloadedEditHeader.isVisible = showEdit
        binding.normalHeaderBar.isVisible = !showEdit
        binding.downloadedBatchBar.isVisible = showEdit
        if (showEdit) {
            val count = selectedIds.size
            binding.editSelectedCount.text = context.getString(R.string.download_management_selected_count, count)
            if (count > 0) {
                binding.editSelectedCount.setBackgroundResource(R.drawable.bg_pm_batch_counter_active)
                binding.editSelectedCount.setTextColor(context.getColor(R.color.search_brand))
            } else {
                binding.editSelectedCount.background = null
                binding.editSelectedCount.setTextColor(context.getColor(R.color.search_text_secondary))
            }
            val hasVisible = displayedTasks.isNotEmpty()
            binding.batchSelectAllBtn.isEnabled = hasVisible
            binding.batchSelectAllBtn.alpha = if (hasVisible) 1f else 0.42f
            binding.batchInvertBtn.isEnabled = hasVisible
            binding.batchInvertBtn.alpha = if (hasVisible) 1f else 0.42f
            binding.batchDeleteBtn.isEnabled = count > 0
            binding.batchDeleteBtn.alpha = if (count > 0) 1f else 0.42f
            binding.batchDeleteBtn.text = if (count > 0) {
                context.getString(R.string.pm_batch_action_delete_count, count)
            } else {
                context.getString(R.string.delete)
            }
        }
    }

    private fun syncAdapterState() {
        if (!::adapter.isInitialized) return
        val currentLocal = musicController.currentSong.value?.takeIf { it.type == SongType.LOCAL }?.id
        adapter.renderState(
            editing = editing,
            selected = selectedIds,
            currentLocalPath = currentLocal,
            playing = musicController.isPlaying.value,
        )
    }

    private fun toggleSelection(id: String) {
        if (!editing) return
        if (!selectedIds.add(id)) selectedIds.remove(id)
        syncAdapterState()
        renderEditingChrome()
    }

    private fun selectAll() {
        if (!editing) return
        displayedTasks.forEach { selectedIds.add(it.id) }
        syncAdapterState()
        renderEditingChrome()
    }

    private fun invertSelection() {
        if (!editing) return
        displayedTasks.forEach { task ->
            if (!selectedIds.add(task.id)) selectedIds.remove(task.id)
        }
        syncAdapterState()
        renderEditingChrome()
    }

    private fun onTaskClick(anchor: View, task: DownloadTask) {
        if (listenTogether.state.value.enabled) {
            PmMessage.warning(fragment, R.string.listen_together_local_unsupported)
            return
        }
        val targets = displayedTasks
        val startIdx = targets.indexOfFirst { it.id == task.id }.coerceAtLeast(0)
        playJob?.cancel()
        playJob = fragment.viewLifecycleOwner.lifecycleScope.launch {
            val appCtx = context.applicationContext
            val queue = withContext(Dispatchers.IO) {
                buildLocalQueue(appCtx, targets, startIdx)
            }
            if (!fragment.isAdded) return@launch
            val clickedRef = task.finalReference
            val playIdx = queue.indexOfFirst { it.id == clickedRef }
            if (playIdx < 0) {
                showTaskMenu(anchor, task.id)
                return@launch
            }
            musicController.setPlayListLazy(queue, startIndex = playIdx, sourceId = "local_downloaded")
        }
    }

    private fun showTaskMenu(anchor: View, id: String) {
        if (actionJob?.isActive == true || actionDialog?.isShowing == true) return
        actionJob = fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                val task = repository.find(id) ?: return@launch
                val file = DownloadTaskFileReader.read(context.applicationContext, task)
                if (!fragment.isAdded || !anchor.isAttachedToWindow || editing) return@launch
                dismissPopup()
                popup = DownloadTaskActionMenu.showAnchored(
                    anchor = anchor,
                    task = task,
                    file = file,
                    onPlay = { playSingleFile(task, file) },
                    onRepair = { repair(setOf(task.id)) },
                    onDetails = {
                        actionDialog = DownloadTaskDetailDialog.show(fragment.requireActivity(), task, file)
                    },
                    onDelete = { confirmDelete(setOf(task.id)) },
                    onRetry = {},
                    allowOnlineRetry = false,
                    onDismiss = { popup = null },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (fragment.isAdded) PmMessage.error(fragment, R.string.download_ui_operation_failed)
            }
        }
    }

    private fun playSingleFile(task: DownloadTask, file: DownloadTaskFileInfo) {
        if (listenTogether.state.value.enabled) {
            PmMessage.warning(fragment, R.string.listen_together_local_unsupported)
            return
        }
        if (task.status != DownloadTaskStatus.COMPLETED || !file.readable || task.finalReference != file.song.id) {
            PmMessage.warning(fragment, R.string.download_ui_file_unplayable)
            return
        }
        musicController.play(file.song)
    }

    private fun repair(ids: Set<String>) {
        if (ids.isEmpty()) return
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = repairer.repairSelected(ids)
                if (!fragment.isAdded) return@launch
                PmMessage.show(
                    fragment.requireActivity(),
                    if (result.failed > 0) MessageType.WARNING else MessageType.SUCCESS,
                    context.getString(R.string.download_management_repair_summary, result.success, result.skipped, result.failed),
                    2500L,
                    null,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (fragment.isAdded) PmMessage.error(fragment, R.string.download_ui_operation_failed)
            }
        }
    }

    private fun confirmDeleteSelected() {
        if (selectedIds.isEmpty()) return
        confirmDelete(selectedIds.toSet())
    }

    private fun confirmDelete(ids: Set<String>) {
        if (ids.isEmpty() || actionDialog?.isShowing == true) return
        val content = fragment.layoutInflater.inflate(R.layout.dialog_local_music_delete_confirm, null, false)
        val check = content.findViewById<MaterialCheckBox>(R.id.deleteOriginalFileCheckBox)
        val message = content.findViewById<TextView>(R.id.deleteConfirmMessage)
        check.setText(R.string.download_management_delete_files)
        check.isChecked = false
        message.text = context.getString(R.string.download_management_confirm_delete, ids.size)
        val dialog = PmSlotDialog.Builder(fragment.requireActivity())
            .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitleText).setText(R.string.cache_confirm_title)
            }
            .setContentView(content)
            .setCancelButton()
            .setConfirmButton(textColor = context.getColor(R.color.pm_dialog_danger)) {
                fragment.viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val result = deletion.execute(ids, check.isChecked)
                        if (result.failedCount == 0 && result.skippedInUseCount == 0 && editing) {
                            exitEditing()
                        }
                        if (!fragment.isAdded) return@launch
                        PmMessage.show(
                            fragment.requireActivity(),
                            if (result.failedCount > 0 || result.skippedInUseCount > 0) MessageType.WARNING else MessageType.SUCCESS,
                            context.getString(
                                R.string.download_ui_delete_summary,
                                result.removedCount,
                                result.deletedFileCount,
                                result.sharedFileCount,
                                result.skippedInUseCount,
                                result.failedCount,
                            ),
                            3500L,
                            null,
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (fragment.isAdded) PmMessage.error(fragment, R.string.download_management_delete_failed)
                    }
                }
            }
            .show()
        actionDialog = dialog
    }

    private fun buildLocalQueue(
        appCtx: android.content.Context,
        tasks: List<DownloadTask>,
        startIndex: Int,
    ): List<SongInfo> = tasks.mapIndexedNotNull { index, task ->
        val ref = task.finalReference?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
        val cover = if (index == startIndex) {
            runCatching { AudioEmbeddedArtReader.readEmbeddedCoverBytes(appCtx, ref) }.getOrNull()
        } else {
            null
        }
        SongInfo(
            id = ref,
            type = SongType.LOCAL,
            name = task.title.ifBlank { task.fileName.orEmpty().ifBlank { appCtx.getString(R.string.download_management_unknown_song) } },
            artist = task.artist.ifBlank { appCtx.getString(R.string.download_management_unknown_artist) },
            coverUrl = SongCoverUrl.getRemoteCover(task.source.name.lowercase(), task.coverUrl, SongCoverUrl.SIZE_SMALL),
            album = task.album,
            embeddedCoverArt = cover,
        )
    }

    private fun dp(value: Int): Int = (context.resources.displayMetrics.density * value + 0.5f).toInt()
}
