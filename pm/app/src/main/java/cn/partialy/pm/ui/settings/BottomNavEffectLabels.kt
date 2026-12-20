package cn.partialy.pm.ui.settings

import androidx.annotation.StringRes
import cn.partialy.pm.R
import cn.partialy.pm.utils.SettingsPrefs.BottomNavEffect

@get:StringRes
internal val BottomNavEffect.labelRes: Int
    get() = when (this) {
        BottomNavEffect.Frosted -> R.string.settings_bottom_nav_effect_frosted
        BottomNavEffect.LiquidGlass -> R.string.settings_bottom_nav_effect_liquid_glass
        BottomNavEffect.Classic -> R.string.settings_bottom_nav_effect_classic
    }
