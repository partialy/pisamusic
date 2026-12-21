package cn.partialy.pm.ui.discover.nativeui

import kotlinx.coroutines.flow.StateFlow

/**
 * 发现页三 Tab 宿主与子页面（发现流 / 签到 / FAQ）之间的通信契约。
 */
internal interface DiscoverTabHost {
    val topChromeInsetFlow: StateFlow<Int>
    val bottomChromeInsetFlow: StateFlow<Int>
    val horizontalSafeInsetFlow: StateFlow<Pair<Int, Int>>

    fun onTabScrolled(tabIndex: Int, scrollYPx: Int)

    fun selectTab(position: Int, smoothScroll: Boolean = true)

    fun openFaqDetail(faqId: String)

    fun openFaqSheet(sheet: cn.partialy.pm.activity.MainFaqSheetTarget) {}
}
