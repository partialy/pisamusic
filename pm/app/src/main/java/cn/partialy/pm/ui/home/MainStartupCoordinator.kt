package cn.partialy.pm.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.R
import cn.partialy.pm.activity.FeedbackHistoryActivity
import cn.partialy.pm.activity.ServiceInterceptActivity
import cn.partialy.pm.directmessage.DirectMessageCheckSource
import cn.partialy.pm.directmessage.DirectMessageCoordinator
import cn.partialy.pm.feedback.FeedbackUnreadStore
import cn.partialy.pm.im.ImSessionCoordinator
import cn.partialy.pm.notification.NotificationUnreadStore
import cn.partialy.pm.model.AndroidStartupData
import cn.partialy.pm.model.AndroidStartupRequest
import cn.partialy.pm.model.AnnouncementItem
import cn.partialy.pm.model.DeviceReportResult
import cn.partialy.pm.model.StartupAccountPayload
import cn.partialy.pm.network.auth.formatAccountBanMessage
import cn.partialy.pm.model.UpdateInfo
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.StartupSnapshotStore
import cn.partialy.pm.sync.SyncPrefs
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SplashActionBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.utils.AppUpdateInstaller
import cn.partialy.pm.utils.AppVersionComparator
import cn.partialy.pm.utils.ServerDevicePrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

/**
 * 主界面启动任务与按需弹窗协调器：
 * - 优先消费 [StartupSnapshotStore] 中由启动页聚合接口拉回的内存快照（零等待按需弹窗）；
 * - 若未命中快照（异常恢复等场景），自动降级回单接口兜底；
 * - 首页手动下拉直接消费重新获取的聚合快照，复用同一套弹窗顺序；
 * - 按序编排主界面启动弹窗：协议校验（仅未同意或版本变更）-> 版本升级 Sheet -> 专属消息 -> 未读公告。
 */
