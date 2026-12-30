package cn.partialy.pm.ui.discover.qa

import android.app.Activity
import android.view.View
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionOverlayCoordinator
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 问答详情 BottomSheet（手机端 90% 固定展开，内部正文/评论/输入栏委托 QaDetailPanelController）：
 * - 仅顶部标题栏可下拉收起，避免与内部长列表滚动冲突
 * - 动作返回恢复：触发 redemption 等弹层动作时临时隐藏当前 Sheet，目标弹层 dismiss 后自动恢复
 */
class QaDetailBottomSheet(
    private val activity: Activity,
    private val viewModel: DiscoverFaqViewModel,
    private val onDismissed: () -> Unit,
) {
    private var dialog: BottomSheetDialog? = null
    private var panelController: QaDetailPanelController? = null
    private var dismissedByUser = false
    private var tempHiddenForOverlay = false
    private var savedScrollY = 0
    private var overlayHostController: PmActionOverlayCoordinator.HostController? = null

    fun show(initialState: DiscoverFaqUiState) {
        if (activity.isFinishing || activity.isDestroyed) return

        val sheet = PmBottomSheet.createDialog(activity, cancelable = true, draggable = true)
        dialog = sheet

        val panel = QaDetailPanelController(
            activity = activity,
            viewModel = viewModel,
            embedded = false,
            onInlineAction = ::handleInlineAction,
            onCloseClick = { sheet.dismiss() },
            messageDialogProvider = { dialog },
        )
        panelController = panel

        panel.scrollView.setOnTouchListener { v, _ ->
            sheet.behavior.isDraggable = false
            v.performClick()
            false
        }
        panel.headerView.setOnTouchListener { _, _ ->
            sheet.behavior.isDraggable = true
            false
        }

        sheet.setContentView(panel.rootView)
        PmBottomSheet.bindIme(
            dialog = sheet,
            contentRoot = panel.rootView,
            mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            fixedHeightFraction = 0.90f,
            alwaysHiddenOnShow = true,
        )

        sheet.behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                if (newState == BottomSheetBehavior.STATE_HIDDEN && !tempHiddenForOverlay) {
                    dismissedByUser = true
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
        })

        sheet.setOnShowListener {
            PmBottomSheet.configureExpanded(sheet, fixedHeightFraction = 0.90f)
            if (savedScrollY > 0) {
                panel.scrollView.post { panel.scrollView.scrollTo(0, savedScrollY) }
            }
        }
        overlayHostController = PmActionOverlayCoordinator.HostController(
            activity = activity,
            dialog = sheet,
            scrollView = panel.scrollView,
            fixedHeightFraction = 0.90f,
        )
        sheet.setOnDismissListener {
            if (overlayHostController?.isTemporarilyHidden() == true || tempHiddenForOverlay) return@setOnDismissListener
            overlayHostController?.markHostDismissed()
            overlayHostController = null
            panelController = null
            dismissedByUser = true
            dialog = null
            onDismissed()
        }

        panel.render(initialState)
        sheet.show()
        PmMessage.register(sheet)
    }

    fun render(state: DiscoverFaqUiState) {
        if (dialog == null) return
        panelController?.render(state)
    }

    private fun handleInlineAction(binding: PmActionBinding) {
        val controller = overlayHostController ?: return
        val result = controller.execute(binding)
        if (!result.success) {
            if (result.code != "BUSY" && result.code != "LOGIN_REQUIRED") {
                PmMessage.error(activity, result.message ?: activity.getString(R.string.common_operation_failed))
            }
            return
        }
        if (PmActionOverlayCoordinator.shouldDismissHostSheetAfterAction(binding)) {
            dismiss()
        }
    }

    fun dismiss() {
        dismissedByUser = true
        tempHiddenForOverlay = false
        val sheet = dialog ?: return
        dialog = null
        panelController = null
        PmMessage.unregister(sheet)
        sheet.dismiss()
    }
}
