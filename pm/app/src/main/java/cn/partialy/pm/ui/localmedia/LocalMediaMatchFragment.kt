package cn.partialy.pm.ui.localmedia

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetLocalMediaMatchHistoryBinding
import cn.partialy.pm.databinding.FragmentLocalMediaMatchBinding
import cn.partialy.pm.localmedia.LocalMediaItemState
import cn.partialy.pm.localmedia.LocalMediaJobProgress
import cn.partialy.pm.localmedia.LocalMediaJobState
import cn.partialy.pm.localmedia.LocalMediaMatchJob
import cn.partialy.pm.localmedia.LocalMediaMatchScheduler
import cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.ui.dialog.OptionPickerRows
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.localmain.LocalMainHost
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class LocalMediaMatchFragment : Fragment(R.layout.fragment_local_media_match), PmSecondaryPageFragment {
    @Inject lateinit var tasks: LocalMediaMatchTaskStore
    @Inject lateinit var scheduler: LocalMediaMatchScheduler
    @Inject lateinit var library: LocalMusicLibrarySource
    @Inject lateinit var search: SongSearchRepository
    @Inject lateinit var lyrics: LyricRepository

    private var binding: FragmentLocalMediaMatchBinding? = null
    private val b get() = checkNotNull(binding)
    private var activeDialog: Dialog? = null
    private var adapter: LocalMediaMatchTaskAdapter? = null
    private var jobId: String? = null
    private var filter = Filter.ALL
    private var count = 60
    private var refreshing: Job? = null
    private var busy = false
    private var totalFiltered = 0
    private var actionSignature: String? = null
    private var filterSegments: PmSegmentedControl? = null

    private enum class Filter(val label: String, val states: Set<LocalMediaItemState>) {
        ALL("全部", emptySet()),
        CONFIRM("待确认", setOf(LocalMediaItemState.WAITING_CONFIRMATION)),
        ERROR("异常", setOf(LocalMediaItemState.PARTIAL_SUCCESS, LocalMediaItemState.FAILED)),
        SUCCESS("成功", setOf(LocalMediaItemState.SUCCESS)),
        SKIPPED("跳过", setOf(LocalMediaItemState.SKIPPED)),
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        jobId = savedInstanceState?.getString(ARG_JOB) ?: arguments?.getString(ARG_JOB)
        filter = savedInstanceState?.getString("filter")?.let { runCatching { Filter.valueOf(it) }.getOrNull() } ?: Filter.ALL
        count = savedInstanceState?.getInt("count", 60) ?: 60
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val views = FragmentLocalMediaMatchBinding.bind(view)
        binding = views
        actionSignature = null
        val secondaryHost = requireContext().findSecondaryPageHost()
        val localHost = activity as? LocalMainHost
        val bottomInsets = secondaryHost?.secondaryBottomContentInsetFlow ?: localHost?.bottomContentInsetFlow
        val initialListBottom = views.taskList.paddingBottom
        var navigationBottom = 0

        fun applyBottomInset() {
            val minimum = bottomInsets?.value ?: 0
            val bottom = if (secondaryHost != null) {
                requireContext().resolveSecondaryListBottomPadding(minimum, navigationBottom)
            } else {
                maxOf(minimum, navigationBottom)
            }
            views.taskList.updatePadding(bottom = initialListBottom + bottom)
            views.emptyView.updatePadding(bottom = bottom)
        }

        views.content.applySystemBarsInsets { bars ->
            views.content.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            navigationBottom = bars.bottom
            applyBottomInset()
        }
        if (bottomInsets != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    bottomInsets.collect { applyBottomInset() }
                }
            }
        }

        // 顶栏按钮统一去涟漪 + 轻量弹簧按压反馈（对齐本地音乐页）
        AnchoredPressHelper.attach(b.backButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(b.historyButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        b.backButton.setOnClickListener { closePage() }
        b.historyButton.setOnClickListener { openHistorySheet() }

        buildFilterPills()

        val coverLoader = LocalCoverLoader(requireContext().applicationContext, viewLifecycleOwner.lifecycleScope)
        val taskAdapter = LocalMediaMatchTaskAdapter(coverLoader, ::openRow)
        adapter = taskAdapter
        b.taskList.layoutManager = LinearLayoutManager(requireContext())
        b.taskList.adapter = taskAdapter
        b.taskList.itemAnimator = null
        b.taskList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || count >= totalFiltered) return
                val lm = recyclerView.layoutManager as LinearLayoutManager
                if (lm.findLastVisibleItemPosition() >= taskAdapter.itemCount - 8) {
                    count = (count + 60).coerceAtMost(totalFiltered)
                    refresh()
                }
            }
        })

        b.summary.isVisible = false
        b.filterBar.isVisible = false
        b.loading.start()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                tasks.revision.collect {
                    refresh()
                    refreshing?.join()
                    delay(250)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding?.taskList?.applyAppearanceFromPrefs()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(ARG_JOB, jobId)
        outState.putString("filter", filter.name)
        outState.putInt("count", count)
        super.onSaveInstanceState(outState)
    }

    private fun buildFilterPills() {
        b.filterPills.removeAllViews()
        val segments = PmSegmentedControl(requireContext()).apply {
            setStyle(PmSegmentStyle.Compact.copy(heightDp = 32f))
            submitItems(Filter.entries.map { PmSegmentItem(it.name, it.label) }, filter.name)
            onItemSelected = { item ->
                filter = Filter.valueOf(item.id)
                count = 60
                b.taskList.scrollToPosition(0)
                refresh()
            }
        }
        filterSegments = segments
        b.filterPills.addView(segments, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, (32f * resources.displayMetrics.density + 0.5f).toInt(),
        ))
    }

    private fun updateFilterPills(progress: LocalMediaJobProgress) {
        filterSegments?.submitItems(Filter.entries.map { entry ->
            val n = if (entry == Filter.ALL) progress.job.total else
                progress.counts.filterKeys { it in entry.states }.values.sum()
            PmSegmentItem(entry.name, if (n > 0) "${entry.label} $n" else entry.label)
        }, filter.name)
    }

    private data class Snapshot(val progress: LocalMediaJobProgress?, val rows: List<LocalMediaTaskRow>, val total: Int)

    private fun refresh() {
        if (binding == null) return
        refreshing?.cancel()
        val wanted = jobId
        val selectedFilter = filter
        val limit = count
        refreshing = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    val id = wanted ?: tasks.activeJob()?.id ?: tasks.history(1).firstOrNull()?.id
                    val progress = id?.let(tasks::progress)
                    if (progress == null) {
                        Snapshot(null, emptyList(), 0)
                    } else {
                        val total = if (selectedFilter.states.isEmpty()) {
                            progress.job.total
                        } else {
                            progress.counts.filterKeys { it in selectedFilter.states }.values.sum()
                        }
                        val items = buildList {
                            var offset = 0
                            val desired = minOf(limit, total)
                            while (offset < desired) {
                                val page = tasks.items(progress.job.id, selectedFilter.states, minOf(100, desired - offset), offset)
                                if (page.isEmpty()) break
                                addAll(page)
                                offset += page.size
                            }
                        }
                        val tracks = library.queryTracksByIds(items.mapTo(hashSetOf()) { it.recordId }, readFiles = false)
                        Snapshot(
                            progress = progress,
                            rows = items.map { LocalMediaTaskRow(it, tracks[it.recordId], tasks.matchLabel(it.recordId, it.signature)) },
                            total = total,
                        )
                    }
                }
                render(snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                b.loading.isVisible = false
                b.emptyView.isVisible = true
                b.emptyView.stateKind = PmStateKind.LIST_EMPTY
                b.emptyView.text = "任务读取失败，请重新进入"
            }
        }
    }

    private fun render(snapshot: Snapshot) {
        val progress = snapshot.progress
        b.loading.isVisible = false
        b.summary.isVisible = progress != null
        b.filterBar.isVisible = progress != null
        totalFiltered = snapshot.total
        adapter?.submitList(snapshot.rows)
        b.emptyView.isVisible = snapshot.rows.isEmpty()
        b.emptyView.stateKind = PmStateKind.LIST_EMPTY
        b.emptyView.text = if (progress == null) "暂无词图任务，可在本地音乐页面发起批量词图" else "当前筛选暂无歌曲"
        if (progress == null) return

        val job = progress.job
        jobId = job.id
        val ratio = if (job.total == 0) 0f else (progress.processed.toFloat() / job.total.toFloat()).coerceIn(0f, 1f)
        val percent = (ratio * 100f).toInt().coerceIn(0, 100)

        val ringColorRes = when (job.state) {
            LocalMediaJobState.COMPLETED -> R.color.personal_cloud_status_done_text
            LocalMediaJobState.PAUSED, LocalMediaJobState.CANCELLED -> R.color.search_text_tertiary
            LocalMediaJobState.PARTIAL_COMPLETED -> R.color.download_status_warn
            else -> R.color.personal_cloud_ring_progress
        }
        b.progressRing.setProgressColor(ContextCompat.getColor(requireContext(), ringColorRes))
        b.progressRing.setProgress(ratio, "$percent%", animate = true)

        val optionLabel = when {
            job.options.lyrics && job.options.covers -> "歌词和封面"
            job.options.lyrics -> "仅歌词"
            else -> "仅封面"
        }
        b.scopeText.text = "${job.scopeLabel} · $optionLabel"
        b.progressText.text = "${progress.processed}/${job.total}"
        b.jobStatus.text = listOfNotNull(
            job.state.label(),
            if (progress.running > 0) "${progress.running} 首处理中" else null,
            mediaError(job.error),
        ).joinToString(" · ")

        updateFilterPills(progress)

        val errorCount = (progress.counts[LocalMediaItemState.FAILED] ?: 0) +
            (progress.counts[LocalMediaItemState.PARTIAL_SUCCESS] ?: 0)
        val signature = "${job.id}|${job.state}|$errorCount|$busy"
        if (signature != actionSignature) {
            actionSignature = signature
            b.jobActions.removeAllViews()
            when {
                job.state == LocalMediaJobState.PAUSED -> addActionPill("继续", primary = true) { perform { scheduler.resume(job.id) } }
                job.state.runnable -> addActionPill("暂停", primary = true) { perform { scheduler.pause(job.id) } }
            }
            if (job.state.active) {
                addActionPill("取消", primary = false) {
                    activeDialog = PmMinimalDialog.show(
                        context = requireContext(),
                        title = "取消词图任务",
                        message = "已经保存的词图将保留，未完成部分停止处理。",
                        confirmText = "取消任务",
                        confirmColor = ContextCompat.getColor(requireContext(), R.color.pm_dialog_danger),
                        onConfirm = { perform { scheduler.cancel(job.id) } },
                    )
                }
            } else if (errorCount > 0) {
                addActionPill("重试异常", primary = true) { perform { scheduler.retry(job.id) } }
            }
            b.jobActions.isVisible = b.jobActions.childCount > 0
        }
    }

    /** 右侧紧凑 32dp 无涟漪胶囊按钮 + AnchoredPressHelper 轻缩放反馈 */
    private fun addActionPill(label: String, primary: Boolean, onClick: () -> Unit) {
        val dp = resources.displayMetrics.density
        val heightPx = (32f * dp + 0.5f).toInt()
        val padHPx = (12f * dp + 0.5f).toInt()
        val gapPx = (6f * dp + 0.5f).toInt()

        val pill = TextView(requireContext()).apply {
            text = label
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(padHPx, 0, padHPx, 0)
            isEnabled = !busy
            isClickable = true
            isFocusable = true
            alpha = if (isEnabled) 1f else 0.45f
            if (primary) {
                setTextColor(Color.WHITE)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        ContextCompat.getColor(context, R.color.pm_sheet_primary_button_start),
                        ContextCompat.getColor(context, R.color.pm_sheet_primary_button_end),
                    ),
                ).apply { cornerRadius = 999f }
            } else {
                setTextColor(ContextCompat.getColor(context, R.color.pm_sheet_secondary_button_text))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(ContextCompat.getColor(context, R.color.pm_sheet_secondary_button_bg))
                }
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                heightPx,
            ).apply {
                if (b.jobActions.childCount > 0) marginStart = gapPx
            }
            setOnClickListener { onClick() }
        }
        AnchoredPressHelper.attach(pill, pressedScale = 0.94f, pressedAlpha = 0.80f) {
            if (pill.isEnabled) 1f else 0.45f
        }
        b.jobActions.addView(pill)
    }

    private fun perform(block: suspend () -> Boolean) {
        if (busy || binding == null) return
        busy = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (!block()) PmMessage.warning(this@LocalMediaMatchFragment, "任务状态已变化，或有其他活动任务")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@LocalMediaMatchFragment, "操作失败，请重试")
            } finally {
                busy = false
                if (binding != null && viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) refresh()
            }
        }
    }

    private fun openRow(row: LocalMediaTaskRow) {
        if (activeDialog?.isShowing == true) return
        val item = row.item
        if (item.state == LocalMediaItemState.WAITING_CONFIRMATION && row.track != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                val candidates = withContext(Dispatchers.IO) { tasks.candidates(item.jobId, item.recordId) }
                if (activeDialog?.isShowing == true) return@launch
                activeDialog = LocalMediaMatchConfirmSheet.show(
                    activity = requireActivity(),
                    row = row,
                    initial = candidates,
                    store = tasks,
                    scheduler = scheduler,
                    search = search,
                    lyrics = lyrics,
                    onChanged = ::refresh,
                )
            }
        } else {
            val retry = item.state in setOf(LocalMediaItemState.FAILED, LocalMediaItemState.PARTIAL_SUCCESS)
            activeDialog = PmMinimalDialog.show(
                context = requireContext(),
                title = row.track?.song?.name ?: "歌曲详情",
                message = listOfNotNull(
                    "歌词：${item.lyric.label()}",
                    "封面：${item.cover.label()}",
                    row.matchLabel,
                    mediaError(item.error),
                ).joinToString("\n"),
                singleButton = !retry,
                confirmText = if (retry) "重试" else "关闭",
                onConfirm = {
                    if (retry) perform { scheduler.retry(item.jobId, item.recordId) }
                },
            )
        }
    }

    private fun openHistorySheet() {
        val dialog = PmBottomSheet.createDialog(requireActivity())
        activeDialog = dialog
        val hb = BottomSheetLocalMediaMatchHistoryBinding.inflate(layoutInflater)
        dialog.setContentView(hb.root)
        PmBottomSheet.applyNavigationBarInsetPadding(hb.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.80f)
            PmMessage.register(dialog)
        }
        dialog.setOnDismissListener { PmMessage.unregister(dialog) }

        AnchoredPressHelper.attach(hb.loadMoreButton, pressedScale = 0.96f, pressedAlpha = 0.85f) {
            if (hb.loadMoreButton.isEnabled) 1f else 0.55f
        }
        AnchoredPressHelper.attach(hb.closeButton, pressedScale = 0.96f, pressedAlpha = 0.88f)
        hb.closeButton.setOnClickListener { dialog.dismiss() }

        val loadedJobs = mutableListOf<LocalMediaMatchJob>()
        val timeFmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        var offset = 0
        var loading = false

        fun renderHistory() {
            hb.historyContainer.removeAllViews()
            hb.historyEmpty.isVisible = loadedJobs.isEmpty()
            if (loadedJobs.isEmpty()) return
            val options = loadedJobs.map { job ->
                val time = timeFmt.format(Date(job.createdAt))
                SettingsOption(
                    id = job.id,
                    label = job.scopeLabel,
                    summary = "$time · ${job.state.label()}",
                    badge = "${job.total} 首",
                )
            }
            val currentIdx = loadedJobs.indexOfFirst { it.id == jobId }
            OptionPickerRows.bindOptions(
                context = requireContext(),
                container = hb.historyContainer,
                options = options,
                selectedIndex = currentIdx,
                allowNoSelection = currentIdx < 0,
                onOptionClick = { index, _ ->
                    val chosen = loadedJobs.getOrNull(index) ?: return@bindOptions
                    jobId = chosen.id
                    filter = Filter.ALL
                    count = 60
                    actionSignature = null
                    b.taskList.scrollToPosition(0)
                    dialog.dismiss()
                    refresh()
                },
            )
            LocalMediaMatchOptionsSheet.stripChildRipples(hb.historyContainer)
        }

        fun loadPage() {
            if (loading) return
            loading = true
            hb.loadMoreButton.isEnabled = false
            hb.loadMoreButton.alpha = 0.55f
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val page = withContext(Dispatchers.IO) { tasks.history(20, offset) }
                    if (!dialog.isShowing) return@launch
                    loadedJobs.addAll(page)
                    offset += page.size
                    hb.loadMoreButton.isVisible = page.size == 20
                    renderHistory()
                } finally {
                    loading = false
                    hb.loadMoreButton.isEnabled = true
                    hb.loadMoreButton.alpha = 1f
                }
            }
        }

        hb.loadMoreButton.setOnClickListener { loadPage() }
        dialog.show()
        loadPage()
    }

    private fun closePage() {
        val localHost = activity as? LocalMainHost
        val secondaryHost = context?.findSecondaryPageHost()
        when {
            localHost != null -> localHost.closeLocalMediaMatchTasks()
            secondaryHost != null -> secondaryHost.closeSecondaryPage(this)
            else -> activity?.finish()
        }
    }

    override fun onDestroyView() {
        activeDialog?.dismiss()
        activeDialog = null
        refreshing?.cancel()
        refreshing = null
        b.taskList.adapter = null
        adapter = null
        filterSegments = null
        binding = null
        super.onDestroyView()
    }

    companion object {
        const val ROUTE_TAG = "local_media_match"
        private const val ARG_JOB = "job"

        fun newInstance(jobId: String?) = LocalMediaMatchFragment().apply {
            arguments = bundleOf(ARG_JOB to jobId)
        }
    }
}
