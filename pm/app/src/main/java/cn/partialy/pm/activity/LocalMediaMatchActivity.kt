package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalMediaMatchBinding
import cn.partialy.pm.databinding.BottomSheetLocalMediaMatchHistoryBinding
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
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.localmedia.LocalMediaMatchConfirmSheet
import cn.partialy.pm.ui.localmedia.LocalMediaMatchOptionsSheet
import cn.partialy.pm.ui.localmedia.LocalMediaMatchTaskAdapter
import cn.partialy.pm.ui.localmedia.LocalMediaTaskRow
import cn.partialy.pm.ui.localmedia.label
import cn.partialy.pm.ui.localmedia.mediaError
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.utils.LocalSongStore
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
class LocalMediaMatchActivity : BaseActivity() {
    @Inject lateinit var tasks: LocalMediaMatchTaskStore
    @Inject lateinit var scheduler: LocalMediaMatchScheduler
    @Inject lateinit var songs: LocalSongStore
    @Inject lateinit var search: SongSearchRepository
    @Inject lateinit var lyrics: LyricRepository

    private lateinit var b: ActivityLocalMediaMatchBinding
    private lateinit var adapter: LocalMediaMatchTaskAdapter
    private var jobId: String? = null
    private var filter = Filter.ALL
    private var count = 60
    private var refreshing: Job? = null
    private var busy = false
    private var totalFiltered = 0
    private var actionSignature: String? = null
    private val filterViews = linkedMapOf<Filter, TextView>()

    private enum class Filter(val label: String, val states: Set<LocalMediaItemState>) {
        ALL("全部", emptySet()),
        CONFIRM("待确认", setOf(LocalMediaItemState.WAITING_CONFIRMATION)),
        ERROR("异常", setOf(LocalMediaItemState.PARTIAL_SUCCESS, LocalMediaItemState.FAILED)),
        SUCCESS("成功", setOf(LocalMediaItemState.SUCCESS)),
        SKIPPED("跳过", setOf(LocalMediaItemState.SKIPPED)),
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) {
            finish()
            return
        }
        b = ActivityLocalMediaMatchBinding.inflate(layoutInflater)
        setContentView(b.root)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        b.content.applySystemBarsInsets { bars ->
            b.content.updatePadding(top = bars.top, bottom = bars.bottom, left = bars.left, right = bars.right)
        }

        jobId = savedInstanceState?.getString("job") ?: intent.getStringExtra("job")
        filter = savedInstanceState?.getString("filter")?.let { runCatching { Filter.valueOf(it) }.getOrNull() } ?: Filter.ALL
        count = savedInstanceState?.getInt("count", 60) ?: 60

