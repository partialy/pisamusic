package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLogCenterBinding
import cn.partialy.pm.databinding.ActivityLogCenterRefreshedBinding
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.ui.LogCenterViewModel
import cn.partialy.pm.logging.ui.LogDetailBottomSheet
import cn.partialy.pm.logging.ui.LogListAdapter
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.widget.PmPageErrorView
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.PmStateMessageView
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@AndroidEntryPoint
class LogCenterActivity : BaseActivity() {

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var classicBinding: ActivityLogCenterBinding? = null
    private var refreshedBinding: ActivityLogCenterRefreshedBinding? = null
    private var header: SettingsHeaderController? = null
    private var refreshedChips: List<Pair<TextView, LogCategory?>> = emptyList()

    private val viewModel: LogCenterViewModel by viewModels()
    private lateinit var adapter: LogListAdapter

    private val recyclerView: RecyclerView
        get() = refreshedBinding?.logRecyclerView ?: checkNotNull(classicBinding).logRecyclerView
    private val emptyStateView: PmStateMessageView
        get() = refreshedBinding?.emptyStateView ?: checkNotNull(classicBinding).emptyStateView
    private val errorStateView: PmPageErrorView
        get() = refreshedBinding?.errorStateView ?: checkNotNull(classicBinding).errorStateView
    private val storageText: TextView
        get() = refreshedBinding?.storageText ?: checkNotNull(classicBinding).storageText
    private val statsText: TextView
        get() = refreshedBinding?.statsText ?: checkNotNull(classicBinding).statsText
    private val traceSearchInput: EditText
        get() = refreshedBinding?.traceSearchInput ?: checkNotNull(classicBinding).traceSearchInput
    private val btnClearLogs: View
        get() = refreshedBinding?.btnClearLogs ?: checkNotNull(classicBinding).btnClearLogs
    private val btnExportLogs: View
        get() = refreshedBinding?.btnExportLogs ?: checkNotNull(classicBinding).btnExportLogs
    private val btnUploadLogs: View
        get() = refreshedBinding?.btnUploadLogs ?: checkNotNull(classicBinding).btnUploadLogs

