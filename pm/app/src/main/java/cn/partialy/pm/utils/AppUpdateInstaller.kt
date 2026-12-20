package cn.partialy.pm.utils

import android.app.Dialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.model.UpdateInfo
import cn.partialy.pm.ui.banner.BannerHandle
import cn.partialy.pm.ui.banner.BannerPriority
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppUpdateInstaller(
    private val activity: AppCompatActivity,
    private val callbacks: Callbacks,
) {
    enum class DownloadRoute {
        NONE,
        PRIMARY,
        BACKUP,
    }

    interface Callbacks {
        fun onDownloadProgress(
            downloading: Boolean,
            progress: Int,
            text: String,
            isBackup: Boolean = false,
        )
        fun onError(message: String)
        fun onMessage(message: String) = Unit
    }

    private var pendingDownloadId: Long = -1L
    private var downloadReceiverRegistered = false
    private var downloadProgressJob: Job? = null
    private var backupResolveJob: Job? = null
    private var pendingInstallUri: Uri? = null
    private var activeRoute: DownloadRoute = DownloadRoute.NONE
    private var progressBannerDialog: Dialog? = null
    private var progressBannerHandle: BannerHandle? = null
    private var lastBannerSignature: String? = null

    fun bindProgressBannerDialog(dialog: Dialog?) {
        if (progressBannerDialog !== dialog) {
            dismissProgressBanner()
            progressBannerDialog = dialog
        }
    }

    fun isDownloading(): Boolean = pendingDownloadId > 0L || backupResolveJob?.isActive == true

    fun activeRoute(): DownloadRoute = activeRoute

    fun startDownload(
        rawUrl: String?,
        route: DownloadRoute = DownloadRoute.PRIMARY,
        replaceExisting: Boolean = false,
    ) {
        if (!replaceExisting) {
            pendingInstallUri?.let {
                installOrRequestPermission(it)
                return
            }

            if (pendingDownloadId > 0L || backupResolveJob?.isActive == true) {
                notifyProgress(
                    downloading = true,
                    progress = -1,
                    text = text(R.string.update_downloading),
                    isBackup = activeRoute == DownloadRoute.BACKUP,
                )
                return
            }
        } else {
            cancelActiveDownloadInternal()
        }

        val url = rawUrl?.trim().orEmpty()
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            activeRoute = DownloadRoute.NONE
            notifyProgress(false, -1, text(R.string.update_download_failed), isBackup = false)
            callbacks.onError(text(R.string.update_download_url_invalid))
            return
        }

        ensureDownloadReceiverRegistered()

        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(text(R.string.update_download_notification_title))
            .setDescription(text(R.string.update_download_notification_description))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setMimeType(APK_MIME_TYPE)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)

        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val enqueuedId = runCatching { dm.enqueue(request) }.getOrElse {
            activeRoute = DownloadRoute.NONE
            notifyProgress(false, -1, text(R.string.update_download_failed), isBackup = false)
            callbacks.onError(
                text(R.string.update_download_start_failed, it.message ?: text(R.string.common_unknown_error)),
            )
            return
        }

        activeRoute = route
        pendingDownloadId = enqueuedId
        startDownloadProgressPolling()
        val isBackup = route == DownloadRoute.BACKUP
        notifyProgress(true, 0, text(R.string.update_download_starting), isBackup = isBackup)
        callbacks.onMessage(text(R.string.update_download_started))
    }

    fun requestBackupDownload(
        info: UpdateInfo,
        resolveBackupUrl: suspend (UpdateInfo) -> String,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        pendingInstallUri?.let {
            installOrRequestPermission(it)
            return
        }
        if (backupResolveJob?.isActive == true || (activeRoute == DownloadRoute.BACKUP && pendingDownloadId > 0L)) {
            return
        }

        if (pendingDownloadId > 0L) {
            PmMinimalDialog.show(
                context = activity,
                title = text(R.string.startup_update_backup_confirm_title),
                message = text(R.string.startup_update_backup_confirm_message),
                cancelText = text(R.string.cancel),
                confirmText = text(R.string.dialog_ok),
                onConfirm = {
                    launchBackupDownload(info, resolveBackupUrl, cancelExisting = true)
                },
            )
        } else {
            launchBackupDownload(info, resolveBackupUrl, cancelExisting = false)
        }
    }

    private fun launchBackupDownload(
        info: UpdateInfo,
        resolveBackupUrl: suspend (UpdateInfo) -> String,
        cancelExisting: Boolean,
    ) {
        if (cancelExisting) {
            cancelActiveDownloadInternal()
        }
        backupResolveJob?.cancel()
        activeRoute = DownloadRoute.BACKUP
        notifyProgress(true, -1, text(R.string.startup_update_backup_resolving), isBackup = true)

        backupResolveJob = activity.lifecycleScope.launch {
            val resolved = try {
                withContext(Dispatchers.IO) { resolveBackupUrl(info) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activity.isFinishing || activity.isDestroyed) return@launch
                activeRoute = DownloadRoute.NONE
                notifyProgress(false, -1, text(R.string.update_download_failed), isBackup = false)
                callbacks.onError(
                    text(
                        R.string.startup_update_backup_resolve_failed,
                        e.message ?: text(R.string.common_unknown_error),
                    ),
                )
                return@launch
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            startDownload(resolved, route = DownloadRoute.BACKUP, replaceExisting = true)
        }
    }

    fun cancelCurrentDownload() {
        backupResolveJob?.cancel()
        backupResolveJob = null
        cancelActiveDownloadInternal()
        activeRoute = DownloadRoute.NONE
        notifyProgress(false, -1, "", isBackup = false)
    }

    fun retryPendingInstall() {
        val uri = pendingInstallUri ?: return
        if (canRequestPackageInstalls()) {
            pendingInstallUri = null
            openPackageInstaller(uri)
        }
    }

    fun destroy() {
        backupResolveJob?.cancel()
        backupResolveJob = null
        downloadProgressJob?.cancel()
        downloadProgressJob = null
        dismissProgressBanner()
        progressBannerDialog = null
        if (downloadReceiverRegistered) {
            activity.unregisterReceiver(downloadReceiver)
            downloadReceiverRegistered = false
        }
    }

    private fun cancelActiveDownloadInternal() {
        downloadProgressJob?.cancel()
        downloadProgressJob = null
        pendingInstallUri = null
        val oldId = pendingDownloadId
        pendingDownloadId = -1L
        if (oldId > 0L) {
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            runCatching { dm.remove(oldId) }
        }
    }

    private fun notifyProgress(downloading: Boolean, progress: Int, text: String, isBackup: Boolean) {
        if (downloading) {
            showOrUpdateProgressBanner(progress, isBackup)
        } else {
            dismissProgressBanner()
        }
        callbacks.onDownloadProgress(downloading, progress, text, isBackup)
    }

    private fun showOrUpdateProgressBanner(progress: Int, isBackup: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        val title = text(if (isBackup) R.string.update_banner_title_backup else R.string.update_banner_title)
        val content = if (progress >= 0) {
            text(R.string.update_banner_progress_content, progress)
        } else {
            text(R.string.update_banner_preparing_content)
        }
        val signature = "$title|$content"
        if (signature == lastBannerSignature && progressBannerHandle?.isShowing() == true) return
        lastBannerSignature = signature

        val spec = BannerSpec(
            id = PROGRESS_BANNER_ID,
            title = title,
            content = content,
            durationMs = null,
            priority = BannerPriority.HIGH,
            swipeDismissible = false,
            dismissOnClick = false,
        )
        val existing = progressBannerHandle
        if (existing != null && existing.isShowing()) {
            existing.update(spec)
            return
        }
        val dialog = progressBannerDialog?.takeIf { it.isShowing }
        progressBannerHandle = if (dialog != null) {
            PmNotificationBanner.showInDialog(activity, dialog, spec)
        } else {
            PmNotificationBanner.show(activity, spec)
        }
    }

    private fun dismissProgressBanner() {
        lastBannerSignature = null
        progressBannerHandle?.dismiss()
        progressBannerHandle = null
    }

    private fun ensureDownloadReceiverRegistered() {
        if (downloadReceiverRegistered) return
        ContextCompat.registerReceiver(
            activity,
            downloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED,
        )
        downloadReceiverRegistered = true
    }

    private val downloadReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (downloadId <= 0L || downloadId != pendingDownloadId) return
            handleDownloadComplete(downloadId)
        }
    }

    private fun handleDownloadComplete(downloadId: Long) {
        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val snapshot = queryDownload(downloadId)
        pendingDownloadId = -1L
        downloadProgressJob?.cancel()
        activeRoute = DownloadRoute.NONE

        if (snapshot?.status != DownloadManager.STATUS_SUCCESSFUL) {
            notifyProgress(false, -1, text(R.string.update_download_failed), isBackup = false)
            callbacks.onError(text(R.string.download_failed_retry))
            return
        }

        val uri = dm.getUriForDownloadedFile(downloadId)
        if (uri == null) {
            notifyProgress(false, -1, text(R.string.update_download_install_unavailable), isBackup = false)
            callbacks.onError(text(R.string.update_download_package_missing))
            return
        }

        notifyProgress(false, 100, text(R.string.update_download_ready_install), isBackup = false)
        installOrRequestPermission(uri)
    }

    private fun startDownloadProgressPolling() {
        downloadProgressJob?.cancel()
        downloadProgressJob = activity.lifecycleScope.launch {
            while (pendingDownloadId > 0L) {
                val currentId = pendingDownloadId
                val snapshot = queryDownload(currentId)
                if (currentId != pendingDownloadId) break
                if (snapshot != null) {
                    val progress = if (snapshot.total > 0L) {
                        ((snapshot.downloaded * 100) / snapshot.total).toInt().coerceIn(0, 100)
                    } else {
                        -1
                    }
                    val isBackup = activeRoute == DownloadRoute.BACKUP
                    when (snapshot.status) {
                        DownloadManager.STATUS_RUNNING,
                        DownloadManager.STATUS_PENDING,
                        DownloadManager.STATUS_PAUSED -> {
                            notifyProgress(
                                downloading = true,
                                progress = progress,
                                text = if (progress >= 0) {
                                    text(R.string.update_downloading_progress, progress)
                                } else {
                                    text(R.string.update_downloading)
                                },
                                isBackup = isBackup,
                            )
                        }
                        DownloadManager.STATUS_FAILED -> {
                            pendingDownloadId = -1L
                            activeRoute = DownloadRoute.NONE
                            notifyProgress(false, -1, text(R.string.update_download_failed), isBackup = false)
                            callbacks.onError(text(R.string.download_failed_retry))
                        }
                    }
                }
                delay(500)
            }
        }
    }

    private fun queryDownload(downloadId: Long): DownloadSnapshot? {
        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val query = DownloadManager.Query().setFilterById(downloadId)
        return runCatching {
            dm.query(query).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                DownloadSnapshot(
                    status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                )
            }
        }.getOrNull()
    }

    private fun installOrRequestPermission(uri: Uri) {
        if (canRequestPackageInstalls()) {
            openPackageInstaller(uri)
            return
        }

        pendingInstallUri = uri
        notifyProgress(false, 100, text(R.string.update_install_permission_required), isBackup = false)
        callbacks.onMessage(text(R.string.update_install_permission_required))
        val settingsIntent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${activity.packageName}"),
        )
        runCatching { activity.startActivity(settingsIntent) }
            .onFailure {
                callbacks.onError(
                    text(
                        R.string.update_install_settings_failed,
                        it.message ?: text(R.string.common_unknown_error),
                    ),
                )
            }
    }

    private fun canRequestPackageInstalls(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
    }

    private fun openPackageInstaller(uri: Uri) {
        val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { activity.startActivity(installIntent) }
            .onFailure {
                callbacks.onError(
                    text(
                        R.string.update_installer_open_failed,
                        it.message ?: text(R.string.common_unknown_error),
                    ),
                )
            }
    }

    private data class DownloadSnapshot(
        val status: Int,
        val total: Long,
        val downloaded: Long,
    )

    private fun text(resId: Int, vararg args: Any): String = activity.getString(resId, *args)

    companion object {
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val PROGRESS_BANNER_ID = "app_update_download_progress"
    }
}