        // 顶栏按钮统一去涟漪 + 轻量弹簧按压反馈（对齐本地音乐页）
        AnchoredPressHelper.attach(b.backButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(b.historyButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        b.backButton.setOnClickListener { finish() }
        b.historyButton.setOnClickListener { openHistorySheet() }

        buildFilterPills()

        adapter = LocalMediaMatchTaskAdapter(LocalCoverLoader(applicationContext, lifecycleScope), ::openRow)
        b.taskList.layoutManager = LinearLayoutManager(this)
        b.taskList.adapter = adapter
        b.taskList.itemAnimator = null
        b.taskList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || count >= totalFiltered) return
                val lm = recyclerView.layoutManager as LinearLayoutManager
                if (lm.findLastVisibleItemPosition() >= adapter.itemCount - 8) {
                    count = (count + 60).coerceAtMost(totalFiltered)
                    refresh()
                }
            }
        })

        b.summary.isVisible = false
        b.filterBar.isVisible = false
        b.loading.start()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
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
        if (::b.isInitialized) b.taskList.applyAppearanceFromPrefs()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("job", jobId)
        outState.putString("filter", filter.name)
        outState.putInt("count", count)
        super.onSaveInstanceState(outState)
    }

    private fun buildFilterPills() {
        b.filterPills.removeAllViews()
        filterViews.clear()
        val dp = resources.displayMetrics.density
        val heightPx = (30f * dp + 0.5f).toInt()
        val padHPx = (12f * dp + 0.5f).toInt()
        val gapPx = (8f * dp + 0.5f).toInt()

        Filter.entries.forEachIndexed { index, entry ->
            val pill = TextView(this).apply {
                text = entry.label
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(padHPx, 0, padHPx, 0)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    heightPx,
                ).apply {
                    if (index > 0) marginStart = gapPx
                }
            }
            AnchoredPressHelper.attach(pill, pressedScale = 0.94f, pressedAlpha = 0.80f)
            pill.setOnClickListener {
                if (filter == entry) return@setOnClickListener
                filter = entry
                count = 60
                b.taskList.scrollToPosition(0)
                refresh()
            }
            b.filterPills.addView(pill)
            filterViews[entry] = pill
        }
    }

    private fun updateFilterPills(progress: LocalMediaJobProgress) {
        val brandColor = ContextCompat.getColor(this, R.color.search_brand)
        val brandSoft = ContextCompat.getColor(this, R.color.search_brand_soft)
        val normalBg = ContextCompat.getColor(this, R.color.pm_sheet_secondary_button_bg)
        val normalText = ContextCompat.getColor(this, R.color.search_text_secondary)

        fun countOf(f: Filter): Int = when (f) {
            Filter.ALL -> progress.job.total
            else -> progress.counts.filterKeys { it in f.states }.values.sum()
        }

        Filter.entries.forEach { entry ->
            val pill = filterViews[entry] ?: return@forEach
            val n = countOf(entry)
            val selected = entry == filter
            pill.text = if (n > 0) "${entry.label} $n" else entry.label
            pill.setTextColor(if (selected) brandColor else normalText)
            pill.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            pill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(if (selected) brandSoft else normalBg)
            }
        }
    }

    private data class Snapshot(val progress: LocalMediaJobProgress?, val rows: List<LocalMediaTaskRow>, val total: Int)

    private fun refresh() {
        refreshing?.cancel()
        val wanted = jobId
        val selectedFilter = filter
        val limit = count
        refreshing = lifecycleScope.launch {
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
                        val tracks = songs.queryTracksByIds(items.mapTo(hashSetOf()) { it.recordId })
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
        adapter.submitList(snapshot.rows)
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
        b.progressRing.setProgressColor(ContextCompat.getColor(this, ringColorRes))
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
                    PmMinimalDialog.show(
                        context = this,
                        title = "取消词图任务",
                        message = "已经保存的词图将保留，未完成部分停止处理。",
                        confirmText = "取消任务",
                        confirmColor = getColor(R.color.pm_dialog_danger),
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

        val pill = TextView(this).apply {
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
                        ContextCompat.getColor(this@LocalMediaMatchActivity, R.color.pm_sheet_primary_button_start),
                        ContextCompat.getColor(this@LocalMediaMatchActivity, R.color.pm_sheet_primary_button_end),
                    ),
                ).apply { cornerRadius = 999f }
            } else {
                setTextColor(ContextCompat.getColor(this@LocalMediaMatchActivity, R.color.pm_sheet_secondary_button_text))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(ContextCompat.getColor(this@LocalMediaMatchActivity, R.color.pm_sheet_secondary_button_bg))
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
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                if (!block()) PmMessage.warning(this@LocalMediaMatchActivity, "任务状态已变化，或有其他活动任务")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(this@LocalMediaMatchActivity, "操作失败，请重试")
            } finally {
                busy = false
                refresh()
            }
        }
    }

    private fun openRow(row: LocalMediaTaskRow) {
        val item = row.item
        if (item.state == LocalMediaItemState.WAITING_CONFIRMATION && row.track != null) {
            lifecycleScope.launch {
                val candidates = withContext(Dispatchers.IO) { tasks.candidates(item.jobId, item.recordId) }
                LocalMediaMatchConfirmSheet.show(
                    activity = this@LocalMediaMatchActivity,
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
            PmMinimalDialog.show(
                context = this,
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
        val dialog = PmBottomSheet.createDialog(this)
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
                context = this,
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
            lifecycleScope.launch {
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

    companion object {
        fun open(context: Context, id: String? = null) {
            if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) return
            context.startActivity(Intent(context, LocalMediaMatchActivity::class.java).apply {
                putExtra("job", id)
            })
        }
    }
}