class MainStartupCoordinator(
    private val activity: AppCompatActivity,
    private val configManager: ConfigManager,
    private val startupSnapshotStore: StartupSnapshotStore,
    private val directMessageCoordinator: DirectMessageCoordinator,
    private val feedbackReplyCoordinator: FeedbackReplyCoordinator,
    private val imSessionCoordinator: ImSessionCoordinator? = null,
    private val isLocalMode: () -> Boolean,
    private val showUnreadAnnouncements: suspend (List<AnnouncementItem>?) -> Unit,
    private val onStartupReady: () -> Unit = {},
    private val onStartupFinished: () -> Unit = {},
) {
    private var startupTriggered = false
    private var startupJob: Job? = null
    private var latestDownloadUrl: String = ""
    private var latestOfficialUrl: String = ""
    private var updateSheetHandle: SplashActionBottomSheet.Handle? = null

    private val appUpdateInstaller = AppUpdateInstaller(
        activity = activity,
        callbacks = object : AppUpdateInstaller.Callbacks {
            override fun onDownloadProgress(
                downloading: Boolean,
                progress: Int,
                text: String,
                isBackup: Boolean,
            ) {
                activity.runOnUiThread {
                    updateSheetHandle?.updateDownloadProgress(downloading, progress, text, isBackup)
                }
            }

            override fun onError(message: String) {
                PmMessage.error(activity, message)
            }

            override fun onMessage(message: String) {
                PmMessage.info(activity, message)
            }
        },
    )

    fun startIfNeeded(savedInstanceState: Bundle?, skipStartupNotices: Boolean, needsStartupReady: Boolean = false) {
        if ((savedInstanceState != null && !needsStartupReady) || startupTriggered) return
        startupTriggered = true
        activity.lifecycleScope.launch(Dispatchers.IO) { cn.partialy.pm.conceptvip.schedule.ConceptVipStartupCoordinator.onAppStartup(activity.applicationContext) }

        val snapshot = if (!isLocalMode()) startupSnapshotStore.consume() else null.also {
            startupSnapshotStore.clear()
        }

        if (isLocalMode()) {
            FeedbackUnreadStore.clear()
            NotificationUnreadStore.clear()
            imSessionCoordinator?.onLocalModeEntered()
        }

        startupJob = activity.lifecycleScope.launch {
            if (snapshot != null) {
                applyAccountPayload(snapshot.account)
                presentStartupSnapshot(snapshot, skipStartupNotices, onReady = onStartupReady, onFinished = onStartupFinished)
                return@launch
            }
            if (!isLocalMode() && !configManager.hasFreshBootstrapInProcess()) {
                val restoredSnapshot = runCatching {
                    withContext(Dispatchers.IO) {
                        val session = AccountSessionStore.read(activity)
                        val request = AndroidStartupRequest(
                            device = DeviceInfoCollector.build(activity),
                            agreementVersion = StartupAgreementPrefs.readAcceptedVersion(activity),
                            unreadFeedbackReplyLimit = 10,
                            sidebarMenuSchemaVersion = 3,
                        )
                        configManager.revalidateRestoredRuntimeIfNeeded(
                            request = request,
                            bearerToken = session.token.takeIf { session.loggedIn },
                            saveSnapshotForNotices = false,
                        )
                    }
                }.onFailure { error ->
                    if (error.isServiceUnavailable()) {
                        navigateToServiceUnavailableIntercept(error)
                    }
                }.getOrNull()
                if (activity.isFinishing || activity.isDestroyed) return@launch
                if (restoredSnapshot != null) {
                    ServerDevicePrefs.saveReportIdentity(
                        activity,
                        restoredSnapshot.device.id,
                        restoredSnapshot.device.messageToken,
                    )
                    applyAccountPayload(restoredSnapshot.account)
                    presentStartupSnapshot(restoredSnapshot, skipStartupNotices, onReady = onStartupReady, onFinished = onStartupFinished)
                    return@launch
                }
            }
            if (!isLocalMode()) {
                refreshAccountSessionIfNeeded()
            }
            if (!checkAgreementOnStartup()) return@launch
            if (isLocalMode()) {
                onStartupReady()
                if (!activity.isFinishing && !activity.isDestroyed) onStartupFinished()
                return@launch
            }

            if (!reportDeviceAndCheckIntercept()) return@launch
            if (!checkAndShowUpdateIfNeeded()) return@launch
            if (!activity.isFinishing && !activity.isDestroyed) onStartupReady()

            if (!skipStartupNotices && !activity.isFinishing && !activity.isDestroyed) {
                directMessageCoordinator.checkAndShow(activity, DirectMessageCheckSource.STARTUP)
                showUnreadAnnouncements(null)
            }
            if (!activity.isFinishing && !activity.isDestroyed) onStartupFinished()
        }
    }

    fun refreshFromHome() {
        if (isLocalMode() || configManager.isLocalMode() || startupJob?.isActive == true) return
        startupJob = activity.lifecycleScope.launch {
            val feedbackRevision = FeedbackUnreadStore.revision
            val requestedSession = AccountSessionStore.read(activity)
            val snapshot = try {
                withContext(Dispatchers.IO) {
                    configManager.refreshStartupBootstrap(
                        request = AndroidStartupRequest(
                            device = DeviceInfoCollector.build(activity),
                            agreementVersion = StartupAgreementPrefs.readAcceptedVersion(activity),
                        ),
                        bearerToken = requestedSession.token.takeIf { requestedSession.loggedIn },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isLocalMode() && !configManager.isLocalMode()) {
                    if (error.isServiceUnavailable()) {
                        navigateToServiceUnavailableIntercept(error)
                    } else {
                        PmMessage.error(activity, R.string.home_startup_refresh_failed)
                    }
                }
                return@launch
            }
            if (isLocalMode() || configManager.isLocalMode() || activity.isFinishing || activity.isDestroyed) {
                return@launch
            }

            ServerDevicePrefs.saveReportIdentity(activity, snapshot.device.id, snapshot.device.messageToken)
            val accountGeneration = synchronized(AccountSessionStore.libraryBoundary) {
                val currentSession = AccountSessionStore.read(activity)
                if (currentSession.token != requestedSession.token || currentSession.user.id != requestedSession.user.id) {
                    null
                } else {
                    applyAccountPayload(snapshot.account)
                    AccountSessionStore.libraryGeneration
                }
            }
            presentStartupSnapshot(snapshot, skipStartupNotices = false, feedbackRevision = feedbackRevision) {
                accountGeneration == AccountSessionStore.libraryGeneration
            }
        }
    }

    private suspend fun presentStartupSnapshot(
        snapshot: AndroidStartupData,
        skipStartupNotices: Boolean,
        onReady: () -> Unit = {},
        onFinished: () -> Unit = {},
        feedbackRevision: Long = FeedbackUnreadStore.revision,
        canShowDirectMessages: () -> Boolean = { true },
    ) {
        // 热刷新旧快照不得覆盖刚确认的已读状态或另一个账号的红点。
        val currentSession = AccountSessionStore.read(activity)
        if (!currentSession.loggedIn) {
            FeedbackUnreadStore.clear()
            NotificationUnreadStore.clear()
            imSessionCoordinator?.onAccountChanged(null)
        } else if (canShowDirectMessages()) {
            val unread = snapshot.unreadFeedbackReplies
            FeedbackUnreadStore.replaceIfCurrent(feedbackRevision, unread?.total ?: 0,
                unread?.items.orEmpty().map { it.id }.toSet())
            NotificationUnreadStore.update(
                snapshot.notifications?.unreadCount ?: 0,
                snapshot.notifications?.latestAt,
            )
            imSessionCoordinator?.onStartupSummary(currentSession.user.id, snapshot.im)
        }

        if (snapshot.device.isCurrentlyLocked()) {
            if (!activity.isFinishing && !activity.isDestroyed) {
                ServiceInterceptActivity.startForDeviceLocked(
                    activity = activity,
                    report = snapshot.device,
                    message = snapshot.device.lockedMessage(activity),
                )
            }
            return
        }

        if (!checkSnapshotAgreement(snapshot)) return
        if (!presentUpdateIfNewer(snapshot.update)) return
        if (!activity.isFinishing && !activity.isDestroyed) onReady()
        if (!skipStartupNotices && !activity.isFinishing && !activity.isDestroyed) {
            // 弹窗顺序：专属消息 > 反馈回复 > 公告
            if (canShowDirectMessages()) {
                directMessageCoordinator.showStartupMessages(activity, snapshot.unreadMessages)
            }
            if (!activity.isFinishing && !activity.isDestroyed) {
                snapshot.unreadFeedbackReplies?.takeIf { canShowDirectMessages() }?.let { unreadReplies ->
                    feedbackReplyCoordinator.presentIfNeeded(activity, unreadReplies.copy(total = FeedbackUnreadStore.count)) {
                        FeedbackHistoryActivity.start(activity)
                    }
                }
            }
            showUnreadAnnouncements(snapshot.announcements)
        }
        if (!activity.isFinishing && !activity.isDestroyed) onFinished()
    }

    private fun applyAccountPayload(account: StartupAccountPayload) {
        val currentSession = AccountSessionStore.read(activity)
        when (account.status) {
            "refreshed" -> {
                val refreshed = account.session ?: return
                if (!currentSession.loggedIn) return
                if (refreshed.user.id != currentSession.user.id) {
                    SyncPrefs.clearAccountState(activity)
                    FeedbackUnreadStore.clear()
                    NotificationUnreadStore.clear()
                    feedbackReplyCoordinator.reset()
                }
                AccountSessionStore.save(activity, refreshed)
            }

            "expired" -> {
                if (currentSession.loggedIn) {
                    SyncPrefs.clearAccountState(activity)
                    AccountSessionStore.clear(activity)
                    FeedbackUnreadStore.clear()
                    NotificationUnreadStore.clear()
                    feedbackReplyCoordinator.reset()
                    account.restriction?.takeIf { it.reason == "ACCOUNT_BANNED" }?.let {
                        PmMessage.error(activity, formatAccountBanMessage(activity, it.banExpiresAt))
                    }
                }
            }
        }
    }

    private suspend fun checkSnapshotAgreement(snapshot: AndroidStartupData): Boolean {
        val agreement = snapshot.agreement
        val localMatches = StartupAgreementPrefs.isAgreementAccepted(activity, agreement.version)
        if (agreement.acceptedUpToDate && localMatches) {
            return true
        }
        val title = agreement.title.ifBlank { activity.getString(R.string.startup_fallback_agreement_title) }
        val content = agreement.content.ifBlank { activity.getString(R.string.startup_fallback_agreement_text) }
        return awaitAgreementDialog(title, content, agreement.version)
    }

    fun onResume() {
        appUpdateInstaller.retryPendingInstall()
    }

    fun onDestroy() {
        startupJob?.cancel()
        appUpdateInstaller.destroy()
        updateSheetHandle?.dismiss()
        updateSheetHandle = null
    }

    private suspend fun checkAgreementOnStartup(): Boolean {
        val localAcceptedAny = StartupAgreementPrefs.isAgreementAccepted(activity)
        if (isLocalMode()) {
            if (!localAcceptedAny) {
                return awaitAgreementDialog(
                    title = activity.getString(R.string.startup_fallback_agreement_title),
                    content = activity.getString(R.string.startup_fallback_agreement_text),
                    version = StartupAgreementPrefs.DEFAULT_AGREEMENT_VERSION,
                )
            }
            return true
        }

        val agreementResult = runCatching {
            withContext(Dispatchers.IO) {
                configManager.getAgreementInfo()
            }
        }
        return agreementResult.fold(
            onSuccess = { info ->
                if (!StartupAgreementPrefs.isAgreementAccepted(activity, info.version)) {
                    awaitAgreementDialog(info.title, info.content, info.version)
                } else {
                    true
                }
            },
            onFailure = { error ->
                if (error.isServiceUnavailable()) {
                    navigateToServiceUnavailableIntercept(error)
                    false
                } else if (!localAcceptedAny) {
                    awaitAgreementDialog(
                        title = activity.getString(R.string.startup_fallback_agreement_title),
                        content = activity.getString(R.string.startup_fallback_agreement_text),
                        version = StartupAgreementPrefs.DEFAULT_AGREEMENT_VERSION,
                    )
                } else {
                    true
                }
            },
        )
    }

    private suspend fun awaitAgreementDialog(
        title: String,
        content: String,
        version: Long,
    ): Boolean = suspendCancellableCoroutine { cont ->
        if (activity.isFinishing || activity.isDestroyed) {
            if (cont.isActive) cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val dialog = PmMinimalDialog.show(
            context = activity,
            title = title,
            message = content,
            cancelText = activity.getString(R.string.startup_agreement_exit),
            confirmText = activity.getString(R.string.startup_agreement_accept),
            cancelColor = ContextCompat.getColor(activity, R.color.pm_dialog_danger),
            confirmColor = ContextCompat.getColor(activity, R.color.pm_dialog_confirm),
            widthDp = 340,
            messageGravity = Gravity.START,
            messageSelectable = true,
            messageMaxHeightDp = 420,
            cancelable = false,
            onCancel = {
                if (cont.isActive) cont.resume(false)
                activity.finishAffinity()
            },
            onConfirm = {
                StartupAgreementPrefs.setAgreementAccepted(activity, true, version)
                if (cont.isActive) cont.resume(true)
            },
        )
        cont.invokeOnCancellation {
            if (dialog.isShowing) dialog.dismiss()
        }
    }

    private suspend fun reportDeviceAndCheckIntercept(): Boolean {
        val reportResult = runCatching {
            withContext(Dispatchers.IO) {
                val body = DeviceInfoCollector.build(activity)
                configManager.reportDevice(body)
            }
        }
        return reportResult.fold(
            onSuccess = { report ->
                ServerDevicePrefs.saveReportIdentity(activity, report.id, report.messageToken)
                if (report.isCurrentlyLocked()) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        ServiceInterceptActivity.startForDeviceLocked(
                            activity = activity,
                            report = report,
                            message = report.lockedMessage(activity),
                        )
                    }
                    false
                } else {
                    true
                }
            },
            onFailure = { error ->
                if (error.isServiceUnavailable()) {
                    navigateToServiceUnavailableIntercept(error)
                    false
                } else {
                    true
                }
            },
        )
    }

    private suspend fun checkAndShowUpdateIfNeeded(): Boolean {
        val updateResult = runCatching {
            withContext(Dispatchers.IO) {
                configManager.getUpdateInfo()
            }
        }
        val updateInfo = updateResult.getOrElse { error ->
            if (error.isServiceUnavailable()) {
                navigateToServiceUnavailableIntercept(error)
                return false
            }
            return true
        }
        return presentUpdateIfNewer(updateInfo)
    }

    private suspend fun presentUpdateIfNewer(updateInfo: UpdateInfo): Boolean {
        val localVersion = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
        val serverVersion = updateInfo.latestVersion?.trim().orEmpty()
        val shouldPromptUpdate = !BuildConfig.DEBUG &&
            serverVersion.isNotEmpty() &&
            AppVersionComparator.isServerVersionNewer(localVersion, serverVersion)
        if (!shouldPromptUpdate) return true
        return awaitUpdateSheet(updateInfo)
    }

    private suspend fun awaitUpdateSheet(initialInfo: UpdateInfo): Boolean =
        suspendCancellableCoroutine { cont ->
            if (activity.isFinishing || activity.isDestroyed) {
                if (cont.isActive) cont.resume(false)
                return@suspendCancellableCoroutine
            }

            fun presentSheet(info: UpdateInfo) {
                latestDownloadUrl = info.downloadUrl.orEmpty()
                latestOfficialUrl = info.officialUrl.orEmpty()
                updateSheetHandle?.dismiss()
                val handle = SplashActionBottomSheet.showUpdate(
                    activity = activity,
                    latestVersion = info.latestVersion,
                    updateTime = info.updateTime,
                    updateContent = info.updateContent,
                    forceUpdate = info.forceUpdate,
                    appName = info.appName,
                    appIconUrl = info.appIconUrl,
                    previewImages = info.safePreviewImages(),
                    skipButtonText = info.skipButtonText,
                    skipButtonColor = info.skipButtonColor,
                    updateButtonText = info.updateButtonText,
                    updateButtonColor = info.updateButtonColor,
                    backupButtonText = info.backupButtonText,
                    backupButtonColor = info.backupButtonColor,
                    backupDownloadAvailable = info.hasBackupDownload(),
                    onUpdateClick = {
                        appUpdateInstaller.startDownload(latestDownloadUrl)
                    },
                    onBackupClick = if (info.hasBackupDownload()) {
                        {
                            appUpdateInstaller.requestBackupDownload(info) {
                                configManager.resolveBackupDownloadUrl(it)
                            }
                        }
                    } else {
                        null
                    },
                    onOfficialClick = {
                        openOfficialSite()
                    },
                    onSkipClick = {
                        activity.lifecycleScope.launch {
                            val latestCheck = runCatching {
                                withContext(Dispatchers.IO) { configManager.getUpdateInfo() }
                            }
                            latestCheck.fold(
                                onSuccess = { latest ->
                                    val localVersion = activity.packageManager
                                        .getPackageInfo(activity.packageName, 0).versionName.orEmpty()
                                    val latestVer = latest.latestVersion?.trim().orEmpty()
                                    val stillNewer = !BuildConfig.DEBUG &&
                                        latestVer.isNotEmpty() &&
                                        AppVersionComparator.isServerVersionNewer(localVersion, latestVer)
                                    if (stillNewer && latest.forceUpdate) {
                                        presentSheet(latest.copy(forceUpdate = true))
                                        return@fold
                                    }
                                    appUpdateInstaller.bindProgressBannerDialog(null)
                                    updateSheetHandle?.dismiss()
                                    updateSheetHandle = null
                                    if (cont.isActive) cont.resume(true)
                                },
                                onFailure = { err ->
                                    if (err.isServiceUnavailable()) {
                                        appUpdateInstaller.bindProgressBannerDialog(null)
                                        updateSheetHandle?.dismiss()
                                        updateSheetHandle = null
                                        navigateToServiceUnavailableIntercept(err)
                                        if (cont.isActive) cont.resume(false)
                                        return@fold
                                    }
                                    appUpdateInstaller.bindProgressBannerDialog(null)
                                    updateSheetHandle?.dismiss()
                                    updateSheetHandle = null
                                    if (cont.isActive) cont.resume(true)
                                },
                            )
                        }
                    },
                )
                updateSheetHandle = handle
                appUpdateInstaller.bindProgressBannerDialog(handle.dialog)
            }

            presentSheet(initialInfo)
            cont.invokeOnCancellation {
                updateSheetHandle?.dismiss()
                updateSheetHandle = null
            }
        }

    private fun refreshAccountSessionIfNeeded() {
        val session = AccountSessionStore.read(activity)
        if (!session.loggedIn) return
        activity.lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                configManager.refreshAccountTokenSingleFlight(
                    context = activity,
                    failedToken = null,
                    expectedUserId = session.user.id,
                    clearOnAuthExpired = true,
                )
            }
        }
    }

    private fun openOfficialSite() {
        val url = latestOfficialUrl.trim()
        if (url.isEmpty()) {
            showStartupErrorDialog(activity.getString(R.string.startup_official_url_empty))
            return
        }
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    private fun showStartupErrorDialog(message: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        PmMinimalDialog.show(
            context = activity,
            title = activity.getString(R.string.startup_error_title),
            message = message,
            confirmText = activity.getString(R.string.dialog_ok),
            singleButton = true,
            cancelable = false,
            onConfirm = { activity.finishAffinity() },
        )
    }

    private fun navigateToServiceUnavailableIntercept(error: Throwable) {
        if (activity.isFinishing || activity.isDestroyed) return
        val apiError = error as? ConfigManager.ApiException
        ServiceInterceptActivity.startForServiceUnavailable(
            activity = activity,
            message = error.message ?: activity.getString(R.string.startup_unavailable_title),
            code = apiError?.code ?: -233,
        )
    }

    companion object {
        internal fun Throwable.isServiceUnavailable(): Boolean {
            val apiError = this as? ConfigManager.ApiException ?: return false
            return apiError.code == -233
        }

        internal fun Throwable.isAccountAuthExpired(): Boolean {
            val apiError = this as? ConfigManager.ApiException ?: return false
            return apiError.httpStatus == 401 || apiError.code == 401
        }

        internal fun DeviceReportResult.isCurrentlyLocked(
            nowMillis: Long = System.currentTimeMillis(),
        ): Boolean {
            if (!locked) return false
            val endTime = lockEndTime ?: return true
            return endTime > nowMillis
        }

        internal fun DeviceReportResult.lockedMessage(context: Context): String {
            val endTime = lockEndTime ?: return context.getString(R.string.startup_device_banned)
            val formatted = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(endTime))
            return context.getString(R.string.startup_device_banned_until, formatted)
        }
    }
}
