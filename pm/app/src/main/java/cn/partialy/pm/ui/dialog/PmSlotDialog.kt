package cn.partialy.pm.ui.dialog

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.ColorInt
import androidx.annotation.LayoutRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.R
import cn.partialy.pm.databinding.DialogPmSlotBinding
import kotlin.math.roundToInt

class PmSlotDialog private constructor(
    private val context: Context,
    private val config: Config,
) {
    fun show(): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogPmSlotBinding.inflate(dialog.layoutInflater)
        bindContent(binding, dialog)
        dialog.setContentView(binding.root)
        val useSoftInputResize = config.softInputResize ?: containsEditableView(binding.root)
        dialog.window?.apply {
            setWindowAnimations(R.style.PmMinimalDialogAnimationStyle)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.32f)
            setLayout(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
            if (useSoftInputResize) {
                @Suppress("DEPRECATION")
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
        dialog.setCancelable(config.cancelable)
        dialog.show()
        applyLargeScreenMaxWidth(dialog)
        PmMessage.register(dialog)
        return dialog
    }

    /**
     * 大屏横屏下通用对话框内容偏宽，统一收敛到 480dp。
     * 手机端（含手机横屏）pm_activity_drawer 为 false，完全保持原 WRAP_CONTENT 行为。
     */
    private fun applyLargeScreenMaxWidth(dialog: Dialog) {
        if (!context.resources.getBoolean(R.bool.pm_activity_drawer)) return
        val maxWidthPx = (DIALOG_MAX_WIDTH_DP * context.resources.displayMetrics.density).roundToInt()
        dialog.window?.decorView?.post {
            val window = dialog.window ?: return@post
            val currentWidth = window.decorView.width
            if (currentWidth <= 0 || currentWidth <= maxWidthPx) return@post
            window.attributes = window.attributes.apply { width = maxWidthPx }
        }
    }

    private fun bindContent(binding: DialogPmSlotBinding, dialog: Dialog) {
        val headerView = when {
            config.headerView != null -> config.headerView
            config.headerLayoutRes != null -> dialog.layoutInflater.inflate(
                config.headerLayoutRes,
                binding.headerSlotContainer,
                false,
            )
            else -> null
        }
        val slotView = when {
            config.contentView != null -> config.contentView
            config.contentLayoutRes != null -> dialog.layoutInflater.inflate(
                config.contentLayoutRes,
                binding.slotContainer,
                false,
            )
            else -> null
        }

        binding.headerSlotContainer.isVisible = headerView != null
        headerView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            binding.headerSlotContainer.addView(view)
            config.onHeaderBind?.invoke(view, dialog)
        }

        binding.slotContainer.isVisible = slotView != null
        slotView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            binding.slotContainer.addView(buildScrollableSlot(view, binding))
            config.onBind?.invoke(view, dialog)
        }

        binding.cancelButton.text = config.cancelText ?: context.getString(R.string.cancel)
        binding.confirmButton.text = config.confirmText ?: context.getString(R.string.dialog_ok)
        binding.cancelButton.setTextColor(
            config.cancelColor ?: ContextCompat.getColor(context, R.color.pm_dialog_cancel),
        )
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
            config.onCancel?.invoke(dialog)
            dialog.dismiss()
        }
        binding.confirmButton.setOnClickListener {
            config.onConfirm?.invoke(dialog)
            if (config.dismissOnConfirm) {
                dialog.dismiss()
            }
        }
    }

    private fun buildScrollableSlot(view: View, binding: DialogPmSlotBinding): View {
        val contentHeight = view.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT
        return MaxHeightNestedScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            maxHeightProvider = { calculateMaxSlotHeight(binding) }
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                view,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (contentHeight == ViewGroup.LayoutParams.MATCH_PARENT) {
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    } else {
                        contentHeight
                    },
                ),
            )
        }
    }

    private fun calculateMaxSlotHeight(binding: DialogPmSlotBinding): Int {
        val dialogMaxHeight = (context.resources.displayMetrics.heightPixels * 0.5f).roundToInt()
        val headerHeight = binding.headerSlotContainer.measuredHeight.takeIf {
            binding.headerSlotContainer.isVisible
        } ?: 0
        val buttonHeight = binding.buttonContainer.measuredHeight.takeIf { it > 0 }
            ?: binding.buttonContainer.layoutParams.height.coerceAtLeast(0)
        val dividerHeight = binding.horizontalDivider.measuredHeight.takeIf { it > 0 }
            ?: binding.horizontalDivider.layoutParams.height.coerceAtLeast(0)
        return (dialogMaxHeight - headerHeight - buttonHeight - dividerHeight).coerceAtLeast(1)
    }

    private class MaxHeightNestedScrollView(context: Context) : NestedScrollView(context) {
        var maxHeightProvider: (() -> Int)? = null
            set(value) {
                field = value
                requestLayout()
            }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, constrainedHeightMeasureSpec(heightMeasureSpec))
        }

        private fun constrainedHeightMeasureSpec(heightMeasureSpec: Int): Int {
            val maxHeightPx = maxHeightProvider?.invoke() ?: 0
            if (maxHeightPx <= 0) return heightMeasureSpec

            val mode = View.MeasureSpec.getMode(heightMeasureSpec)
            val size = View.MeasureSpec.getSize(heightMeasureSpec)
            return if (mode == View.MeasureSpec.UNSPECIFIED || size > maxHeightPx) {
                View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST)
            } else {
                heightMeasureSpec
            }
        }
    }

    data class Config(
        @LayoutRes val headerLayoutRes: Int? = null,
        val headerView: View? = null,
        val onHeaderBind: ((View, Dialog) -> Unit)? = null,
        @LayoutRes val contentLayoutRes: Int? = null,
        val contentView: View? = null,
        val onBind: ((View, Dialog) -> Unit)? = null,
        val cancelText: String? = null,
        val confirmText: String? = null,
        @ColorInt val cancelColor: Int? = null,
        @ColorInt val confirmColor: Int? = null,
        val singleButton: Boolean = false,
        val cancelable: Boolean = true,
        val dismissOnConfirm: Boolean = true,
        val softInputResize: Boolean? = null,
        val onCancel: ((Dialog) -> Unit)? = null,
        val onConfirm: ((Dialog) -> Unit)? = null,
    )

    class Builder(private val context: Context) {
        @LayoutRes private var headerLayoutRes: Int? = null
        private var headerView: View? = null
        private var onHeaderBind: ((View, Dialog) -> Unit)? = null
        @LayoutRes private var contentLayoutRes: Int? = null
        private var contentView: View? = null
        private var onBind: ((View, Dialog) -> Unit)? = null
        private var cancelText: String? = null
        private var confirmText: String? = null
        @ColorInt private var cancelColor: Int? = null
        @ColorInt private var confirmColor: Int? = null
        private var singleButton: Boolean = false
        private var cancelable: Boolean = true
        private var dismissOnConfirm: Boolean = true
        private var softInputResize: Boolean? = null
        private var onCancel: ((Dialog) -> Unit)? = null
        private var onConfirm: ((Dialog) -> Unit)? = null

        fun setHeaderLayout(
            @LayoutRes layoutRes: Int,
            onBind: ((View, Dialog) -> Unit)? = null,
        ) = apply {
            headerLayoutRes = layoutRes
            headerView = null
            onHeaderBind = onBind
        }

        fun setHeaderView(
            view: View,
            onBind: ((View, Dialog) -> Unit)? = null,
        ) = apply {
            headerView = view
            headerLayoutRes = null
            onHeaderBind = onBind
        }

        fun setContentLayout(
            @LayoutRes layoutRes: Int,
            onBind: ((View, Dialog) -> Unit)? = null,
        ) = apply {
            contentLayoutRes = layoutRes
            contentView = null
            this.onBind = onBind
        }

        fun setContentView(
            view: View,
            onBind: ((View, Dialog) -> Unit)? = null,
        ) = apply {
            contentView = view
            contentLayoutRes = null
            this.onBind = onBind
        }

        fun setCancelButton(
            text: String? = null,
            @ColorInt textColor: Int? = null,
            action: ((Dialog) -> Unit)? = null,
        ) = apply {
            cancelText = text
            cancelColor = textColor
            onCancel = action
            singleButton = false
        }

        fun setConfirmButton(
            text: String? = null,
            @ColorInt textColor: Int? = null,
            dismissOnConfirm: Boolean = true,
            action: ((Dialog) -> Unit)? = null,
        ) = apply {
            confirmText = text
            confirmColor = textColor
            this.dismissOnConfirm = dismissOnConfirm
            onConfirm = action
        }

        fun setSingleButton(
            text: String? = null,
            @ColorInt textColor: Int? = null,
            dismissOnConfirm: Boolean = true,
            action: ((Dialog) -> Unit)? = null,
        ) = apply {
            confirmText = text
            confirmColor = textColor
            this.dismissOnConfirm = dismissOnConfirm
            onConfirm = action
            singleButton = true
        }

        fun setCancelable(value: Boolean) = apply { cancelable = value }

        fun setSoftInputResize(enabled: Boolean) = apply { softInputResize = enabled }

        fun show(): Dialog = PmSlotDialog(context, build()).show()

        private fun build(): Config = Config(
            headerLayoutRes = headerLayoutRes,
            headerView = headerView,
            onHeaderBind = onHeaderBind,
            contentLayoutRes = contentLayoutRes,
            contentView = contentView,
            onBind = onBind,
            cancelText = cancelText,
            confirmText = confirmText,
            cancelColor = cancelColor,
            confirmColor = confirmColor,
            singleButton = singleButton,
            cancelable = cancelable,
            dismissOnConfirm = dismissOnConfirm,
            softInputResize = softInputResize,
            onCancel = onCancel,
            onConfirm = onConfirm,
        )
    }

    private fun containsEditableView(view: View): Boolean {
        if (view is EditText) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsEditableView(view.getChildAt(i))) return true
            }
        }
        return false
    }

    companion object {
        private const val DIALOG_MAX_WIDTH_DP = 480f

        fun show(
            context: Context,
            @LayoutRes contentLayoutRes: Int,
            cancelText: String? = null,
            confirmText: String? = null,
            @ColorInt cancelColor: Int? = null,
            @ColorInt confirmColor: Int? = null,
            singleButton: Boolean = false,
            cancelable: Boolean = true,
            dismissOnConfirm: Boolean = true,
            onBind: ((View, Dialog) -> Unit)? = null,
            onCancel: ((Dialog) -> Unit)? = null,
            onConfirm: ((Dialog) -> Unit)? = null,
        ): Dialog {
            return PmSlotDialog(
                context,
                Config(
                    contentLayoutRes = contentLayoutRes,
                    cancelText = cancelText,
                    confirmText = confirmText,
                    cancelColor = cancelColor,
                    confirmColor = confirmColor,
                    singleButton = singleButton,
                    cancelable = cancelable,
                    dismissOnConfirm = dismissOnConfirm,
                    onBind = onBind,
                    onCancel = onCancel,
                    onConfirm = onConfirm,
                ),
            ).show()
        }
    }
}
