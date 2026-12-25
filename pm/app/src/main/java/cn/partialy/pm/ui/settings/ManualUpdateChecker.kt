package cn.partialy.pm.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.model.UpdateInfo
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.dialog.SplashActionBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.AppUpdateInstaller
import cn.partialy.pm.utils.AppVersionComparator
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Shared manual update entry; automatic startup checks are not throttled by this gate. */
object ManualUpdateChecker {
    private val gate = ManualUpdateGate()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun configManager(): ConfigManager
    }

    @MainThread
    fun check(activity: AppCompatActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!gate.tryAcquire(SystemClock.elapsedRealtime())) {
            PmMessage.info(activity, R.string.page_update_latest)
            return
        }

        activity.lifecycleScope.launch {
            var loading: PmLoadingDialog.Handle? = null
            val info = try {
                loading = PmLoadingDialog.show(
                    activity,
                    activity.getString(R.string.check_update),
                    timeoutMs = null,
                )
                withTimeoutOrNull(PmLoadingDialog.DEFAULT_TIMEOUT_MS) {
                    val config = EntryPointAccessors.fromApplication(
                        activity.applicationContext, Dependencies::class.java,
                    ).configManager()
                    withContext(Dispatchers.IO) { config.getUpdateInfo() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                loading?.dismiss()
                gate.finish()
            }

            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (info == null) {
                PmMessage.error(activity, R.string.page_update_load_failed)
                return@launch
            }
            val localVersion = activity.packageManager.getPackageInfo(activity.packageName, 0)
                .versionName.orEmpty()
            val serverVersion = info.latestVersion?.trim().orEmpty()
            if (serverVersion.isNotEmpty() && AppVersionComparator.isServerVersionNewer(localVersion, serverVersion)) {
                UpdatePresentation(activity, info).show()
            } else {
                PmMessage.info(activity, R.string.page_update_latest)
            }
        }
    }

    /** Keep installer alive with its host, including returning from install permission settings. */
    private class UpdatePresentation(
        private val activity: AppCompatActivity,
        private val info: UpdateInfo,
    ) : DefaultLifecycleObserver {
        private var sheet: SplashActionBottomSheet.Handle? = null
        private var released = false
        private val installer = AppUpdateInstaller(
            activity = activity,
            callbacks = object : AppUpdateInstaller.Callbacks {
                override fun onDownloadProgress(
                    downloading: Boolean,
                    progress: Int,
                    text: String,
                    isBackup: Boolean,
                ) {
                    sheet?.updateDownloadProgress(downloading, progress, text, isBackup)
                }

                override fun onError(message: String) {
                    PmMessage.error(activity, message)
                }

                override fun onMessage(message: String) {
                    PmMessage.info(activity, message)
                }
            },
        )

        fun show() {
            activity.lifecycle.addObserver(this)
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
                onUpdateClick = { installer.startDownload(info.downloadUrl.orEmpty()) },
                onBackupClick = if (info.hasBackupDownload()) {
                    {
                        val config = EntryPointAccessors.fromApplication(
                            activity.applicationContext, Dependencies::class.java,
                        ).configManager()
                        installer.requestBackupDownload(info) { config.resolveBackupDownloadUrl(it) }
                    }
                } else {
                    null
                },
                onOfficialClick = { openOfficial() },
                onSkipClick = { release() },
            )
            sheet = handle
            installer.bindProgressBannerDialog(handle.dialog)
        }

        private fun openOfficial() {
            val url = info.officialUrl?.trim().orEmpty()
            if (!(url.startsWith("https://") || url.startsWith("http://"))) {
                PmMessage.error(activity, R.string.startup_official_url_empty)
                return
            }
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { PmMessage.error(activity, R.string.common_open_link_failed) }
        }

        override fun onResume(owner: LifecycleOwner) {
            installer.retryPendingInstall()
        }

        override fun onDestroy(owner: LifecycleOwner) = release()

        private fun release() {
            if (released) return
            released = true
            sheet?.dismiss()
            sheet = null
            installer.destroy()
            activity.lifecycle.removeObserver(this)
        }
    }
}
