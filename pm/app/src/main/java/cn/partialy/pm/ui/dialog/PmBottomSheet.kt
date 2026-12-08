package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 全站 BottomSheet 通用辅助封装：
 * 统一 24dp 顶部圆角容器主题、展开行为、底部导航栏安全区与 44dp 主/次胶囊按钮创建。
 */
object PmBottomSheet {

    enum class ButtonStyle {
        PRIMARY,
        SECONDARY,
        WEAK,
    }

    fun createDialog(
        context: Context,
        cancelable: Boolean = true,
        draggable: Boolean = cancelable,
    ): BottomSheetDialog = BottomSheetDialog(
        context,
        R.style.ThemeOverlay_Pm_BottomSheetDialog,
    ).apply {
        setCancelable(cancelable)
        setCanceledOnTouchOutside(cancelable)
        behavior.apply {
            skipCollapsed = true
            isHideable = cancelable
            isDraggable = draggable
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    fun configureExpanded(
        dialog: BottomSheetDialog,
        maxHeightFraction: Float? = null,
        fixedHeightFraction: Float? = null,
    ) {
        val bottomSheet = dialog.findViewById<FrameLayout>(
            com.google.android.material.R.id.design_bottom_sheet,
        ) ?: return
        bottomSheet.setBackgroundColor(Color.TRANSPARENT)
        val screenHeight = dialog.context.resources.displayMetrics.heightPixels
        if (fixedHeightFraction != null) {
            val fixedHeight = (screenHeight * fixedHeightFraction).roundToInt()
            bottomSheet.layoutParams = bottomSheet.layoutParams.apply {
                height = fixedHeight
            }
        }
        val effectiveMaxHeight = (fixedHeightFraction ?: maxHeightFraction)?.let { fraction ->
            (screenHeight * fraction).roundToInt()
        }
        BottomSheetBehavior.from(bottomSheet).apply {
            skipCollapsed = true
            if (effectiveMaxHeight != null) {
                if (maxHeight != effectiveMaxHeight) {
                    maxHeight = effectiveMaxHeight
                    bottomSheet.requestLayout()
                }
            }
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    fun applyNavigationBarInsetPadding(target: View) {
        val baseBottom = target.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(target) { view, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.updatePadding(bottom = baseBottom + navBottom)
            insets
        }
        if (target.isAttachedToWindow) {
            ViewCompat.requestApplyInsets(target)
        }
    }

    fun createActionButton(
        context: Context,
        text: CharSequence,
        style: ButtonStyle,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): TextView {
        val density = context.resources.displayMetrics.density
        val horizontalPadding = (16f * density).roundToInt()
        val heightPx = (44f * density).roundToInt()
        return AppCompatTextView(context).apply {
            this.text = text
            this.isEnabled = enabled
            this.isClickable = true
            this.isFocusable = true
            this.gravity = Gravity.CENTER
            this.minHeight = heightPx
            this.setPadding(horizontalPadding, 0, horizontalPadding, 0)
            this.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            this.setTypeface(typeface, Typeface.BOLD)
            this.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                heightPx,
            )
            when (style) {
                ButtonStyle.PRIMARY -> {
                    setBackgroundResource(R.drawable.bg_pm_sheet_primary_button)
                    setTextColor(Color.WHITE)
                }
                ButtonStyle.SECONDARY -> {
                    setBackgroundResource(R.drawable.bg_pm_sheet_secondary_button)
                    setTextColor(ContextCompat.getColor(context, R.color.pm_sheet_secondary_button_text))
                }
                ButtonStyle.WEAK -> {
                    setBackgroundResource(R.drawable.bg_pm_sheet_secondary_button)
                    setTextColor(ContextCompat.getColor(context, R.color.home_mini_player_subtitle))
                }
            }
            alpha = if (enabled) 1f else 0.55f
            setOnClickListener { onClick() }
        }
    }

    fun showConfirmSheet(
        activity: Activity,
        title: String,
        message: CharSequence,
        cancelText: String = activity.getString(android.R.string.cancel),
        confirmText: String,
        cancelable: Boolean = true,
        onConfirm: () -> Unit,
    ): BottomSheetDialog {
        val dialog = createDialog(activity, cancelable = cancelable, draggable = cancelable)
        val root = activity.layoutInflater.inflate(R.layout.layout_pm_confirm_bottom_sheet, null)
        dialog.setContentView(root)
        applyNavigationBarInsetPadding(root)

        root.findViewById<View>(R.id.pmConfirmSheetDragHandle)?.isVisible = cancelable
        root.findViewById<TextView>(R.id.pmConfirmSheetTitle)?.text = title
        root.findViewById<TextView>(R.id.pmConfirmSheetMessage)?.text = message

        val buttonContainer = root.findViewById<LinearLayout>(R.id.pmConfirmSheetButtonContainer)
        if (buttonContainer != null) {
            val spacingPx = (12f * activity.resources.displayMetrics.density).roundToInt()
            val cancelBtn = createActionButton(
                context = activity,
                text = cancelText,
                style = ButtonStyle.SECONDARY,
                onClick = { dialog.dismiss() },
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, layoutParams.height, 1f)
            }
            val confirmBtn = createActionButton(
                context = activity,
                text = confirmText,
                style = ButtonStyle.PRIMARY,
                onClick = {
                    dialog.dismiss()
                    onConfirm()
                },
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, layoutParams.height, 1f)
            }
            buttonContainer.addView(cancelBtn)
            buttonContainer.addView(
                Space(activity),
                LinearLayout.LayoutParams(spacingPx, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            buttonContainer.addView(confirmBtn)
        }

        dialog.setOnShowListener { configureExpanded(dialog, maxHeightFraction = 0.85f) }
        dialog.show()
        return dialog
    }
}
