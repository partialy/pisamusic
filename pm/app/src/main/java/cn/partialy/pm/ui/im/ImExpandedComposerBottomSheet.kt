package cn.partialy.pm.ui.im

import android.app.Activity
import android.view.LayoutInflater
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import cn.partialy.pm.R
import cn.partialy.pm.databinding.SheetImExpandedComposerBinding
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmSheetImeConfig
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 聊天长文放大编辑 BottomSheet：
 * - 统一复用 PmBottomSheet 24dp 顶圆角 + 拖拽柄 + 右上角 v 收起按钮；
 * - 接入 PmImeWindowMode.SHEET_INTERNAL_COMPRESS 逐帧压缩中间编辑区；
 * - 与底部输入栏草稿双向同步，底栏提供「图片 / 拍摄 / 文件 / 表情 + 发送」。
 */
class ImExpandedComposerBottomSheet(
    private val activity: Activity,
    private val maxTextLength: Int,
    private val onDraftChanged: (String) -> Unit,
    private val onSend: (String) -> Unit,
    private val onDismissed: () -> Unit = {},
) {
    private var dialog: BottomSheetDialog? = null
    private var binding: SheetImExpandedComposerBinding? = null
    private var syncing = false

    fun show(initialText: String, selectionStart: Int = initialText.length) {
        dismiss()
        val b = SheetImExpandedComposerBinding.inflate(LayoutInflater.from(activity))
        val sheet = PmBottomSheet.createDialog(
            context = activity,
            imeConfig = PmSheetImeConfig(
                mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
                fixedHeightFraction = 0.88f,
                alwaysHiddenOnShow = false,
            ),
            dragHandle = b.expandedHeader,
        ).apply { setCanceledOnTouchOutside(false) }
        binding = b
        dialog = sheet

        syncing = true
        b.expandedInput.setText(initialText)
        b.expandedInput.setSelection(selectionStart.coerceIn(0, initialText.length))
        syncing = false
        updateCharCounterAndSend(b, initialText)

        b.expandedInput.doAfterTextChanged { editable ->
            val current = editable?.toString().orEmpty()
            updateCharCounterAndSend(b, current)
            if (!syncing) {
                onDraftChanged(current)
            }
        }

        b.expandedCollapseBtn.setOnClickListener {
            PmImeActions.hide(b.expandedInput)
            sheet.dismiss()
        }

        val soonAction = { PmMessage.info(activity, R.string.im_feature_coming_soon, dialog = sheet) }
        b.expandedImageBtn.setOnClickListener { soonAction() }
        b.expandedCameraBtn.setOnClickListener { soonAction() }
        b.expandedFileBtn.setOnClickListener { soonAction() }
        b.expandedEmojiBtn.setOnClickListener { PmMessage.info(activity, R.string.im_emoji_coming_soon, dialog = sheet) }

        b.expandedSendBtn.setOnClickListener {
            val text = b.expandedInput.text?.toString().orEmpty()
            if (text.trim().isEmpty()) return@setOnClickListener
            val len = ImChatTimeline.unicodeLength(text.trim())
            if (len > maxTextLength) {
                PmMessage.warning(activity, activity.getString(R.string.im_chat_too_long, maxTextLength), dialog = sheet)
                return@setOnClickListener
            }
            PmImeActions.hide(b.expandedInput)
            sheet.dismiss()
            onSend(text)
        }

        sheet.setContentView(b.root)
        PmBottomSheet.bindIme(
            dialog = sheet,
            contentRoot = b.root,
            mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            fixedHeightFraction = 0.88f,
            alwaysHiddenOnShow = false,
        )
        sheet.setOnShowListener {
            PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.88f)
            b.expandedInput.post {
                b.expandedInput.requestFocus()
                PmImeActions.show(b.expandedInput)
            }
        }
        sheet.setOnDismissListener {
            binding = null
            dialog = null
            onDismissed()
        }

        sheet.show()
        PmMessage.register(sheet)
    }

    fun isShowing(): Boolean = dialog?.isShowing == true

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
        binding = null
    }

    private fun updateCharCounterAndSend(b: SheetImExpandedComposerBinding, text: String) {
        val len = ImChatTimeline.unicodeLength(text)
        b.expandedCharCount.text = "$len / $maxTextLength"
        val overLimit = len > maxTextLength
        b.expandedCharCount.setTextColor(
            ContextCompat.getColor(
                activity,
                if (overLimit) R.color.im_status_failed else R.color.im_text_tertiary,
            ),
        )
        val canSend = text.trim().isNotEmpty() && !overLimit
        b.expandedSendBtn.isEnabled = canSend
        b.expandedSendBtn.alpha = if (canSend) 1f else 0.45f
    }
}
