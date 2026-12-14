package cn.partialy.pm.activity

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityDownloadManagementBinding
import cn.partialy.pm.download.AudioMetadataRepairer
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadDestination
import cn.partialy.pm.download.storage.DownloadDestinationPreferences
import cn.partialy.pm.download.task.DeleteDownloadTasksUseCase
import cn.partialy.pm.download.task.DownloadQueueCoordinator
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskAvailability
import cn.partialy.pm.download.task.DownloadTaskRepository
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.download.task.SaveTargetRetryResult
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.download.DownloadManagementState
import cn.partialy.pm.ui.download.DownloadManagementViewModel
import cn.partialy.pm.ui.download.DownloadTaskActionMenu
import cn.partialy.pm.ui.download.DownloadTaskDetailDialog
import cn.partialy.pm.ui.download.DownloadTaskFileInfo
import cn.partialy.pm.ui.download.DownloadTaskFileReader
import cn.partialy.pm.ui.download.DownloadTaskPageFragment
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.MessageType
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredVerticalPlacement
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.DownloadPathManager
import cn.partialy.pm.utils.SongCoverUrl
import com.google.android.material.checkbox.MaterialCheckBox
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class DownloadManagementActivity : BaseActivity() {
    @Inject lateinit var repository: DownloadTaskRepository
    @Inject lateinit var coordinator: DownloadQueueCoordinator
    @Inject lateinit var repairer: AudioMetadataRepairer
    @Inject lateinit var deletion: DeleteDownloadTasksUseCase
    @Inject lateinit var listenTogether: ListenTogetherManager

    private val model: DownloadManagementViewModel by viewModels()
    private lateinit var binding: ActivityDownloadManagementBinding
    private lateinit var searchMotion: PmSearchExpandController
    private var miniPlayer: HomeMiniPlayerBinder? = null
    private var tabMotion: PmAnimatedTextTabs? = null
    private var tabLabels: List<TextView> = emptyList()
    private var renderedTabCounts: Pair<Int, Int>? = null

    private var actionJob: Job? = null
    private var playAllJob: Job? = null
    private var initialTaskAction: Job? = null
    private var actionDialog: Dialog? = null
    private var popup: PmAnchoredPopupHandle? = null
    private var operationsMenuOpen = false
    private var saveTargetTaskId: String? = null
    private var saveTargetBusy = false
    private var renderingSearch = false
    private var baseActionBarPaddingBottom = 0
    private var navigationBarBottom = 0

    private val _listBottomPaddingFlow = MutableStateFlow(0)
    val listBottomPaddingFlow: StateFlow<Int> = _listBottomPaddingFlow.asStateFlow()

    private val saveTargetPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = saveTargetTaskId
        saveTargetTaskId = null
        val data = result.data
        val uri = data?.data
        if (result.resultCode != RESULT_OK || id == null || uri == null) return@registerForActivityResult
        changeSaveTarget(id) { DownloadDestinationPreferences.authorize(applicationContext, uri, data.flags) }
    }

    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            if (!model.state.value.editing) {
                tabMotion?.setProgress(position + positionOffset)
            }
        }

        override fun onPageSelected(position: Int) {
            dismissAnchoredMenus()
            model.selectPage(position)
            hideKeyboard()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadManagementBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_SHOW_COMPLETED, false)) {
            model.selectPage(1)
        }
        saveTargetTaskId = savedInstanceState?.getString("save_target_task_id")
        baseActionBarPaddingBottom = binding.actionSurface.paddingBottom

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        searchMotion = PmSearchExpandController(binding.completedSearchBarLayout)
        miniPlayer = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@DownloadManagementActivity)
        }

        binding.downloadManagementRoot.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(binding.actionSurface)),
            onSystemBarsChanged = { insets ->
                binding.downloadManagementStatusBarSpacer.updateLayoutParams { height = insets.top }
                navigationBarBottom = insets.bottom
                binding.actionSurface.updatePadding(bottom = baseActionBarPaddingBottom + insets.bottom)
                applyMiniPlayerInsets()
            },
        )

        setupPrimaryTabs()
        binding.taskPager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount() = 2
            override fun createFragment(position: Int): Fragment = DownloadTaskPageFragment.create(position)
        }
        binding.taskPager.setCurrentItem(model.selectedPage, false)
        binding.taskPager.registerOnPageChangeCallback(pageCallback)

        installControls()
        onBackPressedDispatcher.addCallback(this) { back() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect(::render)
            }
        }
    }

    private fun setupPrimaryTabs() = with(binding) {
        primaryTabs.removeAllViews()
        val activeLabel = addPrimaryTab(getString(R.string.download_management_downloading_tab)) {
            if (!model.state.value.editing) taskPager.setCurrentItem(0, true)
        }
        val completedLabel = addPrimaryTab(getString(R.string.download_management_completed_tab)) {
            if (!model.state.value.editing) taskPager.setCurrentItem(1, true)
        }
        tabLabels = listOf(activeLabel, completedLabel)
        tabMotion = PmAnimatedTextTabs(
            strip = primaryTabs,
            items = tabLabels.map { it.parent as View },
            labels = tabLabels,
            selectedColor = getColor(R.color.search_text_primary),
            normalColor = getColor(R.color.search_text_tertiary),
            normalScale = 16.5f / 20f,
            indicatorWidth = 20.dp,
            indicatorHeight = 3.dp,
            indicatorBottom = 3.dp,
            indicator = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF38BDF8.toInt(), getColor(R.color.blue_selected)),
            ).apply { cornerRadius = 2.dp.toFloat() },
            updateWeight = true,
        ).also { it.setProgress(model.state.value.page.toFloat()) }
    }

    private fun addPrimaryTab(title: String, onSelect: () -> Unit): TextView {
        val container = FrameLayout(this).apply {
            minimumWidth = 64.dp
            isFocusable = true
            setBackgroundResource(
                TypedValue().also {
                    theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
                }.resourceId,
            )
            setOnClickListener { onSelect() }
        }
        val label = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(getColor(R.color.search_text_primary))
            setPadding(5.dp, 0, 5.dp, 4.dp)
            text = title
        }
        container.addView(label, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        binding.primaryTabs.addView(container, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = 8.dp })
        return label
    }

    private fun updateTabCounts(activeCount: Int, completedCount: Int) {
        val counts = activeCount to completedCount
        if (renderedTabCounts == counts || tabLabels.size != 2) return
        renderedTabCounts = counts
        val titles = listOf(
            getString(R.string.download_management_downloading_tab),
            getString(R.string.download_management_completed_tab),
        )
        val values = listOf(activeCount, completedCount)
        tabLabels.forEachIndexed { index, label ->
            val title = titles[index]
            val suffix = getString(R.string.local_music_count, values[index])
            label.text = SpannableString(title + suffix).apply {
                setSpan(RelativeSizeSpan(0.62f), title.length, length, 0)
                setSpan(ForegroundColorSpan(getColor(R.color.search_text_secondary)), title.length, length, 0)
            }
            label.minWidth = 0
            label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            label.minWidth = label.measuredWidth
        }
    }

    private fun installControls() = with(binding) {
        backButton.setOnClickListener { back() }
        moreButton.setOnClickListener { showPageMenu() }
        doneButton.setOnClickListener { exitEditing() }

        queueToggleAllButton.setOnClickListener {
            val summary = model.state.value.activeSummary
            when {
                summary.canPauseAny -> pauseAllTasks()
                summary.canResumeAny -> resumeAllTasks()
            }
        }
        activeBatchButton.setOnClickListener { enterEditing() }
        completedBatchButton.setOnClickListener { enterEditing() }
        playAllArea.setOnClickListener { playAllCompleted() }

        completedSearchButton.setOnClickListener {
            val open = !model.state.value.searchOpen
            toggleSearch(open)
        }
        searchCancelButton.setOnClickListener { toggleSearch(false) }
        clearSearchButton.setOnClickListener {
            searchInput.text?.clear()
            searchInput.requestFocus()
        }
        searchInput.doAfterTextChanged { editable ->
            if (!renderingSearch) {
                model.search(editable?.toString().orEmpty())
            }
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            hideKeyboard()
            true
        }

        selectAllAction.setOnClickListener {
            dismissAnchoredMenus()
            model.selectAll()
        }
        invertAction.setOnClickListener {
            dismissAnchoredMenus()
            model.invert()
        }
        thirdAction.setOnClickListener { onBatchThirdActionClick() }
    }

    private fun back() {
        val state = model.state.value
        when {
            popup?.isShowing == true -> dismissAnchoredMenus()
            state.editing -> exitEditing()
            state.page == 1 && state.searchOpen -> toggleSearch(false)
            else -> finish()
        }
    }

    private fun enterEditing() {
        dismissAnchoredMenus()
        model.edit(true)
    }

    private fun exitEditing() {
        dismissAnchoredMenus()
        hideKeyboard()
        model.edit(false)
    }

    private fun toggleSearch(open: Boolean) {
        dismissAnchoredMenus()
        model.setSearchOpen(open)
        if (!open) {
            hideKeyboard()
        } else {
            PmImeActions.showPost(binding.searchInput)
        }
    }

    private fun render(state: DownloadManagementState) = with(binding) {
        if (state.page != model.selectedPage) return@with
        if (state.sections != null) updateTabCounts(state.activeCount, state.completedCount)
        if (taskPager.currentItem != state.page) {
            taskPager.setCurrentItem(state.page, false)
        }
        if (taskPager.scrollState == ViewPager2.SCROLL_STATE_IDLE) {
            tabMotion?.setProgress(state.page.toFloat())
        }

        taskPager.isUserInputEnabled = !state.editing
        primaryTabs.isVisible = !state.editing
        editHeaderWrap.isVisible = state.editing
        moreButton.isVisible = !state.editing
        doneButton.isVisible = state.editing
        backButton.setImageResource(if (state.editing) R.drawable.ic_close_24dp else R.drawable.ic_back_24)

        if (state.editing) {
            editTitleTextView.setText(
                if (state.page == 0) R.string.download_ui_edit_downloading_title
                else R.string.download_ui_edit_completed_title,
            )
            val selectedCount = state.selection.size
            selectedCountTextView.text = getString(R.string.download_management_selected_count, selectedCount)
            if (selectedCount > 0) {
                selectedCountTextView.setBackgroundResource(R.drawable.bg_pm_batch_counter_active)
                selectedCountTextView.setTextColor(getColor(R.color.search_brand))
            } else {
                selectedCountTextView.background = null
                selectedCountTextView.setTextColor(getColor(R.color.search_text_secondary))
            }
        }

        // 1. 下载中队列子栏
        val summary = state.activeSummary
        val showQueueSubbar = !state.editing && state.page == 0 && summary.total > 0
        queueSubbar.isVisible = showQueueSubbar
        if (showQueueSubbar) {
            renderQueueSubbar(summary)
        }

        // 2. 已完成工具栏
        val showCompletedToolbar = !state.editing && state.page == 1
        completedToolbar.isVisible = showCompletedToolbar
        if (showCompletedToolbar) {
            val hasPlayableCandidate = state.playableCandidateCount > 0
            playAllArea.isEnabled = hasPlayableCandidate
            playAllArea.alpha = if (hasPlayableCandidate) 1f else 0.42f

            val hasCompletedItems = state.completedCount > 0
            completedBatchButton.isEnabled = hasCompletedItems
            completedBatchButton.alpha = if (hasCompletedItems) 1f else 0.36f

            completedSearchButton.isEnabled = hasCompletedItems || state.query.isNotEmpty()
            completedSearchButton.alpha = if (completedSearchButton.isEnabled) 1f else 0.36f
            completedSearchButton.imageTintList = ColorStateList.valueOf(
                getColor(if (state.searchOpen) R.color.search_brand else R.color.search_text_secondary),
            )
        }

        // 3. 折叠动画搜索栏（已完成浏览态按需展开，已完成编辑态在有任务时保持可筛选）
        val showSearch = state.page == 1 && (state.searchOpen || (state.editing && state.completedCount > 0))
        searchMotion.show(showSearch, animate = !state.editing)
        searchCancelButton.isVisible = !state.editing
        clearSearchButton.isVisible = state.query.isNotEmpty()
        if (searchInput.text?.toString() != state.query) {
            renderingSearch = true
            searchInput.setText(state.query)
            searchInput.setSelection(state.query.length)
            renderingSearch = false
        }

        // 4. 底部 3 键栏 vs 悬浮胶囊 MiniPlayer
        actionSurface.isVisible = state.editing
        val showMiniPlayer = !state.editing
        if (miniPlayerHost.isVisible != showMiniPlayer) {
            miniPlayerHost.isVisible = showMiniPlayer
            applyMiniPlayerInsets()
        }

        if (state.editing) {
            renderBatchBottomBar(state)
        } else if (operationsMenuOpen) {
            dismissAnchoredMenus()
        }
    }

    private fun renderQueueSubbar(summary: cn.partialy.pm.ui.download.DownloadActiveQueueSummary) = with(binding) {
        val parts = buildList {
            if (summary.runningCount > 0) add(getString(R.string.download_ui_summary_running, summary.runningCount))
            if (summary.queuedCount > 0) add(getString(R.string.download_ui_summary_queued, summary.queuedCount))
            if (summary.pausedCount > 0) add(getString(R.string.download_ui_summary_paused, summary.pausedCount))
            if (summary.saveFailedCount > 0) add(getString(R.string.download_ui_summary_save_failed, summary.saveFailedCount))
        }
        queueSummaryTextView.text = if (parts.isNotEmpty()) {
            parts.joinToString(" · ")
        } else {
            getString(R.string.download_ui_summary_total, summary.total)
        }

        val dotColor = when {
            summary.runningCount > 0 -> R.color.download_dot_active
            summary.saveFailedCount > 0 -> R.color.download_dot_error
            else -> R.color.download_dot_paused
        }
        queueLiveDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(getColor(dotColor))
        }

        when {
            summary.canPauseAny -> {
                queueToggleAllButton.isEnabled = true
                queueToggleAllButton.alpha = 1f
                queueToggleAllIcon.setImageResource(R.drawable.ic_pause_24)
                queueToggleAllLabel.setText(R.string.download_ui_pause_all)
            }
            summary.canResumeAny -> {
                queueToggleAllButton.isEnabled = true
                queueToggleAllButton.alpha = 1f
                queueToggleAllIcon.setImageResource(R.drawable.ic_play_24)
                queueToggleAllLabel.setText(R.string.download_ui_resume_all)
            }
            else -> {
                queueToggleAllButton.isEnabled = false
                queueToggleAllButton.alpha = 0.38f
                queueToggleAllIcon.setImageResource(R.drawable.ic_pause_24)
                queueToggleAllLabel.setText(R.string.download_ui_pause_all)
            }
        }
    }

    private fun renderBatchBottomBar(state: DownloadManagementState) = with(binding) {
        val hasVisible = state.visibleTasks(state.page).isNotEmpty()
        val selectedCount = state.selection.size
        selectAllAction.isEnabled = hasVisible
        selectAllAction.alpha = if (hasVisible) 1f else 0.38f
        invertAction.isEnabled = hasVisible
        invertAction.alpha = if (hasVisible) 1f else 0.38f

        val thirdEnabled = selectedCount > 0
        thirdAction.isEnabled = thirdEnabled
        thirdAction.alpha = if (thirdEnabled) 1f else 0.38f
        if (!thirdEnabled && operationsMenuOpen) {
            dismissAnchoredMenus()
        }

        if (state.page == 0) {
            // 下载中编辑态：第 3 键直出红色 删除(N)
            thirdAction.setBackgroundResource(R.drawable.bg_pm_batch_bottom_action)
            val dangerColor = ContextCompat.getColor(this@DownloadManagementActivity, R.color.pm_batch_danger)
            thirdActionIcon.setImageResource(R.drawable.ic_delete_24)
            thirdActionIcon.imageTintList = ColorStateList.valueOf(dangerColor)
            thirdActionLabel.setTextColor(dangerColor)
            thirdActionLabel.text = if (selectedCount > 0) {
                getString(R.string.pm_batch_action_delete_count, selectedCount)
            } else {
                getString(R.string.pm_batch_action_delete)
            }
            thirdActionBadge.isVisible = false
        } else {
            // 已完成编辑态：第 3 键为「操作↑」+ 角标，向上弹出 PmAnchoredMenu
            thirdAction.setBackgroundResource(
                if (operationsMenuOpen) R.drawable.bg_pm_batch_bottom_action_open
                else R.drawable.bg_pm_batch_bottom_action,
            )
            val tint = ContextCompat.getColor(
                this@DownloadManagementActivity,
                if (operationsMenuOpen) R.color.search_brand else R.color.search_text_primary,
            )
            thirdActionIcon.setImageResource(R.drawable.ic_batch_operations_24)
            thirdActionIcon.imageTintList = ColorStateList.valueOf(tint)
            thirdActionLabel.setTextColor(tint)
            thirdActionLabel.setText(R.string.pm_batch_action_operations)
            thirdActionBadge.isVisible = selectedCount > 0
            if (selectedCount > 0) {
                thirdActionBadge.text = selectedCount.toString()
            }
        }
    }

    private fun onBatchThirdActionClick() {
        val state = model.state.value
        val selectedIds = state.selection
        if (selectedIds.isEmpty()) return

        if (state.page == 0) {
            showDeleteConfirmation { model.state.value.selection }
            return
        }

        if (operationsMenuOpen && popup?.isShowing == true) {
            dismissAnchoredMenus()
            return
        }
        operationsMenuOpen = true
        renderBatchBottomBar(state)
        popup = PmAnchoredMenu.show(
            anchor = binding.thirdAction,
            items = listOf(
                PmAnchoredMenuItem(
                    title = getString(R.string.download_management_repair_action),
                    iconRes = R.drawable.ic_edit_24,
                    onClick = { repair(model.state.value.selection) },
                ),
                PmAnchoredMenuItem(
                    title = getString(R.string.delete),
                    iconRes = R.drawable.ic_delete_24,
                    danger = true,
                    onClick = { showDeleteConfirmation { model.state.value.selection } },
                ),
            ),
            minWidthDp = 148,
            maxWidthDp = 220,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            verticalPlacement = PmAnchoredVerticalPlacement.ABOVE,
            aboveGapDp = 10,
            onDismiss = {
                operationsMenuOpen = false
                popup = null
                if (!isDestroyed && model.state.value.editing) {
                    renderBatchBottomBar(model.state.value)
                }
            },
        )
    }

    private fun showPageMenu() {
        val state = model.state.value
        val items = mutableListOf(
            PmAnchoredMenuItem(
                title = getString(R.string.download_management_edit),
                iconRes = R.drawable.ic_edit_24,
                enabled = state.visibleTasks(state.page).isNotEmpty(),
                onClick = ::enterEditing,
            ),
        )
        if (state.page == 0) {
            items += PmAnchoredMenuItem(
                title = getString(R.string.download_ui_pause_all),
                iconRes = R.drawable.ic_pause_24,
                enabled = state.activeSummary.canPauseAny,
                onClick = ::pauseAllTasks,
            )
            items += PmAnchoredMenuItem(
                title = getString(R.string.download_ui_resume_all),
                iconRes = R.drawable.ic_play_24,
                enabled = state.activeSummary.canResumeAny,
                onClick = ::resumeAllTasks,
            )
        } else {
            items += PmAnchoredMenuItem(
                title = getString(R.string.download_ui_clear_all),
                iconRes = R.drawable.ic_delete_24,
                enabled = state.completedCount > 0,
                danger = true,
                onClick = {
                    showDeleteConfirmation {
                        repository.tasks.value.filter { it.status.isTerminal }.map { it.id }.toSet()
                    }
                },
            )
        }
        items += PmAnchoredMenuItem(
            title = getString(R.string.download_ui_settings),
            iconRes = R.drawable.ic_settings_24,
            onClick = { DownloadSettingsActivity.start(this) },
        )
        dismissAnchoredMenus()
        popup = PmAnchoredMenu.show(
            anchor = binding.moreButton,
            items = items,
            onDismiss = { popup = null },
        )
    }

    private fun pauseAllTasks() {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { coordinator.pauseAll() }
            PmMessage.info(this@DownloadManagementActivity, getString(R.string.download_ui_paused, count))
        }
    }

    private fun resumeAllTasks() {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { coordinator.resumeAll() }
            PmMessage.info(this@DownloadManagementActivity, getString(R.string.download_ui_resumed, count))
        }
    }

    private fun playAllCompleted() {
        if (listenTogether.state.value.enabled) {
            PmMessage.warning(this, R.string.listen_together_local_unsupported)
            return
        }
        val candidates = model.state.value.visibleTasks(1)
        if (candidates.isEmpty()) return
        playAllJob?.cancel()
        playAllJob = lifecycleScope.launch {
            val queue = withContext(Dispatchers.IO) {
                val playableTasks = candidates.filter { task ->
                    if (task.status != DownloadTaskStatus.COMPLETED) return@filter false
                    val ref = task.finalReference
                    !ref.isNullOrBlank() &&
                        DownloadTaskAvailability.stat(applicationContext, task).availability ==
                        DownloadArtifactAvailability.AVAILABLE
                }
                playableTasks.mapIndexed { index, task ->
                    val ref = requireNotNull(task.finalReference)
                    val cover = if (index == 0) {
                        runCatching { AudioEmbeddedArtReader.readEmbeddedCoverBytes(applicationContext, ref) }.getOrNull()
                    } else {
                        null
                    }
                    SongInfo(
                        id = ref,
                        type = SongType.LOCAL,
                        name = task.title.ifBlank { task.fileName.orEmpty().ifBlank { getString(R.string.download_management_unknown_song) } },
                        artist = task.artist.ifBlank { getString(R.string.download_management_unknown_artist) },
                        coverUrl = SongCoverUrl.getRemoteCover(task.source.name.lowercase(), task.coverUrl, SongCoverUrl.SIZE_SMALL),
                        album = task.album,
                        embeddedCoverArt = cover,
                    )
                }
            }
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            if (queue.isEmpty()) {
                PmMessage.warning(this@DownloadManagementActivity, R.string.download_ui_file_unplayable)
                return@launch
            }
            musicController.setPlayListLazy(queue, startIndex = 0, sourceId = "download_management")
        }
    }

    fun dismissAnchoredMenus() {
        operationsMenuOpen = false
        popup?.dismissImmediate()
        popup = null
        if (::binding.isInitialized && model.state.value.editing) {
            renderBatchBottomBar(model.state.value)
        }
    }

    private fun waitForTaskSnapshot(anchor: View, action: () -> Unit): Boolean {
        if (repository.hasTaskSnapshot) return false
        initialTaskAction?.cancel()
        initialTaskAction = lifecycleScope.launch {
            try {
                repository.awaitTaskSnapshot()
                if (anchor.isAttachedToWindow && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@DownloadManagementActivity, R.string.download_ui_file_unplayable)
            }
        }
        return true
    }

    fun onDownloadTaskClick(anchor: View, id: String) {
        if (waitForTaskSnapshot(anchor) { onDownloadTaskClick(anchor, id) }) return
        val task = repository.find(id) ?: return
        when {
            task.status.canPause -> coordinator.pause(id)
            task.status.canResume -> lifecycleScope.launch {
                if (!withContext(Dispatchers.IO) { coordinator.resume(id) }) {
                    PmMessage.warning(
                        this@DownloadManagementActivity,
                        repository.find(id)?.pauseReason ?: getString(R.string.download_ui_resume_failed),
                    )
                }
            }
            task.status == DownloadTaskStatus.SAVE_FAILED -> showSaveOptions(task)
            task.status == DownloadTaskStatus.COMPLETED -> withTaskFile(id) { latest, file ->
                if (file.readable && latest.finalReference == file.song.id) {
                    playLocal(latest, file)
                } else {
                    showTaskAnchoredMenuIfValid(anchor, latest, file)
                }
            }
            task.status.isTerminal -> showTaskMenu(anchor, id)
        }
    }

    fun onDownloadTaskTrailingClick(anchor: View, id: String) {
        if (waitForTaskSnapshot(anchor) { onDownloadTaskTrailingClick(anchor, id) }) return
        val task = repository.find(id) ?: return
        if (task.status.isTerminal) {
            showTaskMenu(anchor, id)
            return
        }
        if (task.status == DownloadTaskStatus.SAVE_FAILED) {
            showSaveOptions(task)
            return
        }
        if (task.status == DownloadTaskStatus.PROCESSING || actionDialog?.isShowing == true) return
        actionDialog = PmMinimalDialog.Builder(this)
            .setTitle(getString(R.string.download_queue_cancel_title))
            .setMessage(getString(R.string.download_queue_cancel_message))
            .setCancelButton()
            .setConfirmButton(getString(R.string.download_queue_cancel_action)) { repository.cancelTask(id) }
            .show()
    }

    private fun withTaskFile(id: String, action: (DownloadTask, DownloadTaskFileInfo) -> Unit) {
        if (actionJob?.isActive == true || actionDialog?.isShowing == true) return
        actionJob = lifecycleScope.launch {
            try {
                val task = repository.find(id) ?: return@launch
                val file = DownloadTaskFileReader.read(applicationContext, task).let { info ->
                    val pending = withContext(Dispatchers.IO) { repository.retiredSaveArtifacts(task) }
                    val legacySource = task.targetPath?.takeIf { task.usesStaging }?.let { "$it.part" }
                    val warnings = listOfNotNull(
                        info.error,
                        pending.takeIf { it.isNotEmpty() }?.let { getString(R.string.download_storage_retired_artifacts, it.size) },
                        legacySource?.let { getString(R.string.download_storage_legacy_part_pending, it) },
                    )
                    info.copy(error = warnings.joinToString("\n").ifBlank { null })
                }
                val latest = repository.find(id) ?: return@launch
                if (
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                    latest.status != task.status ||
                    latest.attemptGeneration != task.attemptGeneration
                ) return@launch
                action(latest, file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.error(this@DownloadManagementActivity, R.string.download_ui_operation_failed)
            }
        }
    }

    private fun showTaskMenu(anchor: View, id: String) = withTaskFile(id) { task, file ->
        showTaskAnchoredMenuIfValid(anchor, task, file)
    }

    private fun showTaskAnchoredMenuIfValid(anchor: View, task: DownloadTask, file: DownloadTaskFileInfo) {
        if (model.state.value.editing) return
        val effectiveAnchor = if (
            anchor.isAttachedToWindow &&
            anchor.getTag(R.id.tag_download_task_id) == task.id
        ) {
            anchor
        } else {
            return
        }
        dismissAnchoredMenus()
        popup = DownloadTaskActionMenu.showAnchored(
            anchor = effectiveAnchor,
            task = task,
            file = file,
            onPlay = { withTaskFile(task.id) { latest, fresh -> playLocal(latest, fresh) } },
            onRepair = { repair(setOf(task.id)) },
            onDetails = {
                withTaskFile(task.id) { latest, fresh ->
                    actionDialog = DownloadTaskDetailDialog.show(this, latest, fresh)
                }
            },
            onDelete = { showDeleteConfirmation { setOf(task.id) } },
            onRetry = { retry(task.id) },
            onCleanup = if (task.usesStaging && task.status.isTerminal) {
                { retryCleanup(task.id) }
            } else {
                null
            },
            onDismiss = { popup = null },
        )
    }

    private fun playLocal(task: DownloadTask, file: DownloadTaskFileInfo) {
        if (listenTogether.state.value.enabled) {
            PmMessage.warning(this, R.string.listen_together_local_unsupported)
            return
        }
        if (task.status != DownloadTaskStatus.COMPLETED || !file.readable || task.finalReference != file.song.id) {
            PmMessage.warning(this, R.string.download_ui_file_unplayable)
            return
        }
        musicController.play(file.song)
    }

    private fun showSaveOptions(task: DownloadTask) {
        if (saveTargetBusy || actionDialog?.isShowing == true || task.status != DownloadTaskStatus.SAVE_FAILED) return
        dismissAnchoredMenus()
        actionDialog = DownloadTaskActionMenu.showSaveFailedSheet(
            activity = this,
            task = task,
            onRetrySave = { retry(task.id) },
            onUseCurrentDir = { changeSaveTarget(task.id) { DownloadPathManager.getDestination(applicationContext) } },
            onUseDefaultDir = { changeSaveTarget(task.id) { DownloadDestination.MediaStoreDefault } },
            onChooseFolder = {
                saveTargetTaskId = task.id
                saveTargetPicker.launch(DownloadDestinationPreferences.treePicker())
            },
            onDetails = {
                withTaskFile(task.id) { latest, fresh ->
                    actionDialog = DownloadTaskDetailDialog.show(this, latest, fresh)
                }
            },
            onCancelTask = {
                actionDialog = PmMinimalDialog.Builder(this)
                    .setTitle(getString(R.string.download_queue_cancel_title))
                    .setMessage(getString(R.string.download_queue_cancel_message))
                    .setCancelButton()
                    .setConfirmButton(getString(R.string.download_queue_cancel_action)) { repository.cancelTask(task.id) }
                    .show()
            },
        )
    }

    private fun changeSaveTarget(id: String, select: () -> DownloadDestination) {
        if (saveTargetBusy) return
        saveTargetBusy = true
        lifecycleScope.launch {
            try {
                val destination = withContext(Dispatchers.IO) { select() }
                val result = withContext(Dispatchers.IO) { coordinator.retrySaveAt(id, destination) }
                when (result) {
                    SaveTargetRetryResult.QUEUED ->
                        PmMessage.success(this@DownloadManagementActivity, R.string.download_storage_retry_queued)
                    SaveTargetRetryResult.QUEUED_WITH_PENDING_CLEANUP ->
                        PmMessage.warning(this@DownloadManagementActivity, R.string.download_storage_old_cleanup_pending)
                    SaveTargetRetryResult.FAILED ->
                        PmMessage.warning(this@DownloadManagementActivity, R.string.download_storage_target_failed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@DownloadManagementActivity, R.string.download_storage_target_failed)
            } finally {
                saveTargetBusy = false
            }
        }
    }

    private fun retryCleanup(id: String) {
        lifecycleScope.launch {
            if (coordinator.retryCleanup(id)) {
                PmMessage.success(this@DownloadManagementActivity, R.string.download_storage_cleanup_done)
            } else {
                PmMessage.warning(this@DownloadManagementActivity, R.string.download_storage_cleanup_pending)
            }
        }
    }

    private fun retry(id: String) {
        lifecycleScope.launch {
            try {
                val task = repository.find(id) ?: return@launch
                val result = withContext(Dispatchers.IO) { coordinator.retry(task) }
                if (result.failedKeys.isNotEmpty()) {
                    PmMessage.warning(this@DownloadManagementActivity, R.string.download_ui_resume_failed)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.error(this@DownloadManagementActivity, R.string.download_ui_operation_failed)
            }
        }
    }

    private fun repair(ids: Set<String>) {
        if (ids.isEmpty()) return
        lifecycleScope.launch {
            try {
                val result = repairer.repairSelected(ids)
                PmMessage.show(
                    this@DownloadManagementActivity,
                    if (result.failed > 0) MessageType.WARNING else MessageType.SUCCESS,
                    getString(R.string.download_management_repair_summary, result.success, result.skipped, result.failed),
                    2500L,
                    null,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.error(this@DownloadManagementActivity, R.string.download_ui_operation_failed)
            }
        }
    }

    private fun showDeleteConfirmation(idsProvider: () -> Set<String>) {
        if (idsProvider().isEmpty() || actionDialog?.isShowing == true) return
        val content = layoutInflater.inflate(R.layout.dialog_local_music_delete_confirm, null, false)
        val check = content.findViewById<MaterialCheckBox>(R.id.deleteOriginalFileCheckBox)
        val message = content.findViewById<TextView>(R.id.deleteConfirmMessage)
        check.setText(R.string.download_management_delete_files)
        check.isChecked = false
        message.text = getString(R.string.download_management_confirm_delete, idsProvider().size)
        var previewJob: Job? = null
        val dialog = PmSlotDialog.Builder(this)
            .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitleText).setText(R.string.cache_confirm_title)
            }
            .setContentView(content)
            .setCancelButton()
            .setConfirmButton(textColor = getColor(R.color.pm_dialog_danger)) {
                val ids = idsProvider().toSet()
                previewJob?.cancel()
                lifecycleScope.launch {
                    try {
                        val result = deletion.execute(ids, check.isChecked)
                        if (result.failedCount == 0 && result.skippedInUseCount == 0) model.edit(false)
                        PmMessage.show(
                            this@DownloadManagementActivity,
                            if (result.failedCount > 0 || result.skippedInUseCount > 0) MessageType.WARNING else MessageType.SUCCESS,
                            getString(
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
                        PmMessage.error(this@DownloadManagementActivity, R.string.download_management_delete_failed)
                    }
                }
            }
            .show()
        actionDialog = dialog
        previewJob = lifecycleScope.launch {
            repository.tasks.map { idsProvider().toSet() }.distinctUntilChanged().collectLatest { ids ->
                val preview = deletion.preview(ids)
                if (dialog.isShowing) {
                    message.text = getString(
                        R.string.download_ui_delete_preview,
                        preview.count,
                        android.text.format.Formatter.formatShortFileSize(this@DownloadManagementActivity, preview.totalBytes),
                    )
                }
            }
        }
        dialog.setOnDismissListener { previewJob.cancel() }
    }

    private fun applyMiniPlayerInsets() = with(binding) {
        val safeBottom = navigationBarBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            bottomMargin = safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        }
        val listBottom = if (miniPlayerHost.isVisible) {
            safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_height) + 8.dp
        } else {
            16.dp
        }
        _listBottomPaddingFlow.value = listBottom
    }

    private fun hideKeyboard() {
        currentFocus?.let { view ->
            PmImeActions.hide(view, clearFocus = true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("save_target_task_id", saveTargetTaskId)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        dismissAnchoredMenus()
        super.onPause()
    }

    override fun onDestroy() {
        actionJob?.cancel()
        playAllJob?.cancel()
        actionDialog?.dismiss()
        dismissAnchoredMenus()
        miniPlayer?.onDestroy()
        tabMotion?.dispose()
        searchMotion.dispose()
        binding.taskPager.unregisterOnPageChangeCallback(pageCallback)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }

    private val Int.dp get() = (this * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val EXTRA_SHOW_COMPLETED = "cn.partialy.pm.extra.SHOW_COMPLETED_DOWNLOADS"

        fun start(context: Context, showCompleted: Boolean = false) {
            AppActivityTransitions.startMiniPlayerPage(
                context,
                Intent(context, DownloadManagementActivity::class.java).putExtra(EXTRA_SHOW_COMPLETED, showCompleted),
            )
        }
    }
}
