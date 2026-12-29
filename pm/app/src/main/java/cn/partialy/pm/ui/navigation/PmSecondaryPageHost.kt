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

/** 仅手机/非抽屉布局、当前 Context 属于宿主且内嵌全屏播放器未展开时走内嵌 Fragment，其余回退独立薄壳/抽屉。 */
fun Context.canUseMainSecondaryFragment(): Boolean {
    val host = findSecondaryPageHost() ?: return false
    if (resources.getBoolean(R.bool.pm_activity_drawer)) return false
    if ((host as? cn.partialy.pm.activity.base.BaseActivity)?.isEmbeddedPlayerOpen() == true) return false
    return true
}
