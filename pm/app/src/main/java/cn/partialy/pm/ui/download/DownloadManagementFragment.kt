package cn.partialy.pm.ui.download

import android.app.Activity
import android.app.Dialog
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
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.DownloadSettingsFragment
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
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.message.MessageType
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageHost
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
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

/**
 * 下载管理 Fragment（同时支持 MainActivity 二级共享宿主与薄壳 Activity 独立承载）。
 */
@AndroidEntryPoint
class DownloadManagementFragment : Fragment(), PmSecondaryPageFragment, DownloadTaskPageHost {

    @Inject lateinit var repository: DownloadTaskRepository
    @Inject lateinit var coordinator: DownloadQueueCoordinator
    @Inject lateinit var repairer: AudioMetadataRepairer
    @Inject lateinit var deletion: DeleteDownloadTasksUseCase
    @Inject lateinit var listenTogether: ListenTogetherManager
    @Inject override lateinit var musicController: MusicController

    private val model: DownloadManagementViewModel by viewModels()

    private var _binding: ActivityDownloadManagementBinding? = null
    private val binding get() = checkNotNull(_binding)

    private var searchMotion: PmSearchExpandController? = null
    private var miniPlayer: HomeMiniPlayerBinder? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var imeBindingHandle: PmImeBindingHandle? = null
    private var tabMotion: PmAnimatedTextTabs? = null
    private var tabLabels: List<TextView> = emptyList()
    private var renderedTabCounts: Pair<Int, Int>? = null
    private var lastRenderedEditing: Boolean? = null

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
    private var externalBottomInsetPx = 0
    private var steadyExtraImePx = 0
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(hostedInMain)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val _listBottomPaddingFlow = MutableStateFlow(0)
    override val listBottomPaddingFlow: StateFlow<Int> = _listBottomPaddingFlow.asStateFlow()

