package cn.partialy.pm.ui.insets

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

fun ComponentActivity.enableEdgeToEdgeSystemBars(
    lightStatusBarIcons: Boolean = true,
    lightNavigationBarIcons: Boolean = true,
) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.isAppearanceLightStatusBars = lightStatusBarIcons
    controller.isAppearanceLightNavigationBars = lightNavigationBarIcons
}

/**
 * 源兼容入口：保留既有 [protectIme] 语义与静态终态结果，内部统一经 [PmImeAnimationController] 分发。
 * - protectIme = false：仅发布 systemBars 与观察 IME 状态，不写根底部 padding。
 * - protectIme = true：按 EXTRA_OVER_NAV 补足 max(0, ime - nav)，并启用逐帧 ANIMATED_PADDING。
 */
fun ViewGroup.applySystemBarsInsets(
    protectIme: Boolean = false,
    onInsetsChanged: (Insets) -> Unit,
) {
    bindImeInsets(
        windowMode = if (protectIme) PmImeWindowMode.ROOT_IME_PADDING else PmImeWindowMode.OBSERVE_ONLY,
        paddingMode = if (protectIme) PmImePaddingMode.EXTRA_OVER_NAV else PmImePaddingMode.NONE,
        strategy = if (protectIme) PmImeAnimationStrategy.ANIMATED_PADDING else PmImeAnimationStrategy.NONE,
        onSystemBarsChanged = onInsetsChanged,
    )
}

/**
 * V2 显式 IME Insets 与动画绑定入口：支持指定窗口模式、双动画策略与联动目标 View。
 */
fun ViewGroup.bindImeInsets(
    windowMode: PmImeWindowMode = PmImeWindowMode.ROOT_IME_PADDING,
    paddingMode: PmImePaddingMode = PmImeInsetsPolicy.defaultPaddingMode(windowMode),
    strategy: PmImeAnimationStrategy = PmImeInsetsPolicy.defaultStrategy(windowMode),
    targets: List<PmImeTarget> = emptyList(),
    paddingTarget: View = this,
    autoDisposeOnDetach: Boolean = false,
    onSystemBarsChanged: ((Insets) -> Unit)? = null,
    onInsetsApplied: ((WindowInsetsCompat, PmImeState) -> Unit)? = null,
    onFrameUpdate: ((PmImeState) -> Unit)? = null,
): PmImeBindingHandle {
    return PmImeAnimationController.bind(
        root = this,
        paddingTarget = paddingTarget,
        windowMode = windowMode,
        paddingMode = paddingMode,
        strategy = strategy,
        targets = targets,
        autoDisposeOnDetach = autoDisposeOnDetach,
        onSystemBarsChanged = onSystemBarsChanged,
        onInsetsApplied = onInsetsApplied,
        onFrameUpdate = onFrameUpdate,
    )
}

internal fun View.requestApplyInsetsWhenAttached() {
    if (isAttachedToWindow) {
        ViewCompat.requestApplyInsets(this)
    } else {
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                ViewCompat.requestApplyInsets(v)
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }
}