    private val exportZipLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                contentResolver.openOutputStream(uri)?.use { stream ->
                    viewModel.exportZip(stream)
                } ?: 0
            }.onSuccess { count ->
                PmMessage.success(
                    this@LogCenterActivity,
                    getString(R.string.log_center_export_success, count),
                )
            }.onFailure {
                PmMessage.error(this@LogCenterActivity, R.string.log_center_export_failed)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            val rb = ActivityLogCenterRefreshedBinding.inflate(layoutInflater)
            refreshedBinding = rb
            setDrawerContentView(rb.root, savedInstanceState)
        } else {
            val cb = ActivityLogCenterBinding.inflate(layoutInflater)
            classicBinding = cb
            setDrawerContentView(cb.root, savedInstanceState)
        }
        super.onCreate(savedInstanceState)

        setupChrome()
        setupFilters()
        setupRecyclerView()
        setupActions()
        observeState()
    }

    override fun onResume() {
        super.onResume()
        if (::layoutMode.isInitialized && layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        header?.refresh()
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
    }

    private fun setupChrome() {
        refreshedBinding?.let { rb ->
            rb.toolbar.setNavigationOnClickListener { finish() }
            val baseBottom = rb.bottomActionsBar.paddingBottom
            header = SettingsHeaderController(
                activity = this,
                root = rb.root,
                scroll = rb.logRecyclerView,
                protectIme = true,
                enableScrollGlass = false,
                applyContentInsets = { topPx, bottomPx ->
                    rb.logCenterContent.updatePadding(top = topPx)
                    rb.bottomActionsBar.updatePadding(bottom = baseBottom + bottomPx)
                },
                imeStrategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
                imeTargets = listOf(PmImeTarget(rb.bottomActionsBar)),
            )
            return
        }

        val cb = checkNotNull(classicBinding)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        cb.logCenterRoot.applySystemBarsInsets { insets ->
            val lp = cb.statusBarSpacer.layoutParams
            lp.height = insets.top
            cb.statusBarSpacer.layoutParams = lp
            cb.bottomActionsBar.setPadding(
                cb.bottomActionsBar.paddingLeft,
                cb.bottomActionsBar.paddingTop,
                cb.bottomActionsBar.paddingRight,
                resources.getDimensionPixelSize(R.dimen.pm_page_content_start) / 2 + insets.bottom,
            )
        }
        setSupportActionBar(cb.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        cb.toolbar.setNavigationOnClickListener { finish() }
    }

    private fun setupFilters() {
        refreshedBinding?.let { rb ->
            refreshedChips = listOf(
                rb.chipAll to null,
                rb.chipPlayback to LogCategory.PLAYBACK,
                rb.chipDownload to LogCategory.DOWNLOAD,
                rb.chipSearch to LogCategory.SEARCH,
                rb.chipNetwork to LogCategory.NETWORK,
                rb.chipSourceMatch to LogCategory.SOURCE_MATCH,
                rb.chipSystem to LogCategory.SYSTEM,
                rb.chipWebview to LogCategory.WEBVIEW,
                rb.chipCrash to LogCategory.CRASH,
            )
            refreshedChips.forEach { (chip, category) ->
                chip.setOnClickListener { viewModel.selectCategory(category) }
            }
            rb.levelFilterButton.setOnClickListener { openLevelPicker() }
            rb.clearTraceButton.setOnClickListener {
                rb.traceSearchInput.text?.clear()
                viewModel.applyTraceFilter("")
            }
            rb.traceSearchInput.doAfterTextChanged { text ->
                rb.clearTraceButton.isVisible = !text.isNullOrEmpty()
            }
        }

        classicBinding?.let { cb ->
            cb.categoryChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                val category = when (checkedIds.firstOrNull()) {
                    R.id.chipPlayback -> LogCategory.PLAYBACK
                    R.id.chipDownload -> LogCategory.DOWNLOAD
                    R.id.chipSearch -> LogCategory.SEARCH
                    R.id.chipNetwork -> LogCategory.NETWORK
                    R.id.chipSourceMatch -> LogCategory.SOURCE_MATCH
                    R.id.chipSystem -> LogCategory.SYSTEM
                    R.id.chipWebview -> LogCategory.WEBVIEW
                    R.id.chipCrash -> LogCategory.CRASH
                    else -> null
                }
                viewModel.selectCategory(category)
            }
            cb.levelFilterButton.setOnClickListener { openLevelPicker() }
        }

        traceSearchInput.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                viewModel.applyTraceFilter(v.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }
    }

    private fun openLevelPicker() {
        val options = listOf(
            SettingsOption("ALL", getString(R.string.log_center_filter_level_all)),
            SettingsOption("INFO", "INFO"),
            SettingsOption("WARN", "WARN"),
            SettingsOption("ERROR", "ERROR"),
            SettingsOption("FATAL", "FATAL"),
        )
        val currentId = viewModel.uiState.value.minLevel?.wireName ?: "ALL"
        val selectedIndex = options.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        lifecycleScope.launch {
            val selected = showSettingsOptionPicker(
                context = this@LogCenterActivity,
                title = getString(R.string.log_center_filter_level_all),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val level = if (selected.id == "ALL") null else LogLevel.fromName(selected.id)
            viewModel.selectMinLevel(level)
        }
    }

    private fun syncRefreshedCategoryChips(selected: LogCategory?) {
        val activeText = ContextCompat.getColor(this, R.color.settings_pill_brand_text)
        val inactiveText = ContextCompat.getColor(this, R.color.search_text_secondary)
        refreshedChips.forEach { (chip, category) ->
            val active = category == selected
            chip.setBackgroundResource(if (active) R.drawable.bg_dsp_chip_active else R.drawable.bg_dsp_chip_inactive)
            chip.setTextColor(if (active) activeText else inactiveText)
        }
    }

    private fun setupRecyclerView() {
        adapter = LogListAdapter(refreshed = layoutMode == SettingsPrefs.LayoutMode.Refreshed) { item ->
            lifecycleScope.launch {
                val timeline = item.traceId?.let { viewModel.loadTraceTimeline(it) }.orEmpty()
                LogDetailBottomSheet.show(
                    activity = this@LogCenterActivity,
                    item = item,
                    timeline = timeline,
                    onUploadTrace = { traceId ->
                        if (!viewModel.uiState.value.isLoggedIn) {
                            PmMessage.warning(this@LogCenterActivity, R.string.log_center_guest_upload_disabled)
                            return@show
                        }
                        viewModel.uploadTrace(traceId) { result ->
                            result.onSuccess { count ->
                                PmMessage.success(
                                    this@LogCenterActivity,
                                    getString(R.string.fault_report_success) + " ($count)",
                                )
                            }.onFailure { err ->
                                PmMessage.error(
                                    this@LogCenterActivity,
                                    err.message ?: getString(R.string.fault_report_failed),
                                )
                            }
                        }
                    },
                )
            }
        }
        val lm = LinearLayoutManager(this)
        recyclerView.layoutManager = lm
        recyclerView.adapter = adapter
        recyclerView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    val total = lm.itemCount
                    val lastVisible = lm.findLastVisibleItemPosition()
                    if (total > 0 && lastVisible >= total - 10) {
                        viewModel.loadMore()
                    }
                }
            },
        )
        errorStateView.setActions(onRetry = { viewModel.refresh() })
    }

    private fun setupActions() {
        btnClearLogs.setOnClickListener {
            PmMinimalDialog.show(
                context = this,
                title = getString(R.string.log_center_clear_confirm_title),
                message = getString(R.string.log_center_clear_confirm_message),
                cancelText = getString(R.string.cancel),
                confirmText = getString(R.string.dialog_ok),
                onConfirm = {
                    viewModel.clearCurrentLogs { ok ->
                        if (ok) PmMessage.success(this, R.string.log_center_clear_done)
                    }
                },
            )
        }

        btnExportLogs.isVisible = false

        btnUploadLogs.setOnClickListener {
            if (!viewModel.uiState.value.isLoggedIn) {
                PmMessage.warning(this, R.string.log_center_guest_upload_disabled)
                return@setOnClickListener
            }
            viewModel.submitPendingReports { result ->
                result.onSuccess { count ->
                    PmMessage.success(
                        this,
                        getString(R.string.fault_report_success) + " ($count)",
                    )
                }.onFailure { err ->
                    PmMessage.error(this, err.message ?: getString(R.string.fault_report_failed))
                }
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    val totalBytes = state.summary.totalStorageBytes
                    val softLimitBytes = state.summary.softLimitBytes
                    val usedText = formatMiB(totalBytes)
                    val limitText = formatMiB(softLimitBytes)
                    storageText.text = getString(R.string.log_center_storage_format, usedText, limitText)
                    val ratio = if (softLimitBytes > 0L) {
                        (totalBytes.toDouble() / softLimitBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                    } else 0f
                    val pct = if (softLimitBytes > 0L) {
                        ((totalBytes * 100L) / softLimitBytes).toInt().coerceIn(0, 100)
                    } else 0
                    classicBinding?.storageProgress?.setProgress(pct, true)
                    refreshedBinding?.storageRingView?.let { ring ->
                        val ringColor = ContextCompat.getColor(
                            this@LogCenterActivity,
                            if (ratio >= 0.85f) R.color.settings_tone_rose_fg else R.color.personal_cloud_ring_progress,
                        )
                        ring.setProgressColor(ringColor)
                        val displayRatio = if (totalBytes > 0L) ratio.coerceAtLeast(0.015f) else 0f
                        val pctLabel = if (totalBytes > 0L && pct == 0) "<1%" else "$pct%"
                        ring.setProgress(displayRatio, pctLabel, animate = true)
                    }
                    statsText.text = getString(
                        R.string.log_center_stats_format,
                        state.summary.totalCount,
                        state.summary.pendingUploadCount,
                        state.summary.droppedCount,
                    )

                    val levelLabel = state.minLevel?.let {
                        getString(R.string.log_center_filter_level, it.wireName)
                    } ?: getString(R.string.log_center_filter_level_all)
                    refreshedBinding?.let { rb ->
                        rb.levelFilterText.text = levelLabel
                        rb.levelFilterText.setTextColor(
                            ContextCompat.getColor(
                                this@LogCenterActivity,
                                if (state.minLevel != null) R.color.search_brand else R.color.search_text_primary,
                            ),
                        )
                        syncRefreshedCategoryChips(state.selectedCategory)
                        rb.listCountText.text = if (state.items.isNotEmpty()) {
                            "当前 ${state.items.size} 条 · 点击查看详情"
                        } else {
                            "暂无记录"
                        }
                    }
                    classicBinding?.levelFilterButton?.text = levelLabel

                    btnUploadLogs.isEnabled = !state.uploading
                    btnUploadLogs.alpha = if (state.uploading) 0.5f else 1f
                    adapter.submitList(state.items)

                    if (state.errorMessage != null && state.items.isEmpty()) {
                        recyclerView.isVisible = false
                        emptyStateView.isVisible = false
                        errorStateView.showFailure(PmStateKind.ERROR, state.errorMessage)
                    } else if (!state.loading && state.items.isEmpty()) {
                        recyclerView.isVisible = false
                        errorStateView.isVisible = false
                        emptyStateView.isVisible = true
                        emptyStateView.stateKind = if (state.selectedCategory != null || state.minLevel != null || state.traceFilter.isNotBlank()) {
                            PmStateKind.SEARCH_EMPTY
                        } else {
                            PmStateKind.LIST_EMPTY
                        }
                        emptyStateView.setText(R.string.log_center_empty)
                    } else {
                        recyclerView.isVisible = true
                        emptyStateView.isVisible = false
                        errorStateView.isVisible = false
                    }
                }
            }
        }
    }

    private fun formatMiB(bytes: Long): String =
        String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, LogCenterActivity::class.java),
            )
        }
    }
}