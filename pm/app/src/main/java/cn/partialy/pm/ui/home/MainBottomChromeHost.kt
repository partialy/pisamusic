package cn.partialy.pm.ui.home

import kotlinx.coroutines.flow.StateFlow

internal interface MainBottomChromeHost {
    /** 焕新模式下内容容器穿透至屏幕底部时，子页列表需预留的底部安全像素高度；未穿透时为 0。 */
    val bottomContentInsetFlow: StateFlow<Int>
}
