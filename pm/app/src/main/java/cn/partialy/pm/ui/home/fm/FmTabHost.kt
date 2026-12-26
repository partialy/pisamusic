package cn.partialy.pm.ui.home.fm

import cn.partialy.pm.network.fm.FmSource
import kotlinx.coroutines.flow.StateFlow

/**
 * 顶层 FM 宿主与 `KG / WY / QQ` 子页之间的通信契约。
 */
internal interface FmTabHost {
    /** 顶部状态栏 + 顶栏高度之和（供子页做顶部避让）。 */
    val topChromeInsetFlow: StateFlow<Int>

    /** 底部导航栏 + 迷你播放器穿透区高度（供子页做底部安全避让）。 */
    val bottomChromeInsetFlow: StateFlow<Int>

    /** 左右系统栏与挖孔安全区内边距（leftPx to rightPx，供横屏子页避让挖孔）。 */
    val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>>

    /** 当前处于前台可见状态的音源；宿主退后台或被切走时为 `null`。 */
    val activePageSourceFlow: StateFlow<FmSource?>

    /** 子 Tab 内容滚动时回调当前纵向滚动偏移（用于驱动范式一顶栏清透磨砂）。 */
    fun onTabScrolled(tabIndex: Int, scrollYPx: Int)
}
