package cn.partialy.pm.ui.home.refreshed

import kotlinx.coroutines.flow.StateFlow

/**
 * 焕新首页宿主与子 Tab 之间的通信契约。
 */
internal interface HomeRefreshedTabHost {
    /** 顶部状态栏 + 48dp 顶栏高度之和（供范式一与范式二子页做顶部避让）。 */
    val topChromeInsetFlow: StateFlow<Int>

    /** 底部导航栏 + 迷你播放器穿透区高度（供子页列表做底部安全避让）。 */
    val bottomChromeInsetFlow: StateFlow<Int>

    /** 左右系统栏与挖孔安全区内边距（leftPx to rightPx，供横屏子页避让挖孔）。 */
    val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>>

    /** 子 Tab 内容滚动时回调当前纵向滚动偏移（用于驱动范式一顶栏清透磨砂）。 */
    fun onTabScrolled(tabIndex: Int, scrollYPx: Int)

    /** 从子 Tab 内部切换首页顶部 Tab（0 推荐 / 1 FM / 2 云盘 / 3 歌单）。 */
    fun selectTab(position: Int, smoothScroll: Boolean = true)
}

/**
 * 可选响应外观设置热刷新的子 Tab 接口。
 */
internal interface HomeRefreshedAppearanceObserver {
    fun onHostAppearanceSettingsChanged()
}
