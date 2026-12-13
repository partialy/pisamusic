package cn.partialy.pm.ui.dialog

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.appshare.AppShareConfig
import cn.partialy.pm.appshare.AppShareRepository
import cn.partialy.pm.share.ShareQrBitmapFactory
import cn.partialy.pm.ui.message.PmMessage
import coil.load
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** App 推广链接按设备与当前账号隔离，歌曲分享仍使用独立链路。 */
object AppShareBottomSheet {
    fun show(activity: FragmentActivity, onDismiss: (() -> Unit)? = null) {
        val repository = EntryPointAccessors.fromApplication(
            activity.applicationContext,
            AppShareEntryPoint::class.java,
        ).appShareRepository()
        val dialog = PmBottomSheet.createDialog(activity)
        val root = activity.layoutInflater.inflate(R.layout.bottom_sheet_app_share, null)
        val icon = root.findViewById<ImageView>(R.id.shareInfoCoverView)
        val qr = root.findViewById<ImageView>(R.id.appShareQrImage)
        val qrOverlay = root.findViewById<View>(R.id.appShareQrOverlay)
        val progress = root.findViewById<View>(R.id.appShareProgress)
        val errorIcon = root.findViewById<View>(R.id.appShareErrorIcon)
        val overlayText = root.findViewById<TextView>(R.id.appShareOverlayText)
        val statusBanner = root.findViewById<View>(R.id.appShareStatusBanner)
        val status = root.findViewById<TextView>(R.id.appShareStatus)
        val retry = root.findViewById<TextView>(R.id.appShareRetry)
        val copy = root.findViewById<View>(R.id.appShareCopyButton)
        val more = root.findViewById<View>(R.id.appShareMoreButton)
        retry.paintFlags = retry.paintFlags or Paint.UNDERLINE_TEXT_FLAG

        var snapshot: AppShareConfig? = null
        var snapshotIdentity = repository.identity()
        var refreshJob: Job? = null
        var requestSequence = 0L
        var dismissed = false

        fun actionsEnabled(enabled: Boolean) {
            listOf(copy, more).forEach {
                it.isEnabled = enabled
                it.alpha = if (enabled) 1f else 0.4f
            }
        }

        fun renderInfo(config: AppShareConfig) {
            root.findViewById<TextView>(R.id.shareInfoTitleView).text = config.appName
            val verView = root.findViewById<TextView>(R.id.shareInfoDescriptionView)
            verView.text = config.version
            verView.isVisible = config.version.isNotBlank()
            root.findViewById<TextView>(R.id.appShareDescription).text = config.description
            icon.load(config.iconUrl.takeIf { it.isNotBlank() }) {
                placeholder(R.drawable.ic_pm_icon)
                error(R.drawable.ic_pm_icon)
                fallback(R.drawable.ic_pm_icon)
            }
        }

        fun showLoadingOverlay() {
            qrOverlay.isVisible = true
            progress.isVisible = true
            errorIcon.isVisible = false
            overlayText.setText(R.string.app_share_loading)
            statusBanner.isVisible = false
            retry.isVisible = false
        }

        fun showReady() {
            qrOverlay.isVisible = false
            progress.isVisible = false
            errorIcon.isVisible = false
            statusBanner.isVisible = false
            retry.isVisible = false
        }

        fun showBanner(isOfflineFallback: Boolean) {
            if (isOfflineFallback) {
                qrOverlay.isVisible = false
                statusBanner.setBackgroundResource(R.drawable.bg_app_share_status_offline)
                val color = ContextCompat.getColor(activity, R.color.settings_tone_amber_fg)
                status.setTextColor(color)
                retry.setTextColor(color)
                status.setText(R.string.app_share_offline_cached)
            } else {
                qrOverlay.isVisible = true
                progress.isVisible = false
                errorIcon.isVisible = true
                overlayText.text = "专属二维码暂不可用"
                statusBanner.setBackgroundResource(R.drawable.bg_app_share_status_error)
                val color = ContextCompat.getColor(activity, R.color.settings_tone_rose_fg)
                status.setTextColor(color)
                retry.setTextColor(color)
                status.setText(R.string.app_share_load_failed)
            }
            statusBanner.isVisible = true
            retry.isVisible = true
        }

        fun clearLink() {
            snapshot = null
            qr.setImageDrawable(null)
            actionsEnabled(false)
        }

        fun render(config: AppShareConfig, identity: AppShareRepository.Identity, bitmap: Bitmap) {
            snapshot = config
            snapshotIdentity = identity
            renderInfo(config)
            qr.setImageBitmap(bitmap)
            actionsEnabled(true)
        }

        fun currentSnapshot(): AppShareConfig? {
            if (repository.identity() != snapshotIdentity) {
                clearLink()
                return null
            }
            return snapshot
        }

        fun load() {
            refreshJob?.cancel()
            val sequence = ++requestSequence
            val identity = repository.identity()
            clearLink()
            snapshotIdentity = identity
            renderInfo(repository.displayConfig())
            showLoadingOverlay()
            refreshJob = activity.lifecycleScope.launch {
                try {
                    repository.cached(identity)?.let { cached ->
                        val bitmap = withContext(Dispatchers.Default) {
                            ShareQrBitmapFactory.create(cached.qrCodeText, 432)
                        }
                        if (sequence == requestSequence && repository.identity() == identity && !dismissed) {
                            render(cached, identity, bitmap)
                            qrOverlay.isVisible = false
                        }
                    }
                    val (receivedIdentity, config) = repository.refresh(identity)
                    val bitmap = withContext(Dispatchers.Default) {
                        ShareQrBitmapFactory.create(config.qrCodeText, 432)
                    }
                    if (sequence != requestSequence || repository.identity() != receivedIdentity || dismissed) return@launch
                    render(config, receivedIdentity, bitmap)
                    showReady()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (sequence != requestSequence || repository.identity() != identity || dismissed) return@launch
                    // 仅明确的连接不可达或超时允许离线；解析、TLS、HTTP 协议错误必须禁用旧码。
                    if (!canUseOfflineLink(error)) {
                        repository.clearCached(identity)
                        clearLink()
                    }
                    showBanner(isOfflineFallback = snapshot != null)
                }
            }
        }

        copy.setOnClickListener {
            val config = currentSnapshot() ?: return@setOnClickListener
            try {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(config.appName, config.copyText))
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                    PmMessage.success(activity, R.string.share_link_copied, dialog = dialog)
                }
            } catch (_: Exception) {
                PmMessage.error(activity, R.string.common_copy_failed, dialog = dialog)
            }
        }
        more.setOnClickListener {
            val config = currentSnapshot() ?: return@setOnClickListener
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, config.copyText)
            }
            try {
                activity.startActivity(Intent.createChooser(send, activity.getString(R.string.app_share_title)))
            } catch (_: ActivityNotFoundException) {
                PmMessage.warning(activity, R.string.app_share_no_target, dialog = dialog)
            }
        }
        retry.setOnClickListener { load() }
        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root.findViewById(R.id.appShareSheetRoot))
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f)
        }
        val lifecycleObserver = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                dialog.dismiss()
            }
        }
        activity.lifecycle.addObserver(lifecycleObserver)
        val identityObserver = repository.observeIdentity {
            if (!dismissed) load()
        }
        dialog.setOnDismissListener {
            dismissed = true
            requestSequence++
            refreshJob?.cancel()
            identityObserver.close()
            activity.lifecycle.removeObserver(lifecycleObserver)
            icon.load(null)
            onDismiss?.invoke()
        }
        dialog.show()
        PmMessage.register(dialog)
        load()
    }

    private fun canUseOfflineLink(error: Exception): Boolean =
        error is UnknownHostException || error is ConnectException ||
            error is NoRouteToHostException || error is SocketTimeoutException

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface AppShareEntryPoint {
        fun appShareRepository(): AppShareRepository
    }
}
