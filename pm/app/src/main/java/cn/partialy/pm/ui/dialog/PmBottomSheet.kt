package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.insets.PmImeAnimationController
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImeInsetsPolicy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * Opt-in BottomSheet IME 接入配置（默认不启用，不影响无输入弹窗）。
 */
data class PmSheetImeConfig(
    val mode: PmImeWindowMode,
    val maxHeightFraction: Float? = null,
    val fixedHeightFraction: Float? = null,
    val alwaysHiddenOnShow: Boolean = true,
)

/**
 * 全站 BottomSheet 通用辅助封装：
 * 统一 24dp 顶部圆角容器主题、展开行为、动态窗口高度上限、底部导航栏安全区、
 * Opt-in IME 动画所有权接入与 44dp 主/次胶囊按钮创建。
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
        imeConfig: PmSheetImeConfig? = null,
        dragHandle: View? = null,
    ): BottomSheetDialog = object : BottomSheetDialog(
        context,
        R.style.ThemeOverlay_Pm_BottomSheetDialog,
    ) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (dragHandle == null || !draggable) return super.dispatchTouchEvent(event)

            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                // 在 CoordinatorLayout 收到按下事件前确定本次手势的拖动权限。
                val location = IntArray(2)
                dragHandle.getLocationOnScreen(location)
                val x = event.rawX - location[0]
                val y = event.rawY - location[1]
                behavior.isDraggable = dragHandle.isShown &&
                    x >= 0 && x < dragHandle.width && y >= 0 && y < dragHandle.height
            }

            val handled = super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                behavior.isDraggable = false
            }
            return handled
        }
    }.apply {
        setCancelable(cancelable)
        setCanceledOnTouchOutside(cancelable)
        behavior.apply {
            skipCollapsed = true
            isHideable = cancelable
            isDraggable = draggable && dragHandle == null
            state = BottomSheetBehavior.STATE_EXPANDED
            applyAdaptiveSheetMaxWidth(context, this)
        }
        if (imeConfig != null) {
            configureDialogWindowForIme(this, imeConfig.alwaysHiddenOnShow)
        }
    }

    /**
     * 横屏自适应弹窗入口：竖屏沿用原 [BottomSheetDialog]，横屏切换为右侧全高 [PmSideSheetDialog]。
     */
    fun createAdaptiveDialog(
        context: Context,
        cancelable: Boolean = true,
        draggable: Boolean = cancelable,
        imeConfig: PmSheetImeConfig? = null,
        dragHandle: View? = null,
        wrapSideSheetInScrollView: Boolean = false,
        transparentSideSheetSurface: Boolean = false,
    ): Dialog = if (PmAdaptiveMetrics.isLandscape(context)) {
        PmSideSheetDialog(
            context = context,
            cancelableOutside = cancelable,
            swipeDismissEnabled = draggable,
            wrapInScrollView = wrapSideSheetInScrollView,
            transparentSurface = transparentSideSheetSurface,
        )
    } else {
        createDialog(
            context = context,
            cancelable = cancelable,
            draggable = draggable,
            imeConfig = imeConfig,
            dragHandle = dragHandle,
        )
    }

    fun applyAdaptiveNavigationBarInsetPadding(dialog: Dialog, target: View) {
        if (dialog is BottomSheetDialog) {
            applyNavigationBarInsetPadding(target)
        }
    }

    fun configureAdaptiveExpanded(
        dialog: Dialog,
        maxHeightFraction: Float? = null,
        fixedHeightFraction: Float? = null,
    ) {
        if (dialog is BottomSheetDialog) {
            configureExpanded(
                dialog = dialog,
                maxHeightFraction = maxHeightFraction,
                fixedHeightFraction = fixedHeightFraction,
            )
        }
    }

    fun bindAdaptiveIme(
        dialog: Dialog,
        contentRoot: View,
        mode: PmImeWindowMode,
        maxHeightFraction: Float? = null,
        fixedHeightFraction: Float? = null,
        alwaysHiddenOnShow: Boolean = true,
        onImeStateChanged: ((cn.partialy.pm.ui.insets.PmImeState) -> Unit)? = null,
    ): PmImeBindingHandle? = if (dialog is BottomSheetDialog) {
        bindIme(
            dialog = dialog,
            contentRoot = contentRoot,
            mode = mode,
            maxHeightFraction = maxHeightFraction,
            fixedHeightFraction = fixedHeightFraction,
            alwaysHiddenOnShow = alwaysHiddenOnShow,
            onImeStateChanged = onImeStateChanged,
        )
    } else {
        null
    }

    /**
     * 统一在 `design_bottom_sheet` 层接管 Material 1.12.0 内置的 `InsetsAnimationCallback(DISPATCH_MODE_STOP)`
     * 与 `BottomSheetBehavior` 的系统栏监听，协调导航栏、动态可用高度上限与键盘逐帧动画：
     * - [PmImeWindowMode.SHEET_WHOLE_TRANSLATE]：通过内容区逐帧底部安全区与 `BottomSheetBehavior` 联动，
     *   整张 Sheet 逐帧贴合键盘顶边且收尾无回弹；高度受限时由 `PmSheetLayout` 自动压缩正文区。
     * - [PmImeWindowMode.SHEET_INTERNAL_COMPRESS]：外壳按可用窗口动态限高且不顶出屏幕，内部滚动区逐帧压缩。
     *
     * 不占用 `dialog.setOnShowListener` / `dialog.setOnDismissListener` 单槽位，
     * 通过 `design_bottom_sheet` attach/layout/detach 自动接管与释放。
     */
    fun bindIme(
        dialog: BottomSheetDialog,
        contentRoot: View,
        mode: PmImeWindowMode,
        maxHeightFraction: Float? = null,
        fixedHeightFraction: Float? = null,
        alwaysHiddenOnShow: Boolean = true,
        onImeStateChanged: ((cn.partialy.pm.ui.insets.PmImeState) -> Unit)? = null,
    ): PmImeBindingHandle? {
        require(
            mode == PmImeWindowMode.SHEET_WHOLE_TRANSLATE ||
                mode == PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
        ) { "Unsupported BottomSheet IME mode: $mode" }

        configureDialogWindowForIme(dialog, alwaysHiddenOnShow)
        // 若此前在 contentRoot 上挂过独立导航栏 listener，统一清理，避免与 design_bottom_sheet 冲突或重复累计。
        ViewCompat.setOnApplyWindowInsetsListener(contentRoot, null)

        val bottomSheet = dialog.findViewById<FrameLayout>(
            com.google.android.material.R.id.design_bottom_sheet,
        ) ?: return null
        bottomSheet.setBackgroundColor(Color.TRANSPARENT)
        BottomSheetBehavior.from(bottomSheet).isGestureInsetBottomIgnored = true
        enforceEdgeToEdgeDialogWindow(dialog, bottomSheet)

        val strategy = PmImeInsetsPolicy.defaultStrategy(mode)

        fun applySheetHeightBounds(statusBarTopPx: Int) {
            val windowHeight = resolveAvailableWindowHeightPx(dialog, bottomSheet)
            applyExpandedHeightLimits(
                bottomSheet = bottomSheet,
                windowHeightPx = windowHeight,
                statusBarTopPx = statusBarTopPx,
                maxHeightFraction = maxHeightFraction,
                fixedHeightFraction = fixedHeightFraction,
            )
        }

        // 先应用一次初始高度上限，避免首帧闪动。
        val initialStatusTop = ViewCompat.getRootWindowInsets(bottomSheet)
            ?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            ?.top
            ?: 0
        applySheetHeightBounds(initialStatusTop)

        fun bindController(): PmImeBindingHandle = PmImeAnimationController.bind(
            root = bottomSheet,
            paddingTarget = contentRoot,
            windowMode = mode,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = strategy,
            targets = emptyList(),
            autoDisposeOnDetach = true,
            onInsetsApplied = { insets, state ->
                val statusTop = insets.getInsets(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout(),
                ).top
                applySheetHeightBounds(statusTop)
                onImeStateChanged?.invoke(state)
            },
            onFrameUpdate = onImeStateChanged,
        )

        val handle = bindController()

        // Material 1.12.0 在首次 BottomSheetBehavior.onLayoutChild（viewRef == null）中会同时覆写
        // design_bottom_sheet 的 OnApplyWindowInsetsListener 与 InsetsAnimationCallback(DISPATCH_MODE_STOP)；
        // 在首次 layout 完成后立即夺回两套监听并锁定 Edge-to-Edge，避免系统 adjustResize 与控制器双重位移。
        bottomSheet.doOnLayout {
            if (!it.isAttachedToWindow) return@doOnLayout
            enforceEdgeToEdgeDialogWindow(dialog, bottomSheet)
            bindController()
        }

        // BottomSheetDialog.onAttachedToWindow 可能根据导航栏透明度重置 container/coordinator 的 fitsSystemWindows，
        // attach 后顺延兜底一次，确保窗口保持 Edge-to-Edge 且监听归属本控制器。
        bottomSheet.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                v.post {
                    if (!v.isAttachedToWindow) return@post
                    enforceEdgeToEdgeDialogWindow(dialog, bottomSheet)
                    bindController()
                }
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        })

        return handle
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
        val statusBarTop = ViewCompat.getRootWindowInsets(bottomSheet)
            ?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            ?.top
            ?: 0
        val windowHeight = resolveAvailableWindowHeightPx(dialog, bottomSheet)
        applyExpandedHeightLimits(
            bottomSheet = bottomSheet,
            windowHeightPx = windowHeight,
            statusBarTopPx = statusBarTop,
            maxHeightFraction = maxHeightFraction,
            fixedHeightFraction = fixedHeightFraction,
        )
    }

    /**
     * 供无输入 BottomSheet 补充底部导航栏安全区；基于首次记录的初始 padding 计算，重复调用不会累计。
     */
    fun applyNavigationBarInsetPadding(target: View) {
        val baseBottom = (target.getTag(R.id.tag_pm_ime_initial_padding_bottom) as? Int)
            ?: target.paddingBottom.also {
                target.setTag(R.id.tag_pm_ime_initial_padding_bottom, it)
            }
        ViewCompat.setOnApplyWindowInsetsListener(target) { view, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val desired = baseBottom + navBottom
            if (view.paddingBottom != desired) {
                view.updatePadding(bottom = desired)
            }
            insets
        }
        if (target.isAttachedToWindow) {
            ViewCompat.requestApplyInsets(target)
        } else {
            target.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    ViewCompat.requestApplyInsets(v)
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
    }

    private fun configureDialogWindowForIme(
        dialog: BottomSheetDialog,
        alwaysHiddenOnShow: Boolean,
    ) {
        val window = dialog.window ?: return
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        val mode = if (alwaysHiddenOnShow) {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        window.setSoftInputMode(mode)
    }

    private fun enforceEdgeToEdgeDialogWindow(
        dialog: BottomSheetDialog,
        bottomSheet: FrameLayout,
    ) {
        dialog.findViewById<View>(com.google.android.material.R.id.container)?.fitsSystemWindows = false
        dialog.findViewById<View>(com.google.android.material.R.id.coordinator)?.fitsSystemWindows = false
        bottomSheet.fitsSystemWindows = false
        dialog.window?.let { window ->
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
    }

    private fun resolveAvailableWindowHeightPx(
        dialog: BottomSheetDialog,
        bottomSheet: View,
    ): Int {
        val parentHeight = (bottomSheet.parent as? View)?.height ?: 0
        if (parentHeight > 0) return parentHeight
        val decorHeight = dialog.window?.decorView?.height ?: 0
        if (decorHeight > 0) return decorHeight
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = dialog.window?.windowManager
            val metricsHeight = wm?.currentWindowMetrics?.bounds?.height() ?: 0
            if (metricsHeight > 0) return metricsHeight
        }
        return dialog.context.resources.displayMetrics.heightPixels
    }

    private fun applyExpandedHeightLimits(
        bottomSheet: FrameLayout,
        windowHeightPx: Int,
        statusBarTopPx: Int,
        maxHeightFraction: Float?,
        fixedHeightFraction: Float?,
    ) {
        if (windowHeightPx <= 0) return
        var layoutChanged = false
        if (fixedHeightFraction != null) {
            val fixedHeight = PmImeInsetsPolicy.computeSheetHeightLimitPx(
                windowHeightPx = windowHeightPx,
                statusBarTopPx = statusBarTopPx,
                imeBottomPx = 0,
                fraction = fixedHeightFraction,
                deductIme = false,
            )
            val params = bottomSheet.layoutParams
            if (params != null && params.height != fixedHeight) {
                params.height = fixedHeight
                bottomSheet.layoutParams = params
                layoutChanged = true
            }
        }
        val effectiveMaxHeight = (fixedHeightFraction ?: maxHeightFraction)?.let { fraction ->
            PmImeInsetsPolicy.computeSheetHeightLimitPx(
                windowHeightPx = windowHeightPx,
                statusBarTopPx = statusBarTopPx,
                imeBottomPx = 0,
                fraction = fraction,
                deductIme = false,
            )
        }
        BottomSheetBehavior.from(bottomSheet).apply {
            skipCollapsed = true
            applyAdaptiveSheetMaxWidth(bottomSheet.context, this)
            if (effectiveMaxHeight != null && maxHeight != effectiveMaxHeight) {
                maxHeight = effectiveMaxHeight
                layoutChanged = true
            }
            if (state != BottomSheetBehavior.STATE_EXPANDED &&
                state != BottomSheetBehavior.STATE_DRAGGING &&
                state != BottomSheetBehavior.STATE_SETTLING
            ) {
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        if (layoutChanged) {
            bottomSheet.requestLayout()
        }
    }

    private fun applyAdaptiveSheetMaxWidth(
        context: Context,
        behavior: BottomSheetBehavior<*>,
    ) {
        val dm = context.resources.displayMetrics
        val desiredMaxWidth = PmAdaptiveMetrics.computeBottomSheetMaxWidthPx(
            windowWidthPx = dm.widthPixels,
            windowHeightPx = dm.heightPixels,
            density = dm.density,
        )
        if (behavior.maxWidth != desiredMaxWidth) {
            behavior.maxWidth = desiredMaxWidth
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

    fun showInfoSheet(
        activity: Activity,
        title: String,
        message: CharSequence,
        confirmText: String = "我知道了",
        cancelable: Boolean = true,
        onDismiss: (() -> Unit)? = null,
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
            val okBtn = createActionButton(
                context = activity,
                text = confirmText,
                style = ButtonStyle.PRIMARY,
                onClick = { dialog.dismiss() },
            )
            buttonContainer.addView(okBtn)
        }

        if (onDismiss != null) {
            dialog.setOnDismissListener { onDismiss() }
        }
        dialog.setOnShowListener { configureExpanded(dialog, maxHeightFraction = 0.85f) }
        dialog.show()
        return dialog
    }
}
