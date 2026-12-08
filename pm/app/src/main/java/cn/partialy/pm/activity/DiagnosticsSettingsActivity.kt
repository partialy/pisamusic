package cn.partialy.pm.activity

import cn.partialy.pm.ui.message.PmMessage

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.settings.SettingsBandController
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityDataManagementBinding
import cn.partialy.pm.fault.FaultReportRepository
import cn.partialy.pm.fault.PlaybackFaultStats
import cn.partialy.pm.logging.db.LogQueryRepository
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticStore
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/** 日志与诊断入口：沿用原日志、上报和诊断导出业务。 */
@AndroidEntryPoint
class DiagnosticsSettingsActivity : BaseActivity() {
    @Inject lateinit var playbackDiagnosticStore: PlaybackDiagnosticStore
    @Inject lateinit var faultReportRepository: FaultReportRepository
    @Inject lateinit var logQueryRepository: LogQueryRepository
    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var band: SettingsBandController? = null
    private lateinit var binding: ActivityDataManagementBinding
    private var pendingDiagnosticsLimit: Int? = null
    private var submittingFaultReport = false
    /** 导出播放诊断日志：让用户选择保存位置 */
    private val exportDiagnosticsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) performExportDiagnostics(uri, pendingDiagnosticsLimit) }

    override fun onCreate(savedInstanceState: Bundle?) {
        pendingDiagnosticsLimit = savedInstanceState?.getInt("diagnostics_limit", -1)?.takeIf { it > 0 }
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            val root = layoutInflater.inflate(R.layout.activity_data_management_refreshed, null)
            binding = ActivityDataManagementBinding.bind(root.findViewById(R.id.dataManagementRoot))
            setContentView(root)
        } else {
            binding = ActivityDataManagementBinding.inflate(layoutInflater)
            setContentView(binding.root)
        }
        super.onCreate(savedInstanceState)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            band = SettingsBandController(this, binding.root, binding.scrollView, binding.statusBarSpacer)
        }

        if (layoutMode == SettingsPrefs.LayoutMode.Classic) setupSystemBars()
        setupToolbar()
        setupButtons()
        binding.cardDataOverview.visibility = android.view.View.GONE
        binding.cardDataBackupRestore.visibility = android.view.View.GONE
        binding.syncEntry.visibility = android.view.View.GONE
        binding.toolbar.setTitle(R.string.settings_diagnostics_title)
        val parent = binding.cardFaultReport.parent as android.view.ViewGroup
        parent.removeView(binding.cardFaultReport)
        parent.addView(binding.cardFaultReport, 0)
    }

    override fun onDestroy() {
        band?.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        band?.refresh()
        if (intent.hasExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)) {
            val viewId = intent.getIntExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW, 0)
            intent.removeExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)
            band?.locate(viewId)
        }
        if (::binding.isInitialized && !submittingFaultReport) loadFaultReportStats()
    }

    // ==================== UI 初始化 ====================

    private fun setupSystemBars() {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        binding.dataManagementRoot.applySystemBarsInsets { insets ->
            val lp = binding.statusBarSpacer.layoutParams
            lp.height = insets.top
            binding.statusBarSpacer.layoutParams = lp
            binding.scrollView.setPadding(0, 0, 0, insets.bottom)
        }
    }

    private fun setupToolbar() {
        if (layoutMode == SettingsPrefs.LayoutMode.Classic) {
            setSupportActionBar(binding.toolbar)
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
        }
        binding.toolbar.setNavigationOnClickListener { finish() }
    }

    private fun setupButtons() {
        binding.btnExportDiagnostics.setOnClickListener { startExportDiagnostics() }
        binding.reportNowButton.setOnClickListener { confirmFaultReport() }
        binding.openLogCenterButton.setOnClickListener { LogCenterActivity.start(this) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("diagnostics_limit", pendingDiagnosticsLimit ?: -1)
        super.onSaveInstanceState(outState)
    }

    // ==================== 故障上报 ====================

    private fun loadFaultReportStats() {
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val faultStats = faultReportRepository.loadStats()
                    val logSummary = runCatching { logQueryRepository.loadSummary() }.getOrNull()
                    faultStats to logSummary
                }
            }
                .onSuccess { (stats, logSummary) ->
                    renderFaultReportStats(stats)
                    if (logSummary != null) {
                        binding.logCenterSummaryText.text = getString(
                            R.string.log_center_data_card_summary,
                            formatSize(logSummary.totalStorageBytes),
                            logSummary.totalCount,
                        )
                    }
                }
                .onFailure {
                    PmMessage.error(
                        this@DiagnosticsSettingsActivity,
                        R.string.fault_report_load_failed)
                }
        }
    }

    private fun renderFaultReportStats(stats: PlaybackFaultStats) {
        binding.faultTotalCountText.text = stats.totalCount.toString()
        binding.faultRecentCountText.text = stats.recentSevenDaysCount.toString()
        binding.faultPendingCountText.text = stats.pendingCount.toString()
        binding.faultLatestErrorText.text = getString(
            R.string.fault_report_latest_error,
            formatFaultReportTime(stats.latestOccurredAt),
        )
        val formattedLast = formatFaultReportTime(stats.lastReportedAt)
        binding.faultLastReportText.text = if (stats.pendingTraceCount > 0) {
            getString(R.string.fault_report_last_time_with_traces, formattedLast, stats.pendingTraceCount)
        } else {
            getString(R.string.fault_report_last_time, formattedLast)
        }
        binding.reportNowButton.isEnabled = (stats.pendingCount + stats.pendingTraceCount) > 0 && !submittingFaultReport
    }

    private fun confirmFaultReport() {
        if (!binding.reportNowButton.isEnabled || submittingFaultReport) return
        if (!AccountSessionStore.read(this).loggedIn) {
            PmMessage.warning(this, R.string.log_center_guest_upload_disabled)
            return
        }
        PmMinimalDialog.show(
            context = this,
            title = getString(R.string.fault_report_confirm_title),
            message = getString(R.string.fault_report_confirm_message),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            onConfirm = { submitFaultReport() },
        )
    }

    private fun submitFaultReport() {
        if (submittingFaultReport) return
        submittingFaultReport = true
        binding.reportNowButton.isEnabled = false
        binding.reportNowButton.text = getString(R.string.fault_report_uploading)
        lifecycleScope.launch {
            runCatching { faultReportRepository.submitPending() }
                .onSuccess { data ->
                    if (data.uploadedTraceCount > 0) {
                        PmMessage.success(
                            this@DiagnosticsSettingsActivity,
                            getString(
                                R.string.fault_report_success_with_traces,
                                data.acceptedCount,
                                data.uploadedTraceCount,
                            ),
                        )
                    } else {
                        PmMessage.success(
                            this@DiagnosticsSettingsActivity,
                            R.string.fault_report_success,
                        )
                    }
                }
                .onFailure { error ->
                    PmMessage.error(
                        this@DiagnosticsSettingsActivity,
                        error.message ?: getString(R.string.fault_report_failed))
                }
            submittingFaultReport = false
            binding.reportNowButton.text = getString(R.string.fault_report_now)
            loadFaultReportStats()
        }
    }

    private fun formatFaultReportTime(value: Long?): String {
        if (value == null || value <= 0L) return getString(R.string.fault_report_never)
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(value))
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "${bytes} B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    private fun startExportDiagnostics() {
        lifecycleScope.launch {
            val totalEvents = withContext(Dispatchers.IO) { playbackDiagnosticStore.getEventsCount() }
            if (totalEvents <= 0) {
                PmMessage.info(this@DiagnosticsSettingsActivity, R.string.data_diagnostics_empty)
                return@launch
            }

            val options = listOf(
                SettingsOption(
                    id = "10",
                    label = getString(R.string.data_diagnostics_limit_10_label),
                ),
                SettingsOption(
                    id = "50",
                    label = getString(R.string.data_diagnostics_limit_50_label),
                ),
                SettingsOption(
                    id = "100",
                    label = getString(R.string.data_diagnostics_limit_100_label),
                ),
                SettingsOption(
                    id = "all",
                    label = getString(R.string.data_diagnostics_limit_all_label),
                ),
            )

            val picked = showSettingsOptionPicker(
                context = this@DiagnosticsSettingsActivity,
                title = getString(R.string.data_diagnostics_picker_title),
                options = options,
                selectedIndex = 1,
            ) ?: return@launch

            val limit = if (picked.id == "all") null else picked.id.toIntOrNull()
            pendingDiagnosticsLimit = limit

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val filename = "pm_playback_diagnostics_${ts}_recent${picked.id}.json"
            exportDiagnosticsLauncher.launch(filename)
        }
    }

    private fun performExportDiagnostics(uri: Uri, limit: Int?) {
        binding.btnExportDiagnostics.isEnabled = false

        lifecycleScope.launch {
            try {
                val rows = withContext(Dispatchers.IO) {
                    playbackDiagnosticStore.queryRecentEvents(limit)
                }
                if (rows.isEmpty()) {
                    PmMessage.info(this@DiagnosticsSettingsActivity, R.string.data_diagnostics_empty)
                    return@launch
                }
                val jsonString = withContext(Dispatchers.IO) {
                    playbackDiagnosticStore.exportToJsonString(rows, limit)
                }
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonString.toByteArray(Charsets.UTF_8))
                    }
                }
                val filename = uri.lastPathSegment ?: "playback_diagnostics.json"
                val successText = getString(R.string.data_diagnostics_export_success, filename, rows.size)
                PmMessage.success(this@DiagnosticsSettingsActivity, successText)
            } catch (e: Exception) {
                e.printStackTrace()
                PmMessage.error(this@DiagnosticsSettingsActivity, R.string.data_diagnostics_export_fail)
            } finally {
                binding.btnExportDiagnostics.isEnabled = true
            }
        }
    }

    // ==================== 导航 ====================

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, DiagnosticsSettingsActivity::class.java)
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }
}
