package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmScreenOrientationController
import cn.partialy.pm.ui.dialog.BottomNavStyleSettingsBottomSheet
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.ui.settings.labelRes
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class AppearanceSettingsActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_appearance_title) }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val localModePriorityEnabled = SettingsPrefs.isLocalModePriorityEnabled(this)
        val screenOrientationMode = SettingsPrefs.getScreenOrientationMode(this)
        val edgeFeatherEnabled = SettingsPrefs.isHeaderEdgeFeatherEnabled(this)
        val splashColorScheme = SettingsPrefs.getSplashColorScheme(this)
        val bottomNavStyle = SettingsPrefs.getBottomNavStyle(this)
        val landscapeNavPosition = SettingsPrefs.getLandscapeNavPosition(this)
        val bottomNavEffect = SettingsPrefs.getBottomNavEffect(this)
        val miniFollowsBottomNav = SettingsPrefs.getMiniPlayerAppearanceConfig(this).backdropMode.isFollowBottomNav
        val liquidSensorAvailable = (bottomNavStyle.isFloating ||
            landscapeNavPosition == SettingsPrefs.LandscapeNavPosition.Left ||
            miniFollowsBottomNav) &&
            (bottomNavEffect == SettingsPrefs.BottomNavEffect.Frosted ||
                (bottomNavEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU))
        val items = buildList {
            add(
                SubSettingsItem.Switch(
                    id = ITEM_LOCAL_MODE_PRIORITY,
                    title = getString(R.string.settings_appearance_local_mode_priority_title),
                    summary = getString(R.string.settings_appearance_local_mode_priority_summary),
                    checked = localModePriorityEnabled,
                    iconRes = R.drawable.ic_local_music_folder,
                    iconTone = SettingsTone.EMERALD,
                ),
            )
            add(
                SubSettingsItem.Option(
                    id = ITEM_SCREEN_ORIENTATION,
                    title = getString(R.string.settings_appearance_screen_orientation_title),
                    value = screenOrientationLabel(screenOrientationMode),
                    iconRes = R.drawable.ic_rotate_screen_24,
                    iconTone = SettingsTone.SKY,
                    accentValue = true,
                ),
            )
            add(
                SubSettingsItem.Option(
                    id = "theme_mode",
                    title = getString(R.string.settings_appearance_theme),
                    value = themeLabel(SettingsPrefs.getThemeMode(this@AppearanceSettingsActivity)),
                    iconRes = R.drawable.ic_sider_sun_24,
                    iconTone = SettingsTone.ROSE,
                ),
            )
            add(
                SubSettingsItem.Option(
                    id = ITEM_BOTTOM_NAV_STYLE,
                    title = getString(R.string.settings_appearance_bottom_nav_style_title),
                    value = bottomNavStyleDisplayValue(bottomNavStyle),
                    iconRes = R.drawable.ic_library_24,
                    iconTone = SettingsTone.SKY,
                    accentValue = true,
                ),
            )
            add(
                SubSettingsItem.Option(
                    id = ITEM_LANDSCAPE_NAV_POSITION,
                    title = getString(R.string.settings_appearance_landscape_nav_position_title),
                    value = landscapeNavPositionLabel(landscapeNavPosition),
                    summary = getString(R.string.settings_appearance_landscape_nav_position_summary),
                    iconRes = R.drawable.ic_library_24,
                    iconTone = SettingsTone.SKY,
                    accentValue = true,
                ),
            )
            add(
                SubSettingsItem.Switch(
                    id = ITEM_IMMERSIVE_FULLSCREEN,
                    title = getString(R.string.settings_appearance_immersive_fullscreen_title),
                    summary = getString(R.string.settings_appearance_immersive_fullscreen_summary),
                    checked = SettingsPrefs.isLandscapeImmersiveFullscreenEnabled(this@AppearanceSettingsActivity),
                    iconRes = R.drawable.ic_fullscreen_24,
                    iconTone = SettingsTone.EMERALD,
                ),
            )
            add(
                SubSettingsItem.Option(
                    id = ITEM_SPLASH_COLOR_SCHEME,
                    title = getString(R.string.settings_appearance_splash_color_scheme_title),
                    value = splashColorSchemeLabel(splashColorScheme),
                    summary = null,
                    enabled = true,
                    iconRes = R.drawable.ic_sider_theme_24,
                    iconTone = SettingsTone.VIOLET,
                    valueSwatchColor = splashColorSwatch(splashColorScheme),
                ),
            )
            add(
                SubSettingsItem.Switch(
                    id = ITEM_FROSTED_GLASS,
                    title = getString(R.string.settings_appearance_frosted_glass_title),
                    checked = SettingsPrefs.isHeaderFrostedGlassEnabled(this@AppearanceSettingsActivity),
                    iconRes = R.drawable.ic_lighting_24,
                    iconTone = SettingsTone.SKY,
                ),
            )
            add(
                SubSettingsItem.Option(
                    id = ITEM_BOTTOM_NAV_EFFECT,
                    title = getString(R.string.settings_bottom_nav_effect_title),
                    value = getString(bottomNavEffect.labelRes),
                    iconRes = R.drawable.ic_library_24,
                    iconTone = SettingsTone.EMERALD,
                    accentValue = true,
                ),
            )
            add(
                SubSettingsItem.Switch(
                    id = ITEM_BOTTOM_NAV_LIQUID_SENSOR_HIGHLIGHT,
                    title = getString(R.string.settings_bottom_nav_liquid_sensor_highlight_title),
                    summary = getString(
                        if (liquidSensorAvailable) {
                            R.string.settings_bottom_nav_liquid_sensor_highlight_summary
                        } else {
                            R.string.settings_bottom_nav_liquid_sensor_highlight_disabled_summary
                        },
                    ),
                    checked = SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(this@AppearanceSettingsActivity),
                    enabled = liquidSensorAvailable,
                    iconRes = R.drawable.ic_lighting_24,
                    iconTone = SettingsTone.AMBER,
                ),
            )
            add(
                SubSettingsItem.Switch(
                    id = ITEM_EDGE_FEATHER,
                    title = getString(R.string.settings_appearance_edge_feather_title),
                    checked = edgeFeatherEnabled,
                    iconRes = R.drawable.ic_chevron_down_24,
                    iconTone = SettingsTone.VIOLET,
                ),
            )
            add(
                SubSettingsItem.Stepper(
                    id = ITEM_FEATHER_HEIGHT,
                    title = getString(R.string.settings_appearance_feather_height_title),
                    value = SettingsPrefs.getHeaderFeatherHeightDp(this@AppearanceSettingsActivity),
                    range = SettingsPrefs.HEADER_FEATHER_DP_RANGE,
                    inputContentDescription = getString(R.string.settings_appearance_feather_height_input_description),
                    enabled = edgeFeatherEnabled,
                    iconRes = R.drawable.ic_sort_24,
                    iconTone = SettingsTone.AMBER,
                ),
            )
        }
        return listOf(
            SubSettingsSection(
                id = "appearance",
                title = getString(R.string.settings_appearance_section_general),
                items = items,
            ),
        )
    }

    private fun splashColorSwatch(scheme: SettingsPrefs.SplashColorScheme): Int = ContextCompat.getColor(
        this,
        when (scheme) {
            SettingsPrefs.SplashColorScheme.Sky -> R.color.settings_splash_swatch_sky
            SettingsPrefs.SplashColorScheme.Violet -> R.color.settings_splash_swatch_violet
            SettingsPrefs.SplashColorScheme.Emerald -> R.color.settings_splash_swatch_emerald
            SettingsPrefs.SplashColorScheme.Rose -> R.color.settings_splash_swatch_rose
        },
    )

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            ITEM_SCREEN_ORIENTATION -> showScreenOrientationPicker()
            "theme_mode" -> showThemePicker()
            ITEM_BOTTOM_NAV_STYLE -> showBottomNavStyleSettings()
            ITEM_LANDSCAPE_NAV_POSITION -> showLandscapeNavPositionPicker()
            ITEM_BOTTOM_NAV_EFFECT -> showBottomNavEffectPicker()
            ITEM_SPLASH_COLOR_SCHEME -> showSplashColorSchemePicker()
        }
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            ITEM_LOCAL_MODE_PRIORITY -> {
                SettingsPrefs.setLocalModePriorityEnabled(this, checked)
                refreshSettings()
            }
            ITEM_IMMERSIVE_FULLSCREEN -> {
                SettingsPrefs.setLandscapeImmersiveFullscreenEnabled(this, checked)
                syncLandscapeImmersiveFullscreen()
                refreshSettings()
            }
            ITEM_FROSTED_GLASS -> {
                SettingsPrefs.setHeaderFrostedGlassEnabled(this, checked)
                refreshSettings()
            }
            ITEM_EDGE_FEATHER -> {
                SettingsPrefs.setHeaderEdgeFeatherEnabled(this, checked)
                refreshSettings()
            }
            ITEM_BOTTOM_NAV_LIQUID_SENSOR_HIGHLIGHT -> {
                SettingsPrefs.setBottomNavLiquidSensorHighlightEnabled(this, checked)
                refreshSettings()
            }
        }
    }

    override fun onSettingsStepperChanged(item: SubSettingsItem.Stepper, value: Int) {
        if (item.id == ITEM_FEATHER_HEIGHT) {
            SettingsPrefs.setHeaderFeatherHeightDp(this, value)
        }
    }

    private fun screenOrientationLabel(mode: SettingsPrefs.ScreenOrientationMode): String = when (mode) {
        SettingsPrefs.ScreenOrientationMode.Auto -> getString(R.string.settings_appearance_screen_orientation_auto)
        SettingsPrefs.ScreenOrientationMode.Landscape -> getString(R.string.settings_appearance_screen_orientation_landscape)
        SettingsPrefs.ScreenOrientationMode.Portrait -> getString(R.string.settings_appearance_screen_orientation_portrait)
    }

    private fun showScreenOrientationPicker() {
        lifecycleScope.launch {
            val modes = listOf(
                SettingsPrefs.ScreenOrientationMode.Auto,
                SettingsPrefs.ScreenOrientationMode.Landscape,
                SettingsPrefs.ScreenOrientationMode.Portrait,
            )
            val current = SettingsPrefs.getScreenOrientationMode(this@AppearanceSettingsActivity)
            val picked = showSettingsOptionPicker(
                context = this@AppearanceSettingsActivity,
                title = getString(R.string.settings_appearance_screen_orientation_title),
                options = modes.map { mode ->
                    SettingsOption(
                        id = mode.name,
                        label = screenOrientationLabel(mode),
                        summary = when (mode) {
                            SettingsPrefs.ScreenOrientationMode.Auto ->
                                getString(R.string.settings_appearance_screen_orientation_auto_summary)
                            SettingsPrefs.ScreenOrientationMode.Landscape ->
                                getString(R.string.settings_appearance_screen_orientation_landscape_summary)
                            SettingsPrefs.ScreenOrientationMode.Portrait ->
                                getString(R.string.settings_appearance_screen_orientation_portrait_summary)
                        },
                        badge = if (mode == SettingsPrefs.ScreenOrientationMode.Auto) {
                            getString(R.string.settings_option_badge_default)
                        } else {
                            null
                        },
                    )
                },
                selectedIndex = modes.indexOf(current).coerceAtLeast(0),
            ) ?: return@launch
            val next = modes.firstOrNull { it.name == picked.id } ?: return@launch
            SettingsPrefs.setScreenOrientationMode(this@AppearanceSettingsActivity, next)
            PmScreenOrientationController.applyToAll(next)
            refreshSettings()
        }
    }

    private fun themeLabel(mode: SettingsPrefs.ThemeMode): String = when (mode) {
        SettingsPrefs.ThemeMode.Dark -> getString(R.string.settings_theme_dark)
        SettingsPrefs.ThemeMode.Light -> getString(R.string.settings_theme_light)
        SettingsPrefs.ThemeMode.System -> getString(R.string.settings_theme_system_default)
    }

    private fun showThemePicker() {
        lifecycleScope.launch {
            val modes = listOf(SettingsPrefs.ThemeMode.System, SettingsPrefs.ThemeMode.Light, SettingsPrefs.ThemeMode.Dark)
            val picked = showSettingsOptionPicker(this@AppearanceSettingsActivity,
                getString(R.string.settings_appearance_theme),
                modes.mapIndexed { i, mode -> SettingsOption(i.toString(), themeLabel(mode)) },
                modes.indexOf(SettingsPrefs.getThemeMode(this@AppearanceSettingsActivity))) ?: return@launch
            val mode = modes[picked.id.toInt()]
            SettingsPrefs.setThemeMode(this@AppearanceSettingsActivity, mode)
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(SettingsPrefs.toNightMode(mode))
            recreate()
        }
    }

    private fun splashColorSchemeLabel(scheme: SettingsPrefs.SplashColorScheme): String = when (scheme) {
        SettingsPrefs.SplashColorScheme.Sky -> getString(R.string.settings_appearance_splash_scheme_sky)
        SettingsPrefs.SplashColorScheme.Violet -> getString(R.string.settings_appearance_splash_scheme_violet)
        SettingsPrefs.SplashColorScheme.Emerald -> getString(R.string.settings_appearance_splash_scheme_emerald)
        SettingsPrefs.SplashColorScheme.Rose -> getString(R.string.settings_appearance_splash_scheme_rose)
    }

    private fun showSplashColorSchemePicker() {
        lifecycleScope.launch {
            val current = SettingsPrefs.getSplashColorScheme(this@AppearanceSettingsActivity)
            val options = listOf(
                SettingsOption(
                    id = "sky",
                    label = getString(R.string.settings_appearance_splash_scheme_sky),
                    badge = getString(R.string.settings_option_badge_default),
                ),
                SettingsOption(
                    id = "violet",
                    label = getString(R.string.settings_appearance_splash_scheme_violet),
                ),
                SettingsOption(
                    id = "emerald",
                    label = getString(R.string.settings_appearance_splash_scheme_emerald),
                ),
                SettingsOption(
                    id = "rose",
                    label = getString(R.string.settings_appearance_splash_scheme_rose),
                ),
            )
            val selectedIndex = when (current) {
                SettingsPrefs.SplashColorScheme.Sky -> 0
                SettingsPrefs.SplashColorScheme.Violet -> 1
                SettingsPrefs.SplashColorScheme.Emerald -> 2
                SettingsPrefs.SplashColorScheme.Rose -> 3
            }
            val picked = showSettingsOptionPicker(
                context = this@AppearanceSettingsActivity,
                title = getString(R.string.settings_appearance_splash_color_scheme_title),
                options = options,
                selectedIndex = selectedIndex,
            )
            val next = when (picked?.id) {
                "sky" -> SettingsPrefs.SplashColorScheme.Sky
                "violet" -> SettingsPrefs.SplashColorScheme.Violet
                "emerald" -> SettingsPrefs.SplashColorScheme.Emerald
                "rose" -> SettingsPrefs.SplashColorScheme.Rose
                else -> return@launch
            }
            SettingsPrefs.setSplashColorScheme(this@AppearanceSettingsActivity, next)
            refreshSettings()
        }
    }

    private fun bottomNavStyleDisplayValue(style: SettingsPrefs.BottomNavStyle): String {
        val label = when (style) {
            SettingsPrefs.BottomNavStyle.Classic -> getString(R.string.settings_appearance_bottom_nav_style_classic)
            SettingsPrefs.BottomNavStyle.SingleIsland -> getString(R.string.settings_appearance_bottom_nav_style_single)
            SettingsPrefs.BottomNavStyle.DualIsland -> getString(R.string.settings_appearance_bottom_nav_style_dual)
        }
        if (style != SettingsPrefs.BottomNavStyle.DualIsland) return label
        val posLabel = getString(
            if (SettingsPrefs.getBottomNavCoverPosition(this) == SettingsPrefs.BottomNavCoverPosition.Left) {
                R.string.settings_appearance_bottom_nav_cover_left
            } else {
                R.string.settings_appearance_bottom_nav_cover_right
            },
        )
        return "$label · $posLabel"
    }

    private fun showBottomNavStyleSettings() {
        BottomNavStyleSettingsBottomSheet.show(this) {
            refreshSettings()
        }
    }

    private fun landscapeNavPositionLabel(position: SettingsPrefs.LandscapeNavPosition): String = when (position) {
        SettingsPrefs.LandscapeNavPosition.Bottom -> getString(R.string.settings_appearance_landscape_nav_position_bottom)
        SettingsPrefs.LandscapeNavPosition.Left -> getString(R.string.settings_appearance_landscape_nav_position_left)
    }

    private fun showLandscapeNavPositionPicker() {
        lifecycleScope.launch {
            val positions = listOf(
                SettingsPrefs.LandscapeNavPosition.Bottom,
                SettingsPrefs.LandscapeNavPosition.Left,
            )
            val current = SettingsPrefs.getLandscapeNavPosition(this@AppearanceSettingsActivity)
            val picked = showSettingsOptionPicker(
                context = this@AppearanceSettingsActivity,
                title = getString(R.string.settings_appearance_landscape_nav_position_title),
                options = positions.map { pos ->
                    SettingsOption(
                        id = pos.name,
                        label = landscapeNavPositionLabel(pos),
                        summary = if (pos == SettingsPrefs.LandscapeNavPosition.Left) {
                            getString(R.string.settings_appearance_landscape_nav_position_summary)
                        } else {
                            null
                        },
                    )
                },
                selectedIndex = positions.indexOf(current).coerceAtLeast(0),
            ) ?: return@launch
            SettingsPrefs.setLandscapeNavPosition(
                this@AppearanceSettingsActivity,
                positions.first { it.name == picked.id },
            )
            refreshSettings()
        }
    }

    private fun showBottomNavEffectPicker() {
        lifecycleScope.launch {
            val effects = SettingsPrefs.BottomNavEffect.entries
            val picked = showSettingsOptionPicker(
                context = this@AppearanceSettingsActivity,
                title = getString(R.string.settings_bottom_nav_effect_title),
                options = effects.map { effect ->
                    SettingsOption(
                        id = effect.name,
                        label = getString(effect.labelRes),
                        summary = when (effect) {
                            SettingsPrefs.BottomNavEffect.Frosted ->
                                getString(R.string.settings_bottom_nav_effect_frosted_summary)
                            SettingsPrefs.BottomNavEffect.LiquidGlass ->
                                getString(R.string.settings_bottom_nav_effect_liquid_glass_summary)
                            SettingsPrefs.BottomNavEffect.Classic -> null
                        },
                    )
                },
                selectedIndex = effects.indexOf(SettingsPrefs.getBottomNavEffect(this@AppearanceSettingsActivity)),
            ) ?: return@launch
            SettingsPrefs.setBottomNavEffect(this@AppearanceSettingsActivity, effects.first { it.name == picked.id })
            refreshSettings()
        }
    }

    companion object {
        private const val ITEM_LOCAL_MODE_PRIORITY = "local_mode_priority"
        private const val ITEM_SCREEN_ORIENTATION = "screen_orientation"
        private const val ITEM_BOTTOM_NAV_STYLE = "bottom_nav_style"
        private const val ITEM_LANDSCAPE_NAV_POSITION = "landscape_nav_position"
        private const val ITEM_IMMERSIVE_FULLSCREEN = "landscape_immersive_fullscreen"
        private const val ITEM_SPLASH_COLOR_SCHEME = "splash_color_scheme"
        private const val ITEM_FROSTED_GLASS = "header_frosted_glass"
        private const val ITEM_BOTTOM_NAV_EFFECT = "bottom_nav_frosted_glass" // 兼容已发布的设置跳转
        private const val ITEM_BOTTOM_NAV_LIQUID_SENSOR_HIGHLIGHT = "bottom_nav_liquid_sensor_highlight"
        private const val ITEM_EDGE_FEATHER = "header_edge_feather"
        private const val ITEM_FEATHER_HEIGHT = "header_feather_height"
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, AppearanceSettingsActivity::class.java),
            )
        }
    }
}
