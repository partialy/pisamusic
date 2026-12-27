package cn.partialy.pm.ui.localmain

import kotlinx.coroutines.flow.StateFlow

/**
 * [cn.partialy.pm.activity.LocalMainActivity] 向子 Tab 暴露的宿主契约。
 */
internal interface LocalMainHost {
    val bottomContentInsetFlow: StateFlow<Int>
    fun requestReconnect()
    fun setBottomChromeVisible(visible: Boolean)
    fun notifyLocalLibraryMutated()
}
