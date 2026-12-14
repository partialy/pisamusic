package cn.partialy.pm.ui.mine

/**
 * 「我的」页面双套布局（经典 [MineFragment] / 焕新 [MineRefreshedFragment]）的统一宿主契约。
 * MainActivity 只依赖此接口，避免与具体布局实现耦合。
 */
interface MinePageHost {
    /** 额外允许左滑揭露侧栏的内容起点，默认经典布局不扩展。 */
    fun canSwipeOpenDrawerAt(screenX: Float, screenY: Float): Boolean = false
    fun refreshProfileBackground()
    fun refreshAccountHeader()
    fun restoreSystemBarStyleForCurrentHeader()
    fun selectTab(tabKey: String, smoothScroll: Boolean = true) {}
}
