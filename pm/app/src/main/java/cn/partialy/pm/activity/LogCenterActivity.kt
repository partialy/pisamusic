package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLogCenterBinding
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.ui.LogCenterViewModel
import cn.partialy.pm.logging.ui.LogDetailBottomSheet
import cn.partialy.pm.logging.ui.LogListAdapter
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@AndroidEntryPoint
class LogCenterActivity : BaseActivity() {

    private lateinit var binding: ActivityLogCenterBinding
    private val viewModel: LogCenterViewModel by viewModels()
    private lateinit var adapter: LogListAdapter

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
        binding = ActivityLogCenterBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        setupSystemBars()
        setupToolbar()
        setupFilters()
        setupRecyclerView()
        setupActions()
        observeState()
    }

    private fun setupSystemBars() {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        binding.logCenterRoot.applySystemBarsInsets { insets ->
            val lp = binding.statusBarSpacer.layoutParams
            lp.height = insets.top
            binding.statusBarSpacer.layoutParams = lp
            binding.bottomActionsBar.setPadding(
                binding.bottomActionsBar.paddingLeft,
                binding.bottomActionsBar.paddingTop,
                binding.bottomActionsBar.paddingRight,
                resources.getDimensionPixelSize(R.dimen.pm_page_content_start) / 2 + insets.bottom,
            )
        }
    }

    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
    }

    private fun setupFilters() {
        binding.categoryChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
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

        binding.levelFilterButton.setOnClickListener {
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

        binding.traceSearchInput.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                viewModel.applyTraceFilter(v.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }
    }

    private fun setupRecyclerView() {
        adapter = LogListAdapter { item ->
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
        binding.logRecyclerView.layoutManager = lm
        binding.logRecyclerView.adapter = adapter
        binding.logRecyclerView.addOnScrollListener(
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
        binding.errorStateView.setActions(onRetry = { viewModel.refresh() })
    }

    private fun setupActions() {
        binding.btnClearLogs.setOnClickListener {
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

        binding.btnExportLogs.setOnClickListener {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            exportZipLauncher.launch("pm_logs_$ts.zip")
        }

        binding.btnUploadLogs.setOnClickListener {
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
                    val usedText = formatMiB(state.summary.totalStorageBytes)
                    val limitText = formatMiB(state.summary.softLimitBytes)
                    binding.storageText.text = getString(R.string.log_center_storage_format, usedText, limitText)
                    val pct = if (state.summary.softLimitBytes > 0L) {
                        ((state.summary.totalStorageBytes * 100L) / state.summary.softLimitBytes).toInt().coerceIn(0, 100)
                    } else 0
                    binding.storageProgress.setProgress(pct, true)
                    binding.statsText.text = getString(
                        R.string.log_center_stats_format,
                        state.summary.totalCount,
                        state.summary.pendingUploadCount,
                        state.summary.droppedCount,
                    )
                    binding.levelFilterButton.text = state.minLevel?.let {
                        getString(R.string.log_center_filter_level, it.wireName)
                    } ?: getString(R.string.log_center_filter_level_all)

                    binding.btnUploadLogs.isEnabled = !state.uploading
                    adapter.submitList(state.items)

                    if (state.errorMessage != null && state.items.isEmpty()) {
                        binding.logRecyclerView.isVisible = false
                        binding.emptyStateView.isVisible = false
                        binding.errorStateView.showFailure(PmStateKind.ERROR, state.errorMessage)
                    } else if (!state.loading && state.items.isEmpty()) {
                        binding.logRecyclerView.isVisible = false
                        binding.errorStateView.isVisible = false
                        binding.emptyStateView.isVisible = true
                        binding.emptyStateView.stateKind = if (state.selectedCategory != null || state.minLevel != null || state.traceFilter.isNotBlank()) {
                            PmStateKind.SEARCH_EMPTY
                        } else {
                            PmStateKind.LIST_EMPTY
                        }
                        binding.emptyStateView.setText(R.string.log_center_empty)
                    } else {
                        binding.logRecyclerView.isVisible = true
                        binding.emptyStateView.isVisible = false
                        binding.errorStateView.isVisible = false
                    }
                }
            }
        }
    }

    private fun formatMiB(bytes: Long): String =
        String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, LogCenterActivity::class.java))
        }
    }
}
