package cn.partialy.pm.announcement

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionOverlayCoordinator
import cn.partialy.pm.model.AnnouncementItem
import cn.partialy.pm.pmdoc.PmDocRenderer
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 首页与设置页共用的公告详情 Sheet。
 *
 * 启动自动展示使用 [automatic] 控制关闭方式和确认倒计时，手动打开可立即关闭。
 */
object AnnouncementDetailBottomSheet {

    fun show(
        activity: Activity,
        item: AnnouncementItem,
        automatic: Boolean = false,
        onConfirmed: () -> Unit = {},
        onCancelled: () -> Unit = {},
    ): BottomSheetDialog {
        val sheet = PmBottomSheet.createDialog(
            activity,
            cancelable = !automatic,
            draggable = !automatic,
        )
        val root = activity.layoutInflater.inflate(R.layout.layout_announcement_bottom_sheet, null)
        sheet.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)

        val handle = root.findViewById<View>(R.id.announcementDragHandle)
        handle?.isVisible = !automatic
        if (automatic) {
            val topPadding = (20f * activity.resources.displayMetrics.density).roundToInt()
            root.findViewById<View>(R.id.announcementHeader)?.updatePadding(top = topPadding)
        }

        var confirmed = false
        var hostController: PmActionOverlayCoordinator.HostController? = null
        fun confirm() {
            if (confirmed || !sheet.isShowing) return
            confirmed = true
            hostController?.markHostDismissed()
            onConfirmed()
            sheet.dismiss()
        }

        val scrollTarget = PmActionOverlayCoordinator.findScrollableChild(root)
        hostController = PmActionOverlayCoordinator.HostController(
            activity = activity,
            dialog = sheet,
            scrollView = scrollTarget,
            expandedFraction = 0.85f,
        )

        sheet.findViewById<TextView>(R.id.announcementTitle)?.text =
            activity.getString(R.string.announcement_system_title)

        val metaView = sheet.findViewById<TextView>(R.id.announcementMeta)
        val meta = listOfNotNull(
            item.publisher.takeIf { it.isNotBlank() },
            item.time.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        metaView?.visibility = if (meta.isBlank()) View.GONE else View.VISIBLE
        metaView?.text = meta

        sheet.findViewById<ViewGroup>(R.id.announcementContentContainer)?.let { container ->
            PmDocRenderer.render(
                container = container,
                doc = item.content,
                onAction = { action ->
                    if (!sheet.isShowing || confirmed) return@render
                    val result = hostController.execute(action)
                    if (!result.success) {
                        if (result.code != "BUSY" && result.code != "LOGIN_REQUIRED") {
                            PmMessage.error(activity, result.message ?: activity.getString(R.string.common_operation_failed))
                        }
                        return@render
                    }
                    if (PmActionOverlayCoordinator.shouldConfirmAnnouncementAfterAction(action)) {
                        confirm()
                    }
                },
            )
        }

        val confirmButton = sheet.findViewById<TextView>(R.id.confirmButton)
        val confirmText = item.confirmText.ifBlank {
            activity.getString(R.string.announcement_confirm_default)
        }
        val waitMilliseconds = if (automatic) item.waitSeconds.coerceAtLeast(0) * 1_000L else 0L
        var unlockAt = 0L
        confirmButton?.text = confirmText
        confirmButton?.isEnabled = waitMilliseconds == 0L
        confirmButton?.alpha = if (waitMilliseconds == 0L) 1f else 0.55f
        confirmButton?.setOnClickListener {
            if (SystemClock.elapsedRealtime() >= unlockAt) confirm()
        }

        val gotoButton = sheet.findViewById<TextView>(R.id.gotoButton)
        val buttonSpacer = sheet.findViewById<View>(R.id.buttonSpacer)
        val gotoAction = item.gotoAction
        val showGoto = item.showGotoButton && announcementOperation(gotoAction) != null
        gotoButton?.visibility = if (showGoto) View.VISIBLE else View.GONE
        buttonSpacer?.visibility = if (showGoto) View.VISIBLE else View.GONE
        gotoButton?.setOnClickListener {
            if (!showGoto || !sheet.isShowing || confirmed || gotoAction == null) return@setOnClickListener
            val result = hostController.execute(gotoAction)
            if (!result.success) {
                if (result.code != "BUSY" && result.code != "LOGIN_REQUIRED") {
                    PmMessage.error(activity, result.message ?: activity.getString(R.string.common_operation_failed))
                }
                return@setOnClickListener
            }
            if (!PmActionOverlayCoordinator.isOverlayAction(gotoAction)) {
                confirm()
            }
        }

        val refreshCountdown = object : Runnable {
            override fun run() {
                val button = confirmButton ?: return
                if (!sheet.isShowing) return
                val remainingMs = (unlockAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                button.isEnabled = remainingMs == 0L
                button.alpha = if (remainingMs == 0L) 1f else 0.55f
                button.text = if (remainingMs == 0L) confirmText else {
                    activity.getString(R.string.announcement_confirm_countdown, confirmText, (remainingMs + 999L) / 1_000L)
                }
                if (remainingMs > 0L) {
                    button.postDelayed(this, (remainingMs - 1L) % 1_000L + 1L)
                }
            }
        }
        sheet.setOnShowListener {
            PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f)
        }
        sheet.setOnDismissListener {
            hostController.markHostDismissed()
            confirmButton?.removeCallbacks(refreshCountdown)
            if (!confirmed) onCancelled()
        }
        sheet.show()
        PmMessage.register(sheet)
        if (waitMilliseconds > 0L) {
            unlockAt = SystemClock.elapsedRealtime() + waitMilliseconds
            refreshCountdown.run()
        }
        return sheet
    }

}
