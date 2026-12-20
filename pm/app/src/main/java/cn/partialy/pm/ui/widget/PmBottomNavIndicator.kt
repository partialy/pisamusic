package cn.partialy.pm.ui.widget

import android.content.Context
import android.view.View
import androidx.core.content.ContextCompat
import cn.partialy.pm.R

/**
 * 磨砂 / 经典底栏使用的轻量选中胶囊指示器。
 * 液态玻璃模式由顶层 [PmBottomNavLiquidDroplet] 接管。
 */
internal class PmBottomNavIndicator(context: Context) : View(context) {
    val isLiquidSettling: Boolean = false

    init {
        background = ContextCompat.getDrawable(context, R.drawable.bg_floating_nav_indicator)
        isClickable = false
        isFocusable = false
    }

    fun releaseLiquidDrag(): Boolean = false

    fun resetLiquidDrag() = Unit
}
