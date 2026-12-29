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

    val hasSecondaryPages: Boolean

    val secondaryBottomContentInsetFlow: StateFlow<Int>
}

/**
 * 托管在二级导航栈（或薄壳 Activity）内的 Fragment 可选实现契约。
 */
interface PmSecondaryPageFragment {
    /** 页面底部始终用于自己的操作区时，在入场前隐藏共享迷你播放器。 */
    val suppressSecondaryMiniPlayerOnEntry: Boolean get() = false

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

/** 仅手机/非抽屉布局且当前 Context 属于宿主时走内嵌 Fragment，大屏继续走右侧抽屉。 */
fun Context.canUseMainSecondaryFragment(): Boolean =
    findSecondaryPageHost() != null && !resources.getBoolean(R.bool.pm_activity_drawer)
