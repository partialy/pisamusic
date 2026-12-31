package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityDiagnosticsSettingsRefreshedBinding
import cn.partialy.pm.fault.FaultReportRepository
import cn.partialy.pm.fault.PlaybackFaultStats
import cn.partialy.pm.logging.db.LogQueryRepository
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticStore
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsBandController
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/** 日志与诊断入口：焕新版使用独立无框直铺布局，经典版保留原复用结构零回归。 */
@AndroidEntryPoint
class DiagnosticsSettingsFragment : SettingsPageFragment() {
    @Inject lateinit var playbackDiagnosticStore: PlaybackDiagnosticStore
    @Inject lateinit var faultReportRepository: FaultReportRepository
    @Inject lateinit var logQueryRepository: LogQueryRepository

    private var band: SettingsBandController? = null
    private var refreshedBinding: ActivityDiagnosticsSettingsRefreshedBinding? = null
    private var pendingDiagnosticsLimit: Int? = null
    private var submittingFaultReport = false

    private val exportDiagnosticsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) performExportDiagnostics(uri, pendingDiagnosticsLimit) }

    private val reportNowBtn: TextView
        get() = checkNotNull(refreshedBinding).reportNowButton

    private val exportDiagnosticsBtn: View
        get() = checkNotNull(refreshedBinding).btnExportDiagnostics

    override fun createPage(savedInstanceState: Bundle?) {
        pendingDiagnosticsLimit = savedInstanceState?.getInt("diagnostics_limit", -1)?.takeIf { it > 0 }
        val rb = ActivityDiagnosticsSettingsRefreshedBinding.inflate(layoutInflater)
        refreshedBinding = rb
        setPageContentView(rb.root)
        super.createPage(savedInstanceState)

        band = SettingsBandController(settingsHost, rb.root, rb.scrollView, rb.statusBarSpacer)
        rb.toolbar.setTitle(R.string.settings_diagnostics_title)
        rb.toolbar.setNavigationOnClickListener { closePage() }
        val localMode = settingsHost.runtimeConfigManager.isLocalMode()
        rb.reportNowButton.visibility = if (localMode) View.GONE else View.VISIBLE
        rb.btnExportDiagnostics.visibility = if (localMode) View.VISIBLE else View.GONE
        rb.btnExportDiagnostics.setOnClickListener { startExportDiagnostics() }
        rb.reportNowButton.setOnClickListener { confirmFaultReport() }
        rb.openLogCenterButton.setOnClickListener { LogCenterFragment.start(settingsHost) }
    }

    override fun onDestroyView() {
        band?.release()
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        band?.refresh()
        if (pageArguments.containsKey(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)) {
            val viewId = pageArguments.getInt(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW, 0)
            pageArguments.remove(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)
            band?.locate(viewId)
        }
        if (!submittingFaultReport) loadFaultReportStats()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("diagnostics_limit", pendingDiagnosticsLimit ?: -1)
        super.onSaveInstanceState(outState)
    }

    // ==================== 故障上报 ====================

    private fun loadFaultReportStats() {
        viewLifecycleOwner.lifecycleScope.launch {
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
                        checkNotNull(refreshedBinding).logCenterSummaryText.text = getString(
                            R.string.log_center_data_card_summary,
                            formatSize(logSummary.totalStorageBytes),
                            logSummary.totalCount,
                        )
                    }
                }
                .onFailure {
                    PmMessage.error(settingsHost, R.string.fault_report_load_failed)
                }
        }
    }

    private fun renderFaultReportStats(stats: PlaybackFaultStats) {
        val rb = checkNotNull(refreshedBinding)
        rb.faultTotalCountText.text = stats.totalCount.toString()
        rb.faultRecentCountText.text = stats.recentSevenDaysCount.toString()
        rb.faultPendingCountText.text = stats.pendingCount.toString()
        rb.faultLatestErrorText.text = getString(
            R.string.fault_report_latest_error,
            formatFaultReportTime(stats.latestOccurredAt),
        )
        val formattedLast = formatFaultReportTime(stats.lastReportedAt)
        rb.faultLastReportText.text = if (stats.pendingTraceCount > 0) {
            getString(R.string.fault_report_last_time_with_traces, formattedLast, stats.pendingTraceCount)
        } else {
            getString(R.string.fault_report_last_time, formattedLast)
        }
        val localMode = settingsHost.runtimeConfigManager.isLocalMode()
        rb.reportNowButton.visibility = if (localMode) View.GONE else View.VISIBLE
        val canSubmit = !localMode && (stats.pendingCount + stats.pendingTraceCount) > 0 && !submittingFaultReport
        rb.faultPendingSubText.setText(
            if (canSubmit) R.string.settings_diag_stat_pending_wait else R.string.settings_diag_stat_pending_done,
        )
        reportNowBtn.isEnabled = canSubmit
        reportNowBtn.alpha = if (canSubmit) 1f else 0.45f
    }

    private fun confirmFaultReport() {
        if (!reportNowBtn.isEnabled || submittingFaultReport) return
        if (!AccountSessionStore.read(settingsHost).loggedIn) {
            PmMessage.warning(settingsHost, R.string.log_center_guest_upload_disabled)
            return
        }
        PmMinimalDialog.show(
            context = settingsHost,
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
        reportNowBtn.isEnabled = false
        reportNowBtn.alpha = 0.45f
        reportNowBtn.text = getString(R.string.fault_report_uploading)
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching { faultReportRepository.submitPending() }
                .onSuccess { data ->
                    if (data.uploadedTraceCount > 0) {
                        PmMessage.success(
                            settingsHost,
                            getString(
                                R.string.fault_report_success_with_traces,
                                data.acceptedCount,
                                data.uploadedTraceCount,
                            ),
                        )
                    } else {
                        PmMessage.success(
                            settingsHost,
                            R.string.fault_report_success,
                        )
                    }
                }
                .onFailure { error ->
                    PmMessage.error(
                        settingsHost,
                        error.message ?: getString(R.string.fault_report_failed),
                    )
                }
            submittingFaultReport = false
            reportNowBtn.text = getString(R.string.fault_report_now)
            loadFaultReportStats()
        }
    }

    private fun formatFaultReportTime(value: Long?): String {
        if (value == null || value <= 0L) return getString(R.string.fault_report_never)
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(value))
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    private fun startExportDiagnostics() {
        viewLifecycleOwner.lifecycleScope.launch {
            val totalEvents = withContext(Dispatchers.IO) { playbackDiagnosticStore.getEventsCount() }
            if (totalEvents <= 0) {
                PmMessage.info(settingsHost, R.string.data_diagnostics_empty)
                return@launch
            }

            val options = listOf(
                SettingsOption("10", getString(R.string.data_diagnostics_limit_10_label)),
                SettingsOption("50", getString(R.string.data_diagnostics_limit_50_label)),
                SettingsOption("100", getString(R.string.data_diagnostics_limit_100_label)),
                SettingsOption("all", getString(R.string.data_diagnostics_limit_all_label)),
            )

            val picked = showSettingsOptionPicker(
                context = settingsHost,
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
        exportDiagnosticsBtn.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val rows = withContext(Dispatchers.IO) {
                    playbackDiagnosticStore.queryRecentEvents(limit)
                }
                if (rows.isEmpty()) {
                    PmMessage.info(settingsHost, R.string.data_diagnostics_empty)
                    return@launch
                }
                val jsonString = withContext(Dispatchers.IO) {
                    playbackDiagnosticStore.exportToJsonString(rows, limit)
                }
                withContext(Dispatchers.IO) {
                    settingsHost.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonString.toByteArray(Charsets.UTF_8))
                    }
                }
                val filename = uri.lastPathSegment ?: "playback_diagnostics.json"
                val successText = getString(R.string.data_diagnostics_export_success, filename, rows.size)
                PmMessage.success(settingsHost, successText)
            } catch (e: Exception) {
                e.printStackTrace()
                PmMessage.error(settingsHost, R.string.data_diagnostics_export_fail)
            } finally {
                exportDiagnosticsBtn.isEnabled = true
            }
        }
    }

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, DiagnosticsSettingsFragment::class.java),
            )
        }
    }
}
