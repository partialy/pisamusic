package cn.partialy.pm.ui.navigation

import android.content.Context
import android.content.ContextWrapper
import androidx.fragment.app.Fragment
import cn.partialy.pm.R
import kotlinx.coroutines.flow.StateFlow

/** 标记二级 Fragment 是否运行在 [cn.partialy.pm.activity.MainActivity] 共享宿主内。 */
const val ARG_HOSTED_IN_MAIN_SECONDARY = "cn.partialy.pm.arg.HOSTED_IN_MAIN_SECONDARY"

/**
 * 单宿主二级 Fragment 导航栈对外能力契约（由 [cn.partialy.pm.activity.MainActivity] 实现）。
 */
interface PmSecondaryPageHost {
    fun pushSecondaryPage(
        fragment: Fragment,
        routeTag: String,
        transitionSpec: PmFragmentTransitionSpec? = null,
    ): Boolean

    fun popSecondaryPage(animated: Boolean = true): Boolean

    fun closeSecondaryPage(fragment: Fragment, animated: Boolean = true)

    fun setSecondaryMiniPlayerSuppressed(fragment: Fragment, suppressed: Boolean)

    fun notifySecondaryEnterContentReady(fragment: Fragment) {}

    val hasSecondaryPages: Boolean

    val secondaryBottomContentInsetFlow: StateFlow<Int>
}

/**
 * 托管在二级导航栈（或薄壳 Activity）内的 Fragment 可选实现契约。
 */
interface PmSecondaryPageFragment {
    /** 页面底部始终用于自己的操作区时，在入场前隐藏共享迷你播放器。 */
    val suppressSecondaryMiniPlayerOnEntry: Boolean get() = false

    /** 入场转场启动前允许等待首屏缓存就绪的最长时间（毫秒），0 表示不延迟。 */
    val enterTransitionPostponeTimeoutMs: Long get() = 0L

    /** 首屏数据是否已就绪；仅当 [enterTransitionPostponeTimeoutMs] > 0 时参与门控。 */
    val isSecondaryEnterContentReady: Boolean get() = true

    /** 入场动画正式起跑（true）与结束/取消（false）通知，用于动画期间避让重型列表刷新。 */
    fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {}

    /** 返回键回调；消费返回 true，否则由宿主执行 pop / finish。 */
    fun onSecondaryBackPressed(): Boolean = false

    /** 拦截外部关闭整个页面栈的操作。返回 true 时由页面在确认后调用 [onApproved]。 */
    fun interceptSecondaryStackDismiss(onApproved: () -> Unit): Boolean = false

    /** 前后台切换通知，避免处于栈底/退场中的页面覆盖当前状态栏外观。 */
    fun onSecondaryPageForegroundChanged(isForeground: Boolean) {}
}

fun Context.findSecondaryPageHost(): PmSecondaryPageHost? {
    var cursor: Context? = this
    while (cursor != null) {
        if (cursor is PmSecondaryPageHost) return cursor
        cursor = (cursor as? ContextWrapper)?.baseContext
    }
    return null
}

/** 当前窗口资源是否启用大屏横屏右侧 Fragment 抽屉模式。 */
fun Context.isTabletSecondaryDrawerMode(): Boolean =
    resources.getBoolean(R.bool.pm_activity_drawer)

/**
 * 判定当前 Context 是否应直接入栈 [cn.partialy.pm.activity.MainActivity] 的二级 Fragment 容器：
 * - 非抽屉布局（手机/竖屏）默认允许；
 * - 大屏横屏抽屉布局下，默认允许。入口可传 [allowInTabletDrawer] = false 避免从根页打开抽屉，已打开时仍支持栈内继续跳转；
 * - 内嵌全屏播放器展开时统一回退独立薄壳 Activity。
 */
fun Context.canUseMainSecondaryFragment(allowInTabletDrawer: Boolean = true): Boolean {
    val host = findSecondaryPageHost() ?: return false
    if ((host as? cn.partialy.pm.activity.base.BaseActivity)?.isEmbeddedPlayerOpen() == true) return false
    if (!isTabletSecondaryDrawerMode()) return true
    return allowInTabletDrawer || host.hasSecondaryPages
}

/**
 * 大屏横屏右侧抽屉托管时不覆盖宿主全局状态栏/导航栏图标色，避免影响左侧主屏外观。
 */
fun Fragment.shouldApplySecondarySystemBarAppearance(host: PmSecondaryPageHost?): Boolean =
    host == null || context?.isTabletSecondaryDrawerMode() == false

/**
 * 解析二级页在宿主内的最终底部内容留白：
 * 大屏横屏抽屉外壳已经避让重叠的底栏，列表直接采用宿主的系统栏和输入法留白。
 */
fun Context.resolveSecondaryListBottomPadding(
    sharedBottomInsetPx: Int,
    fallbackBottomPx: Int,
): Int = if (isTabletSecondaryDrawerMode() && sharedBottomInsetPx > 0) {
    sharedBottomInsetPx
} else {
    maxOf(sharedBottomInsetPx, fallbackBottomPx)
}
