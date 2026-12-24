package cn.partialy.pm.ui.home

import kotlinx.coroutines.flow.StateFlow

internal interface MainBottomChromeHost {
    /** 焕新模式下内容容器穿透至屏幕底部时，子页列表需预留的底部安全像素高度；未穿透时为 0。 */
    val bottomContentInsetFlow: StateFlow<Int>

    /** 横屏左侧导航栏启用时，顶层页面内容区需额外避让的左侧像素宽度（背景渐变仍全宽铺满）；未启用时为 0。 */
    val leftContentInsetFlow: StateFlow<Int>
}