    private val hostedInMain: Boolean
        get() = arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, false) == true

    private val secondaryHost: PmSecondaryPageHost?
        get() = context?.findSecondaryPageHost()

    private val useSharedMiniPlayer: Boolean
        get() = hostedInMain && secondaryHost != null

    private val saveTargetPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = saveTargetTaskId
        saveTargetTaskId = null
        val data = result.data
        val uri = data?.data
        val appContext = context?.applicationContext ?: return@registerForActivityResult
        if (result.resultCode != Activity.RESULT_OK || id == null || uri == null) return@registerForActivityResult
        changeSaveTarget(id) { DownloadDestinationPreferences.authorize(appContext, uri, data.flags) }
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

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityDownloadManagementBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val hostActivity = requireActivity()
        val sharedMini = useSharedMiniPlayer

        if (savedInstanceState == null && arguments?.getBoolean(ARG_SHOW_COMPLETED, false) == true) {
            model.selectPage(1)
        }
        saveTargetTaskId = savedInstanceState?.getString(STATE_SAVE_TARGET_TASK_ID)
        baseActionBarPaddingBottom = binding.actionSurface.paddingBottom
        renderedTabCounts = null
        lastRenderedEditing = null

        searchMotion = PmSearchExpandController(binding.completedSearchBarLayout)
        if (sharedMini) {
            binding.miniPlayerHost.isVisible = false
        } else {
            miniPlayer = HomeMiniPlayerBinder(hostActivity as BaseActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
            miniPlayerLift = MiniPlayerImeLiftApplier(
                binding.homeMiniPlayer.root,
                binding.homeMiniPlayer.miniPlayerGlassView,
            )
        }

        bindImeForEditingState(model.state.value.editing)

        setupPrimaryTabs()
        binding.taskPager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount() = 2
            override fun createFragment(position: Int): Fragment = DownloadTaskPageFragment.create(position)
        }
        binding.taskPager.setCurrentItem(model.selectedPage, false)
        binding.taskPager.registerOnPageChangeCallback(pageCallback)

        installControls()
        if (hostedInMain) {
            applySystemBarAppearance()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.state.collect { state ->
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "state",
                            fragment = this@DownloadManagementFragment,
                            host = secondaryHost,
                            markReady = true,
                        ) {
                            if (_binding != null) render(state)
                        }
                    }
                }
                if (sharedMini) {
                    val host = secondaryHost ?: return@repeatOnLifecycle
                    launch {
                        host.secondaryBottomContentInsetFlow.collectLatest { inset ->
                            externalBottomInsetPx = inset
                            applyMiniPlayerInsets()
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_SAVE_TARGET_TASK_ID, saveTargetTaskId)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        dismissAnchoredMenus()
        super.onPause()
    }

    override fun onSecondaryBackPressed(): Boolean = handleBackInternal()

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        if (isForeground) {
            applySystemBarAppearance()
        } else {
            dismissAnchoredMenus()
            hideKeyboard()
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val b = _binding ?: return
        val hostActivity = activity ?: return
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(hostActivity.window, b.root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        dismissAnchoredMenus()
        hideKeyboard()
        if (useSharedMiniPlayer) {
            secondaryHost?.setSecondaryMiniPlayerSuppressed(this, false)
            secondaryHost?.closeSecondaryPage(this)
            return
        }
        activity?.finish()
    }

    private fun setupPrimaryTabs() {
        val b = binding
        val ctx = requireContext()
        b.primaryTabs.removeAllViews()
        val activeLabel = addPrimaryTab(getString(R.string.download_management_downloading_tab)) {
            if (!model.state.value.editing) _binding?.taskPager?.setCurrentItem(0, true)
        }
        val completedLabel = addPrimaryTab(getString(R.string.download_management_completed_tab)) {
            if (!model.state.value.editing) _binding?.taskPager?.setCurrentItem(1, true)
        }
        tabLabels = listOf(activeLabel, completedLabel)
        tabMotion = PmAnimatedTextTabs(
            strip = b.primaryTabs,
            items = tabLabels.map { it.parent as View },
            labels = tabLabels,
            selectedColor = ContextCompat.getColor(ctx, R.color.search_text_primary),
            normalColor = ContextCompat.getColor(ctx, R.color.search_text_tertiary),
            normalScale = 16.5f / 20f,
            indicatorWidth = 20.dp,
            indicatorHeight = 3.dp,
            indicatorBottom = 3.dp,
            indicator = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF38BDF8.toInt(), ContextCompat.getColor(ctx, R.color.blue_selected)),
            ).apply { cornerRadius = 2.dp.toFloat() },
            updateWeight = true,
        ).also { it.setProgress(model.state.value.page.toFloat()) }
    }

    private fun addPrimaryTab(title: String, onSelect: () -> Unit): TextView {
        val ctx = requireContext()
        val container = FrameLayout(ctx).apply {
            minimumWidth = 64.dp
            isFocusable = true
            setBackgroundResource(
                TypedValue().also {
                    ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
                }.resourceId,
            )
            setOnClickListener { onSelect() }
        }
        val label = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.search_text_primary))
            setPadding(5.dp, 0, 5.dp, 4.dp)
            text = title
        }
        container.addView(label, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        binding.primaryTabs.addView(container, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = 8.dp })
        return label
    }

    private fun updateTabCounts(activeCount: Int, completedCount: Int) {
        val ctx = context ?: return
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
                setSpan(ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.search_text_secondary)), title.length, length, 0)
            }
            label.minWidth = 0
            label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            label.minWidth = label.measuredWidth
        }
    }

    private fun installControls() = with(binding) {
        backButton.setOnClickListener { if (!handleBackInternal()) closePage() }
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

        completedSearchButton.setOnClickListener { toggleSearch(!model.state.value.searchOpen) }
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

    private fun handleBackInternal(): Boolean {
        val state = model.state.value
        return when {
            popup?.isShowing == true -> {
                dismissAnchoredMenus()
                true
            }
            state.editing -> {
                exitEditing()
                true
            }
            state.page == 1 && state.searchOpen -> {
                toggleSearch(false)
                true
            }
            else -> false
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
            _binding?.searchInput?.let(PmImeActions::showPost)
        }
    }

    private fun render(state: DownloadManagementState) {
        val b = _binding ?: return
        val ctx = context ?: return
        if (state.page != model.selectedPage) return
        if (state.sections != null) updateTabCounts(state.activeCount, state.completedCount)
        if (b.taskPager.currentItem != state.page) {
            b.taskPager.setCurrentItem(state.page, false)
        }
        if (b.taskPager.scrollState == ViewPager2.SCROLL_STATE_IDLE) {
            tabMotion?.setProgress(state.page.toFloat())
        }

        b.taskPager.isUserInputEnabled = !state.editing
        b.primaryTabs.isVisible = !state.editing
        b.editHeaderWrap.isVisible = state.editing
        b.moreButton.isVisible = !state.editing
        b.doneButton.isVisible = state.editing
        b.backButton.setImageResource(if (state.editing) R.drawable.ic_close_24dp else R.drawable.ic_chevron_left_24)

        if (state.editing) {
            b.editTitleTextView.setText(
                if (state.page == 0) R.string.download_ui_edit_downloading_title
                else R.string.download_ui_edit_completed_title,
            )
            val selectedCount = state.selection.size
            b.selectedCountTextView.text = getString(R.string.download_management_selected_count, selectedCount)
            if (selectedCount > 0) {
                b.selectedCountTextView.setBackgroundResource(R.drawable.bg_pm_batch_counter_active)
                b.selectedCountTextView.setTextColor(ContextCompat.getColor(ctx, R.color.search_brand))
            } else {
                b.selectedCountTextView.background = null
                b.selectedCountTextView.setTextColor(ContextCompat.getColor(ctx, R.color.search_text_secondary))
            }
        }

        val summary = state.activeSummary
        val showQueueSubbar = !state.editing && state.page == 0 && summary.total > 0
        b.queueSubbar.isVisible = showQueueSubbar
        if (showQueueSubbar) {
            renderQueueSubbar(summary)
        }

        val showCompletedToolbar = !state.editing && state.page == 1
        b.completedToolbar.isVisible = showCompletedToolbar
        if (showCompletedToolbar) {
            val hasPlayableCandidate = state.playableCandidateCount > 0
            b.playAllArea.isEnabled = hasPlayableCandidate
            b.playAllArea.alpha = if (hasPlayableCandidate) 1f else 0.42f

            val hasCompletedItems = state.completedCount > 0
            b.completedBatchButton.isEnabled = hasCompletedItems
            b.completedBatchButton.alpha = if (hasCompletedItems) 1f else 0.36f

            b.completedSearchButton.isEnabled = hasCompletedItems || state.query.isNotEmpty()
            b.completedSearchButton.alpha = if (b.completedSearchButton.isEnabled) 1f else 0.36f
            b.completedSearchButton.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, if (state.searchOpen) R.color.search_brand else R.color.search_text_secondary),
            )
        }

        val showSearch = state.page == 1 && (state.searchOpen || (state.editing && state.completedCount > 0))
        searchMotion?.show(showSearch, animate = !state.editing)
        b.searchCancelButton.isVisible = !state.editing
        b.clearSearchButton.isVisible = state.query.isNotEmpty()
        if (b.searchInput.text?.toString() != state.query) {
            renderingSearch = true
            b.searchInput.setText(state.query)
            b.searchInput.setSelection(state.query.length)
            renderingSearch = false
        }

        b.actionSurface.isVisible = state.editing
        val editingChanged = lastRenderedEditing != state.editing
        lastRenderedEditing = state.editing
        if (editingChanged) {
            bindImeForEditingState(state.editing)
        }
        if (useSharedMiniPlayer) {
            b.miniPlayerHost.isVisible = false
            secondaryHost?.setSecondaryMiniPlayerSuppressed(this, state.editing)
            if (editingChanged) applyMiniPlayerInsets()
        } else {
            val showMiniPlayer = !state.editing
            if (b.miniPlayerHost.isVisible != showMiniPlayer) {
                b.miniPlayerHost.isVisible = showMiniPlayer
                applyMiniPlayerInsets()
            }
        }

        if (state.editing) {
            renderBatchBottomBar(state)
        } else if (operationsMenuOpen) {
            dismissAnchoredMenus()
        }
    }

    private fun renderQueueSubbar(summary: DownloadActiveQueueSummary) {
        val b = _binding ?: return
        val ctx = context ?: return
        val parts = buildList {
            if (summary.runningCount > 0) add(getString(R.string.download_ui_summary_running, summary.runningCount))
            if (summary.queuedCount > 0) add(getString(R.string.download_ui_summary_queued, summary.queuedCount))
            if (summary.pausedCount > 0) add(getString(R.string.download_ui_summary_paused, summary.pausedCount))
            if (summary.saveFailedCount > 0) add(getString(R.string.download_ui_summary_save_failed, summary.saveFailedCount))
        }
        b.queueSummaryTextView.text = if (parts.isNotEmpty()) {
            parts.joinToString(" · ")
        } else {
            getString(R.string.download_ui_summary_total, summary.total)
        }

        val dotColor = when {
            summary.runningCount > 0 -> R.color.download_dot_active
            summary.saveFailedCount > 0 -> R.color.download_dot_error
            else -> R.color.download_dot_paused
        }
        b.queueLiveDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ContextCompat.getColor(ctx, dotColor))
        }

        when {
            summary.canPauseAny -> {
                b.queueToggleAllButton.isEnabled = true
                b.queueToggleAllButton.alpha = 1f
                b.queueToggleAllIcon.setImageResource(R.drawable.ic_pause_24)
                b.queueToggleAllLabel.setText(R.string.download_ui_pause_all)
            }
            summary.canResumeAny -> {
                b.queueToggleAllButton.isEnabled = true
                b.queueToggleAllButton.alpha = 1f
                b.queueToggleAllIcon.setImageResource(R.drawable.ic_play_24)
                b.queueToggleAllLabel.setText(R.string.download_ui_resume_all)
            }
            else -> {
                b.queueToggleAllButton.isEnabled = false
                b.queueToggleAllButton.alpha = 0.38f
                b.queueToggleAllIcon.setImageResource(R.drawable.ic_pause_24)
                b.queueToggleAllLabel.setText(R.string.download_ui_pause_all)
            }
        }
    }

    private fun renderBatchBottomBar(state: DownloadManagementState) {
        val b = _binding ?: return
        val ctx = context ?: return
        val hasVisible = state.visibleTasks(state.page).isNotEmpty()
        val selectedCount = state.selection.size
        b.selectAllAction.isEnabled = hasVisible
        b.selectAllAction.alpha = if (hasVisible) 1f else 0.38f
        b.invertAction.isEnabled = hasVisible
        b.invertAction.alpha = if (hasVisible) 1f else 0.38f

        val thirdEnabled = selectedCount > 0
        b.thirdAction.isEnabled = thirdEnabled
        b.thirdAction.alpha = if (thirdEnabled) 1f else 0.38f
        if (!thirdEnabled && operationsMenuOpen) {
            dismissAnchoredMenus()
        }

        if (state.page == 0) {
            b.thirdAction.setBackgroundResource(R.drawable.bg_pm_batch_bottom_action)
            val dangerColor = ContextCompat.getColor(ctx, R.color.pm_batch_danger)
            b.thirdActionIcon.setImageResource(R.drawable.ic_delete_24)
            b.thirdActionIcon.imageTintList = ColorStateList.valueOf(dangerColor)
            b.thirdActionLabel.setTextColor(dangerColor)
            b.thirdActionLabel.text = if (selectedCount > 0) {
                getString(R.string.pm_batch_action_delete_count, selectedCount)
            } else {
                getString(R.string.pm_batch_action_delete)
            }
            b.thirdActionBadge.isVisible = false
        } else {
            b.thirdAction.setBackgroundResource(
                if (operationsMenuOpen) R.drawable.bg_pm_batch_bottom_action_open
                else R.drawable.bg_pm_batch_bottom_action,
            )
            val tint = ContextCompat.getColor(
                ctx,
                if (operationsMenuOpen) R.color.search_brand else R.color.search_text_primary,
            )
            b.thirdActionIcon.setImageResource(R.drawable.ic_batch_operations_24)
            b.thirdActionIcon.imageTintList = ColorStateList.valueOf(tint)
            b.thirdActionLabel.setTextColor(tint)
            b.thirdActionLabel.setText(R.string.pm_batch_action_operations)
            b.thirdActionBadge.isVisible = selectedCount > 0
            if (selectedCount > 0) {
                b.thirdActionBadge.text = selectedCount.toString()
            }
        }
    }

    private fun onBatchThirdActionClick() {
        val b = _binding ?: return
        val state = model.state.value
        if (state.selection.isEmpty()) return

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
            anchor = b.thirdAction,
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
                if (isAdded && _binding != null && model.state.value.editing) {
                    renderBatchBottomBar(model.state.value)
                }
            },
        )
    }

    private fun showPageMenu() {
        val b = _binding ?: return
        val host = activity ?: return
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
            onClick = { DownloadSettingsFragment.start(host) },
        )
        dismissAnchoredMenus()
        popup = PmAnchoredMenu.show(
            anchor = b.moreButton,
            items = items,
            onDismiss = { popup = null },
        )
    }

    private fun pauseAllTasks() {
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { coordinator.pauseAll() }
            activity?.let { PmMessage.info(it, getString(R.string.download_ui_paused, count)) }
        }
    }

    private fun resumeAllTasks() {
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { coordinator.resumeAll() }
            activity?.let { PmMessage.info(it, getString(R.string.download_ui_resumed, count)) }
        }
    }

    private fun playAllCompleted() {
        val host = activity ?: return
        if (listenTogether.state.value.enabled) {
            PmMessage.warning(host, R.string.listen_together_local_unsupported)
            return
        }
        val candidates = model.state.value.visibleTasks(1)
        if (candidates.isEmpty()) return
        val appContext = host.applicationContext
        playAllJob?.cancel()
        playAllJob = viewLifecycleOwner.lifecycleScope.launch {
            val queue = withContext(Dispatchers.IO) {
                val playableTasks = candidates.filter { task ->
                    if (task.status != DownloadTaskStatus.COMPLETED) return@filter false
                    val ref = task.finalReference
                    !ref.isNullOrBlank() &&
                        DownloadTaskAvailability.stat(appContext, task).availability ==
                        DownloadArtifactAvailability.AVAILABLE
                }
                playableTasks.mapIndexed { index, task ->
                    val ref = requireNotNull(task.finalReference)
                    val cover = if (index == 0) {
                        runCatching { AudioEmbeddedArtReader.readEmbeddedCoverBytes(appContext, ref) }.getOrNull()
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
            if (!viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            if (queue.isEmpty()) {
                activity?.let { PmMessage.warning(it, R.string.download_ui_file_unplayable) }
                return@launch
            }
            musicController.setPlayListLazy(queue, startIndex = 0, sourceId = "download_management")
        }
    }

    override fun dismissAnchoredMenus() {
        operationsMenuOpen = false
        popup?.dismissImmediate()
        popup = null
        if (_binding != null && model.state.value.editing) {
            renderBatchBottomBar(model.state.value)
        }
    }

    private fun waitForTaskSnapshot(anchor: View, action: () -> Unit): Boolean {
        if (repository.hasTaskSnapshot) return false
        initialTaskAction?.cancel()
        initialTaskAction = viewLifecycleOwner.lifecycleScope.launch {
            try {
                repository.awaitTaskSnapshot()
                if (anchor.isAttachedToWindow && viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    action()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                activity?.let { PmMessage.warning(it, R.string.download_ui_file_unplayable) }
            }
        }
        return true
    }

    override fun onDownloadTaskClick(anchor: View, id: String) {
        if (waitForTaskSnapshot(anchor) { onDownloadTaskClick(anchor, id) }) return
        val task = repository.find(id) ?: return
        when {
            task.status.canPause -> coordinator.pause(id)
            task.status.canResume -> viewLifecycleOwner.lifecycleScope.launch {
                if (!withContext(Dispatchers.IO) { coordinator.resume(id) }) {
                    activity?.let {
                        PmMessage.warning(it, repository.find(id)?.pauseReason ?: getString(R.string.download_ui_resume_failed))
                    }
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

    override fun onDownloadTaskTrailingClick(anchor: View, id: String) {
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
        val host = activity ?: return
        actionDialog = PmMinimalDialog.Builder(host)
            .setTitle(getString(R.string.download_queue_cancel_title))
            .setMessage(getString(R.string.download_queue_cancel_message))
            .setCancelButton()
            .setConfirmButton(getString(R.string.download_queue_cancel_action)) { repository.cancelTask(id) }
            .show()
    }

    private fun withTaskFile(id: String, action: (DownloadTask, DownloadTaskFileInfo) -> Unit) {
        if (actionJob?.isActive == true || actionDialog?.isShowing == true) return
        val appContext = context?.applicationContext ?: return
        actionJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val task = repository.find(id) ?: return@launch
                val file = DownloadTaskFileReader.read(appContext, task).let { info ->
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
                    !viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                    latest.status != task.status ||
                    latest.attemptGeneration != task.attemptGeneration
                ) return@launch
                action(latest, file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                activity?.let { PmMessage.error(it, R.string.download_ui_operation_failed) }
            }
        }
    }

    private fun showTaskMenu(anchor: View, id: String) = withTaskFile(id) { task, file ->
        showTaskAnchoredMenuIfValid(anchor, task, file)
    }

    private fun showTaskAnchoredMenuIfValid(anchor: View, task: DownloadTask, file: DownloadTaskFileInfo) {
        if (model.state.value.editing) return
        if (!anchor.isAttachedToWindow || anchor.getTag(R.id.tag_download_task_id) != task.id) return
        dismissAnchoredMenus()
        popup = DownloadTaskActionMenu.showAnchored(
            anchor = anchor,
            task = task,
            file = file,
            onPlay = { withTaskFile(task.id) { latest, fresh -> playLocal(latest, fresh) } },
            onRepair = { repair(setOf(task.id)) },
            onDetails = {
                withTaskFile(task.id) { latest, fresh ->
                    activity?.let { host ->
                        actionDialog = DownloadTaskDetailDialog.show(host, latest, fresh)
                    }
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
        val host = activity ?: return
        if (listenTogether.state.value.enabled) {
            PmMessage.warning(host, R.string.listen_together_local_unsupported)
            return
        }
        if (task.status != DownloadTaskStatus.COMPLETED || !file.readable || task.finalReference != file.song.id) {
            PmMessage.warning(host, R.string.download_ui_file_unplayable)
            return
        }
        musicController.play(file.song)
    }

    private fun showSaveOptions(task: DownloadTask) {
        val host = activity ?: return
        if (saveTargetBusy || actionDialog?.isShowing == true || task.status != DownloadTaskStatus.SAVE_FAILED) return
        val appContext = host.applicationContext
        dismissAnchoredMenus()
        actionDialog = DownloadTaskActionMenu.showSaveFailedSheet(
            activity = host,
            task = task,
            onRetrySave = { retry(task.id) },
            onUseCurrentDir = { changeSaveTarget(task.id) { DownloadPathManager.getDestination(appContext) } },
            onUseDefaultDir = { changeSaveTarget(task.id) { DownloadDestination.MediaStoreDefault } },
            onChooseFolder = {
                saveTargetTaskId = task.id
                saveTargetPicker.launch(DownloadDestinationPreferences.treePicker())
            },
            onDetails = {
                withTaskFile(task.id) { latest, fresh ->
                    activity?.let { liveHost ->
                        actionDialog = DownloadTaskDetailDialog.show(liveHost, latest, fresh)
                    }
                }
            },
            onCancelTask = {
                activity?.let { liveHost ->
                    actionDialog = PmMinimalDialog.Builder(liveHost)
                        .setTitle(getString(R.string.download_queue_cancel_title))
                        .setMessage(getString(R.string.download_queue_cancel_message))
                        .setCancelButton()
                        .setConfirmButton(getString(R.string.download_queue_cancel_action)) { repository.cancelTask(task.id) }
                        .show()
                }
            },
        )
    }

    private fun changeSaveTarget(id: String, select: () -> DownloadDestination) {
        if (saveTargetBusy) return
        saveTargetBusy = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val destination = withContext(Dispatchers.IO) { select() }
                val result = withContext(Dispatchers.IO) { coordinator.retrySaveAt(id, destination) }
                val host = activity ?: return@launch
                when (result) {
                    SaveTargetRetryResult.QUEUED ->
                        PmMessage.success(host, R.string.download_storage_retry_queued)
                    SaveTargetRetryResult.QUEUED_WITH_PENDING_CLEANUP ->
                        PmMessage.warning(host, R.string.download_storage_old_cleanup_pending)
                    SaveTargetRetryResult.FAILED ->
                        PmMessage.warning(host, R.string.download_storage_target_failed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                activity?.let { PmMessage.warning(it, R.string.download_storage_target_failed) }
            } finally {
                saveTargetBusy = false
            }
        }
    }

    private fun retryCleanup(id: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val done = coordinator.retryCleanup(id)
            activity?.let { host ->
                if (done) PmMessage.success(host, R.string.download_storage_cleanup_done)
                else PmMessage.warning(host, R.string.download_storage_cleanup_pending)
            }
        }
    }

    private fun retry(id: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val task = repository.find(id) ?: return@launch
                val result = withContext(Dispatchers.IO) { coordinator.retry(task) }
                if (result.failedKeys.isNotEmpty()) {
                    activity?.let { PmMessage.warning(it, R.string.download_ui_resume_failed) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                activity?.let { PmMessage.error(it, R.string.download_ui_operation_failed) }
            }
        }
    }

    private fun repair(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = repairer.repairSelected(ids)
                activity?.let { host ->
                    PmMessage.show(
                        host,
                        if (result.failed > 0) MessageType.WARNING else MessageType.SUCCESS,
                        getString(R.string.download_management_repair_summary, result.success, result.skipped, result.failed),
                        2500L,
                        null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                activity?.let { PmMessage.error(it, R.string.download_ui_operation_failed) }
            }
        }
    }

    private fun showDeleteConfirmation(idsProvider: () -> Set<String>) {
        val host = activity ?: return
        if (idsProvider().isEmpty() || actionDialog?.isShowing == true) return
        val content = layoutInflater.inflate(R.layout.dialog_local_music_delete_confirm, null, false)
        val check = content.findViewById<MaterialCheckBox>(R.id.deleteOriginalFileCheckBox)
        val message = content.findViewById<TextView>(R.id.deleteConfirmMessage)
        check.setText(R.string.download_management_delete_files)
        check.isChecked = false
        message.text = getString(R.string.download_management_confirm_delete, idsProvider().size)
        var previewJob: Job? = null
        val dialog = PmSlotDialog.Builder(host)
            .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitleText).setText(R.string.cache_confirm_title)
            }
            .setContentView(content)
            .setCancelButton()
            .setConfirmButton(textColor = ContextCompat.getColor(host, R.color.pm_dialog_danger)) {
                val ids = idsProvider().toSet()
                previewJob?.cancel()
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val result = deletion.execute(ids, check.isChecked)
                        if (result.failedCount == 0 && result.skippedInUseCount == 0) model.edit(false)
                        activity?.let { liveHost ->
                            PmMessage.show(
                                liveHost,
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
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        activity?.let { PmMessage.error(it, R.string.download_management_delete_failed) }
                    }
                }
            }
            .show()
        actionDialog = dialog
        previewJob = viewLifecycleOwner.lifecycleScope.launch {
            repository.tasks.map { idsProvider().toSet() }.distinctUntilChanged().collectLatest { ids ->
                val preview = deletion.preview(ids)
                val liveHost = activity ?: return@collectLatest
                if (dialog.isShowing) {
                    message.text = getString(
                        R.string.download_ui_delete_preview,
                        preview.count,
                        android.text.format.Formatter.formatShortFileSize(liveHost, preview.totalBytes),
                    )
                }
            }
        }
        dialog.setOnDismissListener { previewJob.cancel() }
    }

    private fun bindImeForEditingState(editing: Boolean) {
        val b = _binding ?: return
        val sharedMini = useSharedMiniPlayer
        val onBars: (androidx.core.graphics.Insets) -> Unit = onBars@{ insets ->
            val live = _binding ?: return@onBars
            live.downloadManagementStatusBarSpacer.updateLayoutParams { height = insets.top }
            navigationBarBottom = insets.bottom
            live.actionSurface.updatePadding(bottom = baseActionBarPaddingBottom + insets.bottom)
            applyMiniPlayerInsets()
        }
        if (editing) {
            miniPlayerLift?.reset()
            imeBindingHandle = b.downloadManagementRoot.bindImeInsets(
                windowMode = PmImeWindowMode.ROOT_IME_PADDING,
                paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
                strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
                targets = listOf(PmImeTarget(b.actionSurface)),
                onSystemBarsChanged = onBars,
            )
        } else {
            if (b.downloadManagementRoot.paddingBottom != 0) {
                b.downloadManagementRoot.updatePadding(bottom = 0)
            }
            imeBindingHandle = b.downloadManagementRoot.bindImeInsets(
                windowMode = PmImeWindowMode.OBSERVE_ONLY,
                paddingMode = PmImePaddingMode.NONE,
                strategy = if (sharedMini) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
                onSystemBarsChanged = onBars,
                onInsetsApplied = { _, ime ->
                    if (!sharedMini) {
                        miniPlayerLift?.onImeStateChanged(ime)
                        if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                            steadyExtraImePx = ime.targetExtraImePx
                            applyMiniPlayerInsets()
                        }
                    }
                },
                onFrameUpdate = { ime ->
                    if (!sharedMini) {
                        miniPlayerLift?.onImeStateChanged(ime)
                    }
                },
            )
        }
    }

    private fun applyMiniPlayerInsets() {
        val b = _binding ?: return
        val safeBottom = navigationBarBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        if (!useSharedMiniPlayer) {
            b.homeMiniPlayer.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
            }
        }
        val fallbackMiniBottom = safeBottom + resources.getDimensionPixelSize(R.dimen.home_mini_player_height) + 8.dp
        val listBottom = if (useSharedMiniPlayer) {
            if (!model.state.value.editing) {
                requireContext().resolveSecondaryListBottomPadding(externalBottomInsetPx, fallbackMiniBottom)
            } else {
                16.dp
            }
        } else {
            if (b.miniPlayerHost.isVisible) fallbackMiniBottom + steadyExtraImePx else 16.dp
        }
        _listBottomPaddingFlow.value = listBottom
    }

    private fun hideKeyboard() {
        activity?.currentFocus?.let { view ->
            PmImeActions.hide(view, clearFocus = true)
        }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        if (useSharedMiniPlayer) {
            secondaryHost?.setSecondaryMiniPlayerSuppressed(this, false)
        }
        miniPlayerLift?.reset()
        miniPlayerLift = null
        imeBindingHandle?.dispose()
        imeBindingHandle = null
        actionJob?.cancel()
        playAllJob?.cancel()
        initialTaskAction?.cancel()
        actionDialog?.dismiss()
        actionDialog = null
        dismissAnchoredMenus()
        miniPlayer?.onDestroy()
        miniPlayer = null
        tabMotion?.dispose()
        tabMotion = null
        searchMotion?.dispose()
        searchMotion = null
        _binding?.taskPager?.unregisterOnPageChangeCallback(pageCallback)
        _binding?.taskPager?.adapter = null
        tabLabels = emptyList()
        renderedTabCounts = null
        lastRenderedEditing = null
        super.onDestroyView()
        _binding = null
    }

    private val Int.dp get() = (this * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val ROUTE_TAG = "download_management"
        private const val ARG_SHOW_COMPLETED = "cn.partialy.pm.arg.SHOW_COMPLETED_DOWNLOADS"
        private const val STATE_SAVE_TARGET_TASK_ID = "save_target_task_id"

        fun newInstance(showCompleted: Boolean = false, hostedInMain: Boolean = false) = DownloadManagementFragment().apply {
            arguments = Bundle().apply {
                putBoolean(ARG_SHOW_COMPLETED, showCompleted)
                putBoolean(ARG_HOSTED_IN_MAIN_SECONDARY, hostedInMain)
            }
        }
    }
}
