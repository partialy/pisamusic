package cn.partialy.pm.ui.home

import android.graphics.Rect
import android.view.View

/** 只在 ACTION_DOWN 读取实时可见范围；统一使用屏幕坐标，兼容折叠、平移和窗口 Insets。 */
internal fun View.drawerSwipeContains(screenX: Float, screenY: Float): Boolean {
    if (!isAttachedToWindow || !isShown || width <= 0 || height <= 0) return false
    val visible = Rect()
    if (!getGlobalVisibleRect(visible)) return false
    val origin = IntArray(2)
    rootView.getLocationOnScreen(origin)
    return DrawerSwipeHitPolicy.contains(
        screenX - origin[0], screenY - origin[1],
        visible.left, visible.top, visible.right, visible.bottom,
    )
}

internal object DrawerSwipeHitPolicy {
    fun contains(x: Float, y: Float, left: Int, top: Int, right: Int, bottom: Int): Boolean =
        x >= left && x < right && y >= top && y < bottom

    fun acceptsMineRegion(
        insideAppBar: Boolean,
        insideHero: Boolean,
        insideCards: Boolean,
        insideTopChrome: Boolean,
        insideStickyPlaylist: Boolean,
    ): Boolean = insideAppBar && (insideHero || insideCards) && !insideTopChrome && !insideStickyPlaylist
}
