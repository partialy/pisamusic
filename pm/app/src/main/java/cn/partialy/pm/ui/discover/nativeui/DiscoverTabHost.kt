package cn.partialy.pm.ui.discover.nativeui

import kotlinx.coroutines.flow.StateFlow

/**
 * 发现页双 Tab 宿主与子页面（发现流 / 签到）之间的通信契约。
 */
internal interface DiscoverTabHost {
    val topChromeInsetFlow: StateFlow<Int>
    val bottomChromeInsetFlow: StateFlow<Int>

    fun onTabScrolled(tabIndex: Int, scrollYPx: Int)

    fun selectTab(position: Int, smoothScroll: Boolean = true)
}
