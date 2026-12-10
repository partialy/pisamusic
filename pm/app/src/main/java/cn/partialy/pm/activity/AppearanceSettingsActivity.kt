package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class AppearanceSettingsActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_appearance_title) }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val edgeFeatherEnabled = SettingsPrefs.isHeaderEdgeFeatherEnabled(this)
        val layoutMode = SettingsPrefs.getLayoutMode(this)
        val refreshedLayout = layoutMode == SettingsPrefs.LayoutMode.Refreshed
        val splashColorScheme = SettingsPrefs.getSplashColorScheme(this)
        return listOf(
            SubSettingsSection(
                id = "appearance",
                title = getString(R.string.settings_appearance_section_general),
                items = listOf(
                    SubSettingsItem.Option(
                        id = "theme_mode",
                        title = getString(R.string.settings_appearance_theme),
                        value = themeLabel(SettingsPrefs.getThemeMode(this)),
                        iconRes = R.drawable.ic_sider_sun_24,
                        iconTone = SettingsTone.ROSE,
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_LAYOUT_MODE,
                        title = getString(R.string.settings_appearance_layout_mode_title),
                        value = layoutModeLabel(layoutMode),
                        iconRes = R.drawable.ic_home_24,
                        iconTone = SettingsTone.SKY,
                        accentValue = true,
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_SPLASH_COLOR_SCHEME,
                        title = getString(R.string.settings_appearance_splash_color_scheme_title),
                        value = splashColorSchemeLabel(splashColorScheme),
                        summary = if (refreshedLayout) null else getString(R.string.settings_appearance_splash_color_scheme_classic_disabled_summary),
                        enabled = refreshedLayout,
                        iconRes = R.drawable.ic_sider_theme_24,
                        iconTone = SettingsTone.VIOLET,
                        valueSwatchColor = splashColorSwatch(splashColorScheme),
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_FROSTED_GLASS,
                        title = getString(R.string.settings_appearance_frosted_glass_title),
                        checked = SettingsPrefs.isHeaderFrostedGlassEnabled(this),
                        iconRes = R.drawable.ic_lighting_24,
                        iconTone = SettingsTone.SKY,
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_BOTTOM_NAV_FROSTED_GLASS,
                        title = getString(R.string.settings_appearance_bottom_nav_frosted_glass_title),
                        checked = SettingsPrefs.isBottomNavFrostedGlassEnabled(this),
                        iconRes = R.drawable.ic_library_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_EDGE_FEATHER,
                        title = getString(R.string.settings_appearance_edge_feather_title),
                        checked = edgeFeatherEnabled,
                        iconRes = R.drawable.ic_expand_more_24,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Stepper(
                        id = ITEM_FEATHER_HEIGHT,
                        title = getString(R.string.settings_appearance_feather_height_title),
                        value = SettingsPrefs.getHeaderFeatherHeightDp(this),
                        range = SettingsPrefs.HEADER_FEATHER_DP_RANGE,
                        inputContentDescription = getString(R.string.settings_appearance_feather_height_input_description),
                        enabled = edgeFeatherEnabled,
                        iconRes = R.drawable.ic_sort_24,
                        iconTone = SettingsTone.AMBER,
                    ),
                ),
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
            "theme_mode" -> showThemePicker()
            ITEM_LAYOUT_MODE -> showLayoutModePicker()
            ITEM_SPLASH_COLOR_SCHEME -> showSplashColorSchemePicker()
        }
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            ITEM_FROSTED_GLASS -> {
                SettingsPrefs.setHeaderFrostedGlassEnabled(this, checked)
                refreshSettings()
            }
            ITEM_BOTTOM_NAV_FROSTED_GLASS -> {
                SettingsPrefs.setBottomNavFrostedGlassEnabled(this, checked)
                refreshSettings()
            }
            ITEM_EDGE_FEATHER -> {
                SettingsPrefs.setHeaderEdgeFeatherEnabled(this, checked)
                refreshSettings()
            }
        }
    }

    override fun onSettingsStepperChanged(item: SubSettingsItem.Stepper, value: Int) {
        if (item.id == ITEM_FEATHER_HEIGHT) {
            SettingsPrefs.setHeaderFeatherHeightDp(this, value)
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

    private fun layoutModeLabel(mode: SettingsPrefs.LayoutMode): String = when (mode) {
        SettingsPrefs.LayoutMode.Classic -> getString(R.string.settings_appearance_layout_mode_classic)
        SettingsPrefs.LayoutMode.Refreshed -> getString(R.string.settings_appearance_layout_mode_refreshed)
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

    private fun showLayoutModePicker() {
        lifecycleScope.launch {
            val current = SettingsPrefs.getLayoutMode(this@AppearanceSettingsActivity)
            val picked = showSettingsOptionPicker(
                context = this@AppearanceSettingsActivity,
                title = getString(R.string.settings_appearance_layout_mode_title),
                options = listOf(
                    SettingsOption(
                        id = "refreshed",
                        label = getString(R.string.settings_appearance_layout_mode_refreshed),
                        summary = getString(R.string.settings_appearance_layout_mode_refreshed_summary),
                        badge = getString(R.string.settings_option_badge_default),
                    ),
                    SettingsOption(
                        id = "classic",
                        label = getString(R.string.settings_appearance_layout_mode_classic),
                        summary = getString(R.string.settings_appearance_layout_mode_classic_summary),
                    ),
                ),
                selectedIndex = when (current) {
                    SettingsPrefs.LayoutMode.Refreshed -> 0
                    SettingsPrefs.LayoutMode.Classic -> 1
                },
            )
            val next = when (picked?.id) {
                "refreshed" -> SettingsPrefs.LayoutMode.Refreshed
                "classic" -> SettingsPrefs.LayoutMode.Classic
                else -> return@launch
            }
            SettingsPrefs.setLayoutMode(this@AppearanceSettingsActivity, next)
            refreshSettings()
        }
    }

    companion object {
        private const val ITEM_LAYOUT_MODE = "layout_mode"
        private const val ITEM_SPLASH_COLOR_SCHEME = "splash_color_scheme"
        private const val ITEM_FROSTED_GLASS = "header_frosted_glass"
        private const val ITEM_BOTTOM_NAV_FROSTED_GLASS = "bottom_nav_frosted_glass"
        private const val ITEM_EDGE_FEATHER = "header_edge_feather"
        private const val ITEM_FEATHER_HEIGHT = "header_feather_height"
        fun start(context: Context) {
            context.startActivity(Intent(context, AppearanceSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
