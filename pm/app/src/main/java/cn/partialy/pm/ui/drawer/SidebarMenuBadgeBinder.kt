package cn.partialy.pm.ui.drawer

import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import cn.partialy.pm.ui.im.ImFormatters

/**
 * 统一绑定三条杠（≡）的数字角标与红点优先级：
 * 1. 有未读消息（站内通知 / 联系作者）时优先显示圆形数字角标（最大 99+），隐藏红点；
 * 2. 无未读消息但存在侧栏规则红点时显示红点；
 * 3. 均无时全部隐藏。
 */
object SidebarMenuBadgeBinder {

    sealed class Display {
        data class Number(val text: String) : Display()
        data object RedDot : Display()
        data object None : Display()
    }

    fun resolve(state: SidebarMenuUiState): Display {
        val badgeText = ImFormatters.formatBadgeCount(state.messageBadgeCount)
        return when {
            badgeText.isNotEmpty() -> Display.Number(badgeText)
            state.hasRuleRedDot -> Display.RedDot
            else -> Display.None
        }
    }

    fun bind(state: SidebarMenuUiState, redDot: View?, badgeView: TextView?) {
        when (val display = resolve(state)) {
            is Display.Number -> {
                badgeView?.text = display.text
                badgeView?.isVisible = true
                redDot?.isVisible = false
            }
            Display.RedDot -> {
                badgeView?.isVisible = false
                redDot?.isVisible = true
            }
            Display.None -> {
                badgeView?.isVisible = false
                redDot?.isVisible = false
            }
        }
    }
}
