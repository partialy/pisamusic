package cn.partialy.pm.ui.dialog

import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.settings.labelRes
import cn.partialy.pm.ui.widget.MiniPlayerAppearanceConfig
import cn.partialy.pm.ui.widget.MiniPlayerBackdropMode
import cn.partialy.pm.ui.widget.MiniPlayerWaterPalette
import cn.partialy.pm.ui.widget.MiniPlayerWaterTintMode
import cn.partialy.pm.utils.SettingsPrefs
import kotlinx.coroutines.launch

/**
 * 迷你播放器底盘与气泡水色调的共享展示文案与选择弹层（供导航栏弹层与播放器设置页共用）。
 */
internal object MiniPlayerAppearanceUiHelper {

    fun backdropModeLabel(context: Context, mode: MiniPlayerBackdropMode): String = when (mode) {
        MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV ->
            context.getString(R.string.settings_appearance_mini_player_backdrop_follow)
        MiniPlayerBackdropMode.WATER ->
            context.getString(R.string.settings_appearance_mini_player_backdrop_water)
        MiniPlayerBackdropMode.CLASSIC ->
            context.getString(R.string.settings_appearance_mini_player_backdrop_classic)
    }

    fun backdropModeSummary(
        context: Context,
        mode: MiniPlayerBackdropMode,
        navEffect: SettingsPrefs.BottomNavEffect = SettingsPrefs.getBottomNavEffect(context),
    ): String = when (mode) {
        MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV -> {
            val effectiveLabel = if (
                navEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
            ) {
                context.getString(SettingsPrefs.BottomNavEffect.Frosted.labelRes)
            } else {
                context.getString(navEffect.labelRes)
            }
            context.getString(R.string.settings_appearance_mini_player_backdrop_follow_summary, effectiveLabel)
        }
        MiniPlayerBackdropMode.WATER ->
            context.getString(R.string.settings_appearance_mini_player_backdrop_water_summary)
        MiniPlayerBackdropMode.CLASSIC ->
            context.getString(R.string.settings_appearance_mini_player_backdrop_classic_summary)
    }

    fun waterTintLabel(context: Context, tint: MiniPlayerWaterTintMode): String = when (tint) {
        MiniPlayerWaterTintMode.ICE_BLUE -> context.getString(R.string.settings_appearance_mini_player_tint_ice_blue)
        MiniPlayerWaterTintMode.MINT_SODA -> context.getString(R.string.settings_appearance_mini_player_tint_mint_soda)
        MiniPlayerWaterTintMode.PEACH_FIZZ -> context.getString(R.string.settings_appearance_mini_player_tint_peach_fizz)
        MiniPlayerWaterTintMode.FOLLOW_COVER -> context.getString(R.string.settings_appearance_mini_player_tint_follow_cover)
        MiniPlayerWaterTintMode.CUSTOM -> context.getString(R.string.settings_appearance_mini_player_tint_custom)
    }

    fun waterTintSummary(context: Context, tint: MiniPlayerWaterTintMode): String? =
        if (tint == MiniPlayerWaterTintMode.CUSTOM) {
            context.getString(R.string.settings_appearance_mini_player_tint_custom_summary)
        } else {
            null
        }

    fun waterTintSwatchColor(config: MiniPlayerAppearanceConfig): Int = when (config.tintMode) {
        MiniPlayerWaterTintMode.ICE_BLUE -> MiniPlayerWaterPalette.ICE_BLUE.primary
        MiniPlayerWaterTintMode.MINT_SODA -> MiniPlayerWaterPalette.MINT_SODA.primary
        MiniPlayerWaterTintMode.PEACH_FIZZ -> MiniPlayerWaterPalette.PEACH_FIZZ.primary
        MiniPlayerWaterTintMode.FOLLOW_COVER -> 0xFF8B5CF6.toInt()
        MiniPlayerWaterTintMode.CUSTOM -> config.customPrimaryColor
    }

    fun waterFpsLabel(context: Context, fps: Int): String = if (fps == 0) {
        context.getString(R.string.mini_player_water_fps_unlimited_label)
    } else {
        context.getString(R.string.mini_player_water_fps_value, fps)
    }

    fun showWaterTintPicker(
        activity: ComponentActivity,
        onSaved: () -> Unit,
    ) {
        activity.lifecycleScope.launch {
            val currentConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(activity)
            val options = listOf(
                SettingsOption(
                    id = MiniPlayerWaterTintMode.ICE_BLUE.key,
                    label = waterTintLabel(activity, MiniPlayerWaterTintMode.ICE_BLUE),
                    summary = waterTintSummary(activity, MiniPlayerWaterTintMode.ICE_BLUE),
                    badge = activity.getString(R.string.settings_option_badge_default),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.MINT_SODA.key,
                    label = waterTintLabel(activity, MiniPlayerWaterTintMode.MINT_SODA),
                    summary = waterTintSummary(activity, MiniPlayerWaterTintMode.MINT_SODA),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.PEACH_FIZZ.key,
                    label = waterTintLabel(activity, MiniPlayerWaterTintMode.PEACH_FIZZ),
                    summary = waterTintSummary(activity, MiniPlayerWaterTintMode.PEACH_FIZZ),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.FOLLOW_COVER.key,
                    label = waterTintLabel(activity, MiniPlayerWaterTintMode.FOLLOW_COVER),
                    summary = waterTintSummary(activity, MiniPlayerWaterTintMode.FOLLOW_COVER),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.CUSTOM.key,
                    label = waterTintLabel(activity, MiniPlayerWaterTintMode.CUSTOM),
                    summary = waterTintSummary(activity, MiniPlayerWaterTintMode.CUSTOM),
                ),
            )
            val selectedIndex = options.indexOfFirst { it.id == currentConfig.tintMode.key }.coerceAtLeast(0)
            val picked = showSettingsOptionPicker(
                context = activity,
                title = activity.getString(R.string.settings_appearance_mini_player_tint_title),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val nextTint = MiniPlayerWaterTintMode.fromKey(picked.id) ?: return@launch
            if (nextTint == MiniPlayerWaterTintMode.CUSTOM) {
                SettingsPrefs.setMiniPlayerAppearanceConfig(
                    activity,
                    currentConfig.copy(tintMode = MiniPlayerWaterTintMode.CUSTOM),
                )
                onSaved()
                ColorPickerBottomSheet.show(
                    activity = activity,
                    initialColor = currentConfig.customPrimaryColor,
                    allowAlpha = false,
                    title = activity.getString(R.string.mini_player_water_custom_pick_primary_title),
                ) { pickedColor ->
                    val latest = SettingsPrefs.getMiniPlayerAppearanceConfig(activity)
                    SettingsPrefs.setMiniPlayerAppearanceConfig(
                        activity,
                        latest.copy(
                            tintMode = MiniPlayerWaterTintMode.CUSTOM,
                            customPrimaryColor = pickedColor,
                        ),
                    )
                    onSaved()
                }
            } else {
                SettingsPrefs.setMiniPlayerAppearanceConfig(
                    activity,
                    currentConfig.copy(tintMode = nextTint),
                )
                onSaved()
            }
        }
    }
}
