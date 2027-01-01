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
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityDataManagementRefreshedBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.sync.SyncOutboxStore
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsBandController
import cn.partialy.pm.utils.SettingsPrefs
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

/**
 * 数据管理：概览、收藏云端同步入口、ZIP 备份恢复与清空本机数据。
 */
@AndroidEntryPoint
class DataManagementFragment : SettingsPageFragment() {

    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var syncManager: cn.partialy.pm.sync.SyncManager

    private var band: SettingsBandController? = null
    private var refreshedBinding: ActivityDataManagementRefreshedBinding? = null
    private val gson = Gson()
    private var quickSyncing = false

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> if (uri != null) performExport(uri) }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) confirmAndImport(uri) }

    private val exportBtnView: View
        get() = checkNotNull(refreshedBinding).btnExportBackup

    private val importBtnView: View
        get() = checkNotNull(refreshedBinding).btnImportBackup

    override fun createPage(savedInstanceState: Bundle?) {
        val rb = ActivityDataManagementRefreshedBinding.inflate(layoutInflater)
        refreshedBinding = rb
        setPageContentView(rb.root)
        super.createPage(savedInstanceState)

        band = SettingsBandController(settingsHost, rb.root, rb.scrollView, rb.statusBarSpacer)
        rb.toolbar.setTitle(R.string.settings_data_management)
        rb.toolbar.setNavigationOnClickListener { closePage() }
        rb.btnDeleteAll.setOnClickListener { confirmDeleteAll() }
        rb.btnExportBackup.setOnClickListener { startExport() }
        rb.btnImportBackup.setOnClickListener { startImport() }
        rb.syncEntry.visibility = if (settingsHost.runtimeConfigManager.isLocalMode()) View.GONE else View.VISIBLE
        rb.syncEntry.setOnClickListener { FavoritesSyncSettingsFragment.start(settingsHost) }
        rb.btnQuickSync.setOnClickListener { performQuickSync() }

        loadDataOverview()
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
        loadDataOverview()
    }

    // ==================== 数据概览与云同步状态 ====================

    private fun loadDataOverview() {
        val localMode = settingsHost.runtimeConfigManager.isLocalMode()
        refreshedBinding?.syncEntry?.visibility = if (localMode) View.GONE else View.VISIBLE
        viewLifecycleOwner.lifecycleScope.launch {
            val session = AccountSessionStore.read(settingsHost)
            val syncState = syncManager.state()
            val (stats, pendingOps) = withContext(Dispatchers.IO) {
                val s = calculateDataStats()
                val pending = if (!localMode && session.loggedIn) {
                    SyncOutboxStore(settingsHost).listPending(session.user.id).size
                } else {
                    0
                }
                s to pending
            }

            bindOverviewNumbers(stats)
            if (!localMode) {
                refreshedBinding?.let { rb ->
                    bindSyncHero(rb, session.loggedIn, syncState, pendingOps)
                }
            }
        }
    }

    private fun bindOverviewNumbers(stats: DataStats) {
        val rb = checkNotNull(refreshedBinding)
        rb.overviewLovedCount.text = getString(R.string.data_count_songs_format, stats.lovedCount)
        rb.overviewPlaylistCount.text = getString(R.string.data_count_playlists_format, stats.playlistCount)
        rb.overviewTotalSize.text = formatSize(stats.totalSize)
    }

    private fun bindSyncHero(
        rb: ActivityDataManagementRefreshedBinding,
        loggedIn: Boolean,
        syncState: cn.partialy.pm.sync.SyncPrefs.State,
        pendingOps: Int,
    ) {
        if (loggedIn) {
            rb.syncStatusBadge.text = getString(R.string.settings_data_sync_badge_synced, syncState.lastVersion)
            rb.syncStatusBadge.setBackgroundResource(R.drawable.bg_settings_pill_emerald_soft)
            rb.syncStatusBadge.setTextColor(ContextCompat.getColor(settingsHost, R.color.settings_tone_emerald_fg))
            val timeStr = if (syncState.lastSyncAt > 0L) {
                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(syncState.lastSyncAt))
            } else {
                getString(R.string.settings_not_synced)
            }
            rb.syncSummaryText.text = getString(R.string.settings_data_sync_sub_logged_in, timeStr, pendingOps)
            rb.btnQuickSync.text = getString(if (quickSyncing) R.string.settings_syncing else R.string.sync_now_button)
            rb.btnQuickSync.isEnabled = !quickSyncing
            rb.btnQuickSync.alpha = if (quickSyncing) 0.55f else 1f
        } else {
            rb.syncStatusBadge.setText(R.string.settings_data_sync_badge_guest)
            rb.syncStatusBadge.setBackgroundResource(R.drawable.bg_settings_pill_btn_muted)
            rb.syncStatusBadge.setTextColor(ContextCompat.getColor(settingsHost, R.color.search_text_secondary))
            rb.syncSummaryText.setText(R.string.settings_data_sync_sub_guest)
            rb.btnQuickSync.setText(R.string.sync_go_login_button)
            rb.btnQuickSync.isEnabled = true
            rb.btnQuickSync.alpha = 1f
        }
    }

    private fun performQuickSync() {
        val session = AccountSessionStore.read(settingsHost)
        if (!session.loggedIn) {
            LoginActivity.start(settingsHost)
            return
        }
        if (quickSyncing) return
        quickSyncing = true
        loadDataOverview()
        viewLifecycleOwner.lifecycleScope.launch {
            val state = syncManager.syncNow()
            quickSyncing = false
            loadDataOverview()
            if (state.lastError.isBlank()) {
                PmMessage.success(settingsHost, R.string.settings_sync_complete)
            } else {
                PmMessage.error(settingsHost, state.lastError)
            }
        }
    }

    private data class DataStats(
        val lovedCount: Int,
        val playlistCount: Int,
        val totalSize: Long,
    )

    private fun calculateDataStats(): DataStats {
        val filesDir = settingsHost.filesDir
        playlistCollectionManager.syncLegacyMirrorNow()
        val lovedSize = settingsHost.getDatabasePath("pm_local_music.db").takeIf { it.exists() }?.length() ?: 0L
        val lovedCount = settingsHost.loveManager.getLoveList().size

        val playlists = playlistCollectionManager.getAllPlaylists()
        val indexFile = File(filesDir, "collected_playlists.json")
        var playlistSize = if (indexFile.exists()) indexFile.length() else 0L
        val playlistCount = playlists.size

        filesDir.listFiles()
            ?.filter { it.name.startsWith("songs_") && it.name.endsWith(".json") }
            ?.forEach { playlistSize += it.length() }

        return DataStats(
            lovedCount = lovedCount,
            playlistCount = playlistCount,
            totalSize = lovedSize + playlistSize,
        )
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    // ==================== 删除数据 ====================

    private fun confirmDeleteAll() {
        PmMinimalDialog.show(
            context = settingsHost,
            title = getString(R.string.data_delete_confirm_title),
            message = getString(R.string.data_delete_confirm_msg),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            confirmColor = ContextCompat.getColor(settingsHost, R.color.red),
            onConfirm = { performDeleteAll() },
        )
    }

    private fun performDeleteAll() {
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                syncManager.clearLocalDataOnly()
            }
            loadDataOverview()
            PmMessage.success(settingsHost, R.string.data_delete_success)
        }
    }

    // ==================== 导出备份 (ZIP) ====================

    private fun startExport() {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        exportLauncher.launch("pm_backup_$ts.zip")
    }

    private fun performExport(uri: Uri) {
        exportBtnView.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val filesDir = settingsHost.filesDir
                val filesToPack = withContext(Dispatchers.IO) { collectExportFiles(filesDir) }
                if (filesToPack.isEmpty()) {
                    PmMessage.info(settingsHost, R.string.data_export_empty)
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    settingsHost.contentResolver.openOutputStream(uri)?.use { out ->
                        ZipOutputStream(BufferedOutputStream(out)).use { zip ->
                            for ((name, file) in filesToPack) {
                                zip.putNextEntry(ZipEntry(name))
                                file().use { it.copyTo(zip) }
                                zip.closeEntry()
                            }
                        }
                    }
                }
                val successText = getString(
                    R.string.data_export_success,
                    uri.lastPathSegment ?: getString(R.string.common_default_backup_filename),
                )
                PmMessage.success(settingsHost, successText)
            } catch (e: Exception) {
                e.printStackTrace()
                PmMessage.error(settingsHost, R.string.data_export_fail)
            } finally {
                exportBtnView.isEnabled = true
            }
        }
    }

    private fun collectExportFiles(filesDir: File): List<Pair<String, () -> java.io.InputStream>> {
        playlistCollectionManager.syncLegacyMirrorNow()
        val result = mutableListOf<Pair<String, () -> java.io.InputStream>>()
        if (settingsHost.loveManager.getLoveList().isNotEmpty()) {
            val bytes = settingsHost.loveManager.exportBackupBytes()
            result.add("loveList.json" to { bytes.inputStream() })
        }

        val playlistIndex = File(filesDir, "collected_playlists.json")
        if (playlistIndex.exists() && playlistIndex.length() > 2) {
            result.add("collected_playlists.json" to { playlistIndex.inputStream() })
            filesDir.listFiles()?.filter { it.name.startsWith("songs_") && it.name.endsWith(".json") }
                ?.forEach { result.add(it.name to { it.inputStream() }) }
        }
        return result
    }

    // ==================== 导入恢复 (ZIP) ====================

    private fun startImport() {
        importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
    }

    private fun confirmAndImport(uri: Uri) {
        PmMinimalDialog.show(
            context = settingsHost,
            title = getString(R.string.data_import_confirm_title),
            message = getString(R.string.data_import_confirm_msg),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            onConfirm = { performImport(uri) },
        )
    }

    private fun performImport(uri: Uri) {
        importBtnView.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { parseAndMerge(uri) }
                val successText = getString(
                    R.string.data_import_success,
                    result.lovedCount,
                    result.playlistCount,
                )
                PmMessage.success(settingsHost, successText)
                loadDataOverview()
            } catch (e: Exception) {
                e.printStackTrace()
                PmMessage.error(settingsHost, R.string.data_import_fail)
            } finally {
                importBtnView.isEnabled = true
            }
        }
    }

    private data class ImportResult(val lovedCount: Int, val playlistCount: Int)

    private fun parseAndMerge(uri: Uri): ImportResult {
        val filesDir = settingsHost.filesDir
        var lovedCount = 0
        var playlistCount = 0
        val songFiles = mutableMapOf<String, ByteArray>()

        settingsHost.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val bytes = zip.readBytes()
                    when {
                        entry.name == "loveList.json" -> {
                            lovedCount = mergeLoveList(bytes)
                        }
                        entry.name == "collected_playlists.json" -> {
                            playlistCount = mergePlaylistIndex(filesDir, bytes)
                        }
                        entry.name.startsWith("songs_") && entry.name.endsWith(".json") -> {
                            songFiles[entry.name] = bytes
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }

        for ((name, bytes) in songFiles) {
            mergeSongsFile(name, bytes)
        }
        playlistCollectionManager.reload()

        return ImportResult(lovedCount, playlistCount)
    }

    private fun mergeLoveList(importedBytes: ByteArray): Int {
        val type = object : TypeToken<List<SongInfo>>() {}.type
        val imported: List<SongInfo> = try {
            gson.fromJson(String(importedBytes), type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (imported.isEmpty()) return 0
        return settingsHost.loveManager.importSongs(imported)
    }

    private fun mergePlaylistIndex(filesDir: File, importedBytes: ByteArray): Int {
        val type = object : TypeToken<List<CollectedPlaylist>>() {}.type
        val imported: List<CollectedPlaylist> = try {
            gson.fromJson(String(importedBytes), type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (imported.isEmpty()) return 0

        val file = File(filesDir, "collected_playlists.json")
        val existing: List<CollectedPlaylist> = try {
            if (file.exists()) gson.fromJson(file.readText(), type) ?: emptyList() else emptyList()
        } catch (_: Exception) {
            emptyList()
        }

        val existingKeys = existing.map { "${it.type}:${it.id}" }.toHashSet()
        val newPlaylists = imported.filter { "${it.type}:${it.id}" !in existingKeys }
        if (newPlaylists.isNotEmpty()) {
            file.writeText(gson.toJson(existing + newPlaylists))
        }
        playlistCollectionManager.reload()
        return newPlaylists.size
    }

    private fun mergeSongsFile(fileName: String, importedBytes: ByteArray) {
        val type = object : TypeToken<List<SongInfo>>() {}.type
        val imported: List<SongInfo> = try {
            gson.fromJson(String(importedBytes), type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (imported.isEmpty()) return
        val playlistId = fileName.removePrefix("songs_").removeSuffix(".json")
        val result = playlistCollectionManager.addSongsToLocalPlaylistWithResult(playlistId, imported)
        check(result.failed.isEmpty()) { "备份歌单曲目合并失败：$playlistId" }
    }

    companion object {
        fun start(context: Context) {
            val intent = SettingsActivity.pageIntent(context, DataManagementFragment::class.java)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = false)
        }
    }

}
