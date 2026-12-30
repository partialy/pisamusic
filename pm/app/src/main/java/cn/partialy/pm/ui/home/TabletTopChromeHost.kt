package cn.partialy.pm.ui.home

import android.view.View
import android.view.ViewGroup
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 大屏（平板横屏）顶部三段式悬浮导航栏协调接口。
 * 供 `SearchFragment` 与各主页左上角 `PmGlassSegmentedTabs` 调用。
 */
internal interface TabletTopChromeHost {
    /** 当前窗口是否启用大屏顶部三段式导航栏模式。 */
    val isTabletTopNavMode: Boolean

    /** 正常展开状态下顶栏占据的顶部安全高度（含状态栏高度，px），供平铺搜索页做平滑上收避让。 */
    val tabletTopChromeReservedHeightFlow: StateFlow<Int>

    /** 状态栏以外的主导航高度，以及从窗口起始侧到主导航的可用宽度。 */
    val tabletTopChromeSlotFlow: StateFlow<TabletTopChromeSlot?>

    /** 大屏顶层搜索页聚焦/弹出键盘时收起或恢复顶部居中导航栏与右上角按钮。 */
    fun setTabletTopChromeCollapsedForSearch(collapsed: Boolean, animate: Boolean = true)

    /** 长按左上角分段胶囊时统一呼出导航栏与底盘设置面板。 */
    fun openBottomNavStyleSettingsFromTopBar()
}

data class TabletTopChromeSlot(val leadingWidthPx: Int, val rowHeightPx: Int)

/** 页内分段完整放不下时整行下移，并通过回调同步页面的顶部留白。 */
internal fun TabletTopChromeHost.bindTabletLeadingTabs(
    owner: LifecycleOwner,
    header: View,
    tabs: View,
    onOffsetChanged: (Int) -> Unit,
) {
    if (!isTabletTopNavMode) return
    val gapPx = (4f * header.resources.displayMetrics.density).roundToInt()
    var slot = tabletTopChromeSlotFlow.value

    fun updateOffset() {
        val available = slot ?: return
        if (tabs.width == 0) return
        val requiredWidth = header.paddingStart + tabs.width + gapPx
        val offset = if (requiredWidth > available.leadingWidthPx) available.rowHeightPx else 0
        if ((header.layoutParams as ViewGroup.MarginLayoutParams).topMargin == offset) return
        header.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = offset }
        onOffsetChanged(offset)
    }

    val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateOffset() }
    header.addOnLayoutChangeListener(layoutListener)
    tabs.addOnLayoutChangeListener(layoutListener)
    owner.lifecycleScope.launch {
        tabletTopChromeSlotFlow.collect { next ->
            slot = next
            updateOffset()
        }
    }
}
