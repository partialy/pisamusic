package cn.partialy.pm.ui.dialog

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.view.ViewGroup
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.R
import cn.partialy.pm.databinding.DialogPmMinimalBinding
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import kotlin.math.roundToInt

class PmMinimalDialog private constructor(
    private val context: Context,
    private val config: Config,
) {
    fun show(): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogPmMinimalBinding.inflate(dialog.layoutInflater)
        bindContent(binding, dialog)
        dialog.setContentView(binding.root)
        dialog.window?.apply {
            setWindowAnimations(R.style.PmMinimalDialogAnimationStyle)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.32f)
        }
        dialog.setCancelable(config.cancelable)
        dialog.show()
        PmMessage.register(dialog)
        dialog.window?.let(::applyWindowWidth)
        return dialog
    }

    private fun applyWindowWidth(window: Window) {
        val isTablet = PmAdaptiveMetrics.isTablet(context)
        val wrapContent = WindowManager.LayoutParams.WRAP_CONTENT
        val width = if (isTablet) config.widthDp?.dp() else null
        window.setLayout(width ?: wrapContent, wrapContent)
        if (!isTablet || width != null) return

        val maxWidth = TABLET_MAX_WIDTH_DP.dp()
        window.decorView.doOnLayout { decor ->
            if (decor.width > maxWidth) {
                window.setLayout(maxWidth, wrapContent)
            }
        }
    }

    private fun bindContent(binding: DialogPmMinimalBinding, dialog: Dialog) {
        config.widthDp?.let { width ->
            binding.root.layoutParams = (binding.root.layoutParams
                ?: ViewGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT)).apply {
                this.width = width.dp()
            }
        }
        val title = config.title?.trim().orEmpty()
        binding.dialogTitle.isVisible = title.isNotBlank()
        if (title.isNotBlank()) {
            binding.dialogTitle.text = title
            binding.dialogMessage.textSize = 14f
            binding.dialogMessage.typeface = Typeface.DEFAULT
        } else {
            binding.dialogMessage.textSize = 16f
            binding.dialogMessage.typeface = Typeface.DEFAULT_BOLD
            (binding.dialogMessage.layoutParams as LinearLayout.LayoutParams).apply {
                topMargin = 0
                binding.dialogMessage.layoutParams = this
            }
        }
        binding.dialogMessage.text = config.message
        binding.dialogMessage.gravity = config.messageGravity
        binding.dialogMessage.setTextIsSelectable(config.messageSelectable)
        binding.dialogMessage.isVerticalScrollBarEnabled = config.messageMaxHeightDp != null
        if (config.messageMaxHeightDp != null) {
            binding.dialogMessage.maxHeight = config.messageMaxHeightDp.dp()
            binding.dialogMessage.movementMethod = ScrollingMovementMethod.getInstance()
        }

        binding.cancelButton.text = config.cancelText ?: context.getString(R.string.cancel)
        binding.cancelButton.setTextColor(
            config.cancelColor ?: ContextCompat.getColor(context, R.color.pm_dialog_cancel),
        )
        binding.confirmButton.text = config.confirmText ?: context.getString(R.string.dialog_ok)
        binding.confirmButton.setTextColor(
            config.confirmColor ?: ContextCompat.getColor(context, R.color.pm_dialog_confirm),
        )

        binding.cancelButton.isVisible = !config.singleButton
        binding.verticalDivider.isVisible = !config.singleButton
        if (config.singleButton) {
            binding.confirmButton.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
        }

        binding.cancelButton.setOnClickListener {
            config.onCancel?.invoke()
            if (config.dismissOnCancel) dialog.dismiss()
        }
        binding.confirmButton.setOnClickListener {
            config.onConfirm?.invoke()
            if (config.dismissOnConfirm) dialog.dismiss()
        }
    }

    private fun Int.dp(): Int =
        (this * context.resources.displayMetrics.density).roundToInt()

    data class Config(
        val title: String? = null,
        val message: String,
        val cancelText: String? = null,
        val confirmText: String? = null,
        @ColorInt val confirmColor: Int? = null,
        @ColorInt val cancelColor: Int? = null,
        val widthDp: Int? = null,
        val messageGravity: Int = Gravity.CENTER,
        val messageSelectable: Boolean = false,
        val messageMaxHeightDp: Int? = null,
        val singleButton: Boolean = false,
        val cancelable: Boolean = true,
        val dismissOnCancel: Boolean = true,
        val dismissOnConfirm: Boolean = true,
        val onCancel: (() -> Unit)? = null,
        val onConfirm: (() -> Unit)? = null,
    )

    class Builder(private val context: Context) {
        private var title: String? = null
        private var message: String = ""
        private var cancelText: String? = null
        private var confirmText: String? = null
        @ColorInt private var confirmColor: Int? = null
        @ColorInt private var cancelColor: Int? = null
        private var widthDp: Int? = null
        private var messageGravity: Int = Gravity.CENTER
        private var messageSelectable: Boolean = false
        private var messageMaxHeightDp: Int? = null
        private var singleButton: Boolean = false
        private var cancelable: Boolean = true
        private var dismissOnCancel: Boolean = true
        private var dismissOnConfirm: Boolean = true
        private var onCancel: (() -> Unit)? = null
        private var onConfirm: (() -> Unit)? = null

        fun setTitle(value: String?) = apply { title = value }
        fun setMessage(value: String) = apply { message = value }
        fun setCancelButton(text: String? = null, action: (() -> Unit)? = null) = apply {
            cancelText = text
            onCancel = action
            singleButton = false
        }
        fun setConfirmButton(
            text: String? = null,
            @ColorInt textColor: Int? = null,
            action: (() -> Unit)? = null,
        ) = apply {
            confirmText = text
            confirmColor = textColor
            onConfirm = action
        }
        fun setCancelButtonColor(@ColorInt textColor: Int?) = apply { cancelColor = textColor }
        fun setWidthDp(value: Int?) = apply { widthDp = value }
        fun setMessageGravity(value: Int) = apply { messageGravity = value }
        fun setMessageSelectable(value: Boolean) = apply { messageSelectable = value }
        fun setMessageMaxHeightDp(value: Int?) = apply { messageMaxHeightDp = value }
        fun setDismissOnCancel(value: Boolean) = apply { dismissOnCancel = value }
        fun setDismissOnConfirm(value: Boolean) = apply { dismissOnConfirm = value }

        fun setSingleButton(
            text: String? = null,
            @ColorInt textColor: Int? = null,
            action: (() -> Unit)? = null,
        ) = apply {
            confirmText = text
            confirmColor = textColor
            onConfirm = action
            singleButton = true
        }
        fun setCancelable(value: Boolean) = apply { cancelable = value }

        fun show(): Dialog = PmMinimalDialog(context, build()).show()

        private fun build(): Config = Config(
            title = title,
            message = message,
            cancelText = cancelText,
            confirmText = confirmText,
            confirmColor = confirmColor,
            cancelColor = cancelColor,
            widthDp = widthDp,
            messageGravity = messageGravity,
            messageSelectable = messageSelectable,
            messageMaxHeightDp = messageMaxHeightDp,
            singleButton = singleButton,
            cancelable = cancelable,
            dismissOnCancel = dismissOnCancel,
            dismissOnConfirm = dismissOnConfirm,
            onCancel = onCancel,
            onConfirm = onConfirm,
        )
    }

    companion object {
        private const val TABLET_MAX_WIDTH_DP = 384

        fun show(
            context: Context,
            title: String? = null,
            message: String,
            cancelText: String? = null,
            confirmText: String? = null,
            @ColorInt confirmColor: Int? = null,
            @ColorInt cancelColor: Int? = null,
            widthDp: Int? = null,
            messageGravity: Int = Gravity.CENTER,
            messageSelectable: Boolean = false,
            messageMaxHeightDp: Int? = null,
            singleButton: Boolean = false,
            cancelable: Boolean = true,
            dismissOnCancel: Boolean = true,
            dismissOnConfirm: Boolean = true,
            onCancel: (() -> Unit)? = null,
            onConfirm: (() -> Unit)? = null,
        ): Dialog {
            return PmMinimalDialog(
                context,
                Config(
                    title = title,
                    message = message,
                    cancelText = cancelText,
                    confirmText = confirmText,
                    confirmColor = confirmColor,
                    cancelColor = cancelColor,
                    widthDp = widthDp,
                    messageGravity = messageGravity,
                    messageSelectable = messageSelectable,
                    messageMaxHeightDp = messageMaxHeightDp,
                    singleButton = singleButton,
                    cancelable = cancelable,
                    dismissOnCancel = dismissOnCancel,
                    dismissOnConfirm = dismissOnConfirm,
                    onCancel = onCancel,
                    onConfirm = onConfirm,
                ),
            ).show()
        }
    }
}
