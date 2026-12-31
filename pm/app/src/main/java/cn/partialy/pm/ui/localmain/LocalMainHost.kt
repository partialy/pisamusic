package cn.partialy.pm.ui.localmain

import kotlinx.coroutines.flow.StateFlow

/**
 * [cn.partialy.pm.activity.LocalMainActivity] 向离线页面暴露的宿主契约。
 */
internal interface LocalMainHost {
    val bottomContentInsetFlow: StateFlow<Int>
    fun requestReconnect()
    fun setToolsOpen(open: Boolean)
    fun openLocalMediaMatchTasks(jobId: String?): Boolean
    fun closeLocalMediaMatchTasks(): Boolean
    fun notifyLocalLibraryMutated()
}
