package cn.partialy.pm.ui.mine

/**
 * 「我的」页面双套布局（经典 [MineFragment] / 焕新 [MineRefreshedFragment]）的统一宿主契约。
 * MainActivity 只依赖此接口，避免与具体布局实现耦合。
 */
interface MinePageHost {
    fun refreshProfileBackground()
    fun refreshAccountHeader()
    fun restoreSystemBarStyleForCurrentHeader()
}
