package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.ColorPickerBottomSheet
import cn.partialy.pm.ui.dialog.MiniPlayerWaterSettingsBottomSheet
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.ui.widget.MiniPlayerBackdropMode
import cn.partialy.pm.ui.widget.MiniPlayerWaterTintMode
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
        val miniConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this)
        val isWaterMode = miniConfig.backdropMode.isWaterEnabled
        val fpsLabel = if (miniConfig.targetFps <= 0) {
            getString(R.string.mini_player_water_fps_unlimited_label)
        } else {
            getString(R.string.mini_player_water_fps_value, miniConfig.targetFps)
        }

        return listOf(
            SubSettingsSection(
                id = "appearance",
                title = getString(R.string.settings_appearance_section_general),
                items = listOf(
                    SubSettingsItem.Option(
                        id = ITEM_LAYOUT_MODE,
                        title = getString(R.string.settings_appearance_layout_mode_title),
                        value = layoutModeLabel(layoutMode),
                        summary = getString(R.string.settings_appearance_layout_mode_summary),
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_SPLASH_COLOR_SCHEME,
                        title = getString(R.string.settings_appearance_splash_color_scheme_title),
                        value = splashColorSchemeLabel(splashColorScheme),
                        summary = getString(
                            if (refreshedLayout) {
                                R.string.settings_appearance_splash_color_scheme_summary
                            } else {
                                R.string.settings_appearance_splash_color_scheme_classic_disabled_summary
                            },
                        ),
                        enabled = refreshedLayout,
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_FROSTED_GLASS,
                        title = getString(R.string.settings_appearance_frosted_glass_title),
                        checked = SettingsPrefs.isHeaderFrostedGlassEnabled(this),
                        summary = getString(R.string.settings_appearance_frosted_glass_summary),
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_BOTTOM_NAV_FROSTED_GLASS,
                        title = getString(R.string.settings_appearance_bottom_nav_frosted_glass_title),
                        checked = SettingsPrefs.isBottomNavFrostedGlassEnabled(this),
                        summary = getString(R.string.settings_appearance_bottom_nav_frosted_glass_summary),
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_EDGE_FEATHER,
                        title = getString(R.string.settings_appearance_edge_feather_title),
                        checked = edgeFeatherEnabled,
                        summary = getString(R.string.settings_appearance_edge_feather_summary),
                    ),
                    SubSettingsItem.Stepper(
                        id = ITEM_FEATHER_HEIGHT,
                        title = getString(R.string.settings_appearance_feather_height_title),
                        value = SettingsPrefs.getHeaderFeatherHeightDp(this),
                        range = SettingsPrefs.HEADER_FEATHER_DP_RANGE,
                        inputContentDescription = getString(R.string.settings_appearance_feather_height_input_description),
                        summary = getString(R.string.settings_appearance_feather_height_summary),
                        enabled = edgeFeatherEnabled,
                    ),
                ),
            ),
            SubSettingsSection(
                id = "mini_player",
                title = getString(R.string.settings_appearance_section_mini_player),
                items = listOf(
                    SubSettingsItem.Option(
                        id = ITEM_MINI_PLAYER_BACKDROP,
                        title = getString(R.string.settings_appearance_mini_player_backdrop_title),
                        value = backdropModeLabel(miniConfig.backdropMode),
                        summary = backdropModeSummary(miniConfig.backdropMode),
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_MINI_PLAYER_WATER_TINT,
                        title = getString(R.string.settings_appearance_mini_player_tint_title),
                        value = if (isWaterMode) waterTintLabel(miniConfig.tintMode) else null,
                        summary = if (isWaterMode) {
                            waterTintSummary(miniConfig.tintMode)
                        } else {
                            getString(R.string.settings_appearance_mini_player_tint_disabled_summary)
                        },
                        enabled = isWaterMode,
                    ),
                    SubSettingsItem.Navigation(
                        id = ITEM_MINI_PLAYER_WATER_ADVANCED,
                        title = getString(R.string.settings_appearance_mini_player_water_advanced_title),
                        value = if (isWaterMode) fpsLabel else null,
                        summary = if (isWaterMode) {
                            getString(
                                R.string.settings_appearance_mini_player_water_advanced_summary,
                                miniConfig.bubbleCount,
                                fpsLabel,
                            )
                        } else {
                            getString(R.string.settings_appearance_mini_player_tint_disabled_summary)
                        },
                        enabled = isWaterMode,
                    ),
                ),
            ),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            ITEM_LAYOUT_MODE -> showLayoutModePicker()
            ITEM_SPLASH_COLOR_SCHEME -> showSplashColorSchemePicker()
            ITEM_MINI_PLAYER_BACKDROP -> showMiniPlayerBackdropPicker()
            ITEM_MINI_PLAYER_WATER_TINT -> showMiniPlayerTintPicker()
            ITEM_MINI_PLAYER_WATER_ADVANCED -> {
                MiniPlayerWaterSettingsBottomSheet.show(
                    activity = this,
                    currentSong = musicController.currentSong.value,
                    onSaved = ::refreshSettings,
                )
            }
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

    private fun backdropModeLabel(mode: MiniPlayerBackdropMode): String = when (mode) {
        MiniPlayerBackdropMode.CLASSIC -> getString(R.string.settings_appearance_mini_player_backdrop_classic)
        MiniPlayerBackdropMode.GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_glass)
        MiniPlayerBackdropMode.WATER_GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_water_glass)
        MiniPlayerBackdropMode.WATER_SOLID -> getString(R.string.settings_appearance_mini_player_backdrop_water_solid)
    }

    private fun backdropModeSummary(mode: MiniPlayerBackdropMode): String = when (mode) {
        MiniPlayerBackdropMode.CLASSIC -> getString(R.string.settings_appearance_mini_player_backdrop_classic_summary)
        MiniPlayerBackdropMode.GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_glass_summary)
        MiniPlayerBackdropMode.WATER_GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_water_glass_summary)
        MiniPlayerBackdropMode.WATER_SOLID -> getString(R.string.settings_appearance_mini_player_backdrop_water_solid_summary)
    }

    private fun waterTintLabel(tint: MiniPlayerWaterTintMode): String = when (tint) {
        MiniPlayerWaterTintMode.ICE_BLUE -> getString(R.string.settings_appearance_mini_player_tint_ice_blue)
        MiniPlayerWaterTintMode.MINT_SODA -> getString(R.string.settings_appearance_mini_player_tint_mint_soda)
        MiniPlayerWaterTintMode.PEACH_FIZZ -> getString(R.string.settings_appearance_mini_player_tint_peach_fizz)
        MiniPlayerWaterTintMode.FOLLOW_COVER -> getString(R.string.settings_appearance_mini_player_tint_follow_cover)
        MiniPlayerWaterTintMode.CUSTOM -> getString(R.string.settings_appearance_mini_player_tint_custom)
    }

    private fun waterTintSummary(tint: MiniPlayerWaterTintMode): String = when (tint) {
        MiniPlayerWaterTintMode.ICE_BLUE -> getString(R.string.settings_appearance_mini_player_tint_ice_blue_summary)
        MiniPlayerWaterTintMode.MINT_SODA -> getString(R.string.settings_appearance_mini_player_tint_mint_soda_summary)
        MiniPlayerWaterTintMode.PEACH_FIZZ -> getString(R.string.settings_appearance_mini_player_tint_peach_fizz_summary)
        MiniPlayerWaterTintMode.FOLLOW_COVER -> getString(R.string.settings_appearance_mini_player_tint_follow_cover_summary)
        MiniPlayerWaterTintMode.CUSTOM -> getString(R.string.settings_appearance_mini_player_tint_custom_summary)
    }

    private fun showMiniPlayerBackdropPicker() {
        lifecycleScope.launch {
            val currentConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this@AppearanceSettingsActivity)
            val options = listOf(
                SettingsOption(
                    id = MiniPlayerBackdropMode.WATER_GLASS.key,
                    label = backdropModeLabel(MiniPlayerBackdropMode.WATER_GLASS),
                    summary = backdropModeSummary(MiniPlayerBackdropMode.WATER_GLASS),
                    badge = getString(R.string.settings_option_badge_default),
                ),
                SettingsOption(
                    id = MiniPlayerBackdropMode.WATER_SOLID.key,
                    label = backdropModeLabel(MiniPlayerBackdropMode.WATER_SOLID),
                    summary = backdropModeSummary(MiniPlayerBackdropMode.WATER_SOLID),
                ),
                SettingsOption(
                    id = MiniPlayerBackdropMode.GLASS.key,
                    label = backdropModeLabel(MiniPlayerBackdropMode.GLASS),
                    summary = backdropModeSummary(MiniPlayerBackdropMode.GLASS),
                ),
                SettingsOption(
                    id = MiniPlayerBackdropMode.CLASSIC.key,
                    label = backdropModeLabel(MiniPlayerBackdropMode.CLASSIC),
                    summary = backdropModeSummary(MiniPlayerBackdropMode.CLASSIC),
                ),
            )
            val selectedIndex = options.indexOfFirst { it.id == currentConfig.backdropMode.key }.coerceAtLeast(0)
            val picked = showSettingsOptionPicker(
                context = this@AppearanceSettingsActivity,
                title = getString(R.string.settings_appearance_mini_player_backdrop_title),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val nextMode = MiniPlayerBackdropMode.fromKey(picked.id) ?: return@launch
            SettingsPrefs.setMiniPlayerAppearanceConfig(
                this@AppearanceSettingsActivity,
                currentConfig.copy(backdropMode = nextMode),
            )
            refreshSettings()
        }
    }

    private fun showMiniPlayerTintPicker() {
        lifecycleScope.launch {
            val currentConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this@AppearanceSettingsActivity)
            val options = listOf(
                SettingsOption(
                    id = MiniPlayerWaterTintMode.ICE_BLUE.key,
                    label = waterTintLabel(MiniPlayerWaterTintMode.ICE_BLUE),
                    summary = waterTintSummary(MiniPlayerWaterTintMode.ICE_BLUE),
                    badge = getString(R.string.settings_option_badge_default),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.MINT_SODA.key,
                    label = waterTintLabel(MiniPlayerWaterTintMode.MINT_SODA),
                    summary = waterTintSummary(MiniPlayerWaterTintMode.MINT_SODA),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.PEACH_FIZZ.key,
                    label = waterTintLabel(MiniPlayerWaterTintMode.PEACH_FIZZ),
                    summary = waterTintSummary(MiniPlayerWaterTintMode.PEACH_FIZZ),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.FOLLOW_COVER.key,
                    label = waterTintLabel(MiniPlayerWaterTintMode.FOLLOW_COVER),
                    summary = waterTintSummary(MiniPlayerWaterTintMode.FOLLOW_COVER),
                ),
                SettingsOption(
                    id = MiniPlayerWaterTintMode.CUSTOM.key,
                    label = waterTintLabel(MiniPlayerWaterTintMode.CUSTOM),
                    summary = waterTintSummary(MiniPlayerWaterTintMode.CUSTOM),
                ),
            )
            val selectedIndex = options.indexOfFirst { it.id == currentConfig.tintMode.key }.coerceAtLeast(0)
            val picked = showSettingsOptionPicker(
                context = this@AppearanceSettingsActivity,
                title = getString(R.string.settings_appearance_mini_player_tint_title),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val nextTint = MiniPlayerWaterTintMode.fromKey(picked.id) ?: return@launch
            if (nextTint == MiniPlayerWaterTintMode.CUSTOM) {
                SettingsPrefs.setMiniPlayerAppearanceConfig(
                    this@AppearanceSettingsActivity,
                    currentConfig.copy(tintMode = MiniPlayerWaterTintMode.CUSTOM),
                )
                refreshSettings()
                ColorPickerBottomSheet.show(
                    activity = this@AppearanceSettingsActivity,
                    initialColor = currentConfig.customPrimaryColor,
                    allowAlpha = false,
                    title = getString(R.string.mini_player_water_custom_pick_primary_title),
                ) { pickedColor ->
                    val latest = SettingsPrefs.getMiniPlayerAppearanceConfig(this@AppearanceSettingsActivity)
                    SettingsPrefs.setMiniPlayerAppearanceConfig(
                        this@AppearanceSettingsActivity,
                        latest.copy(
                            tintMode = MiniPlayerWaterTintMode.CUSTOM,
                            customPrimaryColor = pickedColor,
                        ),
                    )
                    refreshSettings()
                }
            } else {
                SettingsPrefs.setMiniPlayerAppearanceConfig(
                    this@AppearanceSettingsActivity,
                    currentConfig.copy(tintMode = nextTint),
                )
                refreshSettings()
            }
        }
    }

    private fun showSplashColorSchemePicker() {
        lifecycleScope.launch {
            val current = SettingsPrefs.getSplashColorScheme(this@AppearanceSettingsActivity)
            val options = listOf(
                SettingsOption(
                    id = "sky",
                    label = getString(R.string.settings_appearance_splash_scheme_sky),
                    summary = getString(R.string.settings_appearance_splash_scheme_sky_summary),
                    badge = getString(R.string.settings_option_badge_default),
                ),
                SettingsOption(
                    id = "violet",
                    label = getString(R.string.settings_appearance_splash_scheme_violet),
                    summary = getString(R.string.settings_appearance_splash_scheme_violet_summary),
                ),
                SettingsOption(
                    id = "emerald",
                    label = getString(R.string.settings_appearance_splash_scheme_emerald),
                    summary = getString(R.string.settings_appearance_splash_scheme_emerald_summary),
                ),
                SettingsOption(
                    id = "rose",
                    label = getString(R.string.settings_appearance_splash_scheme_rose),
                    summary = getString(R.string.settings_appearance_splash_scheme_rose_summary),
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
        private const val ITEM_MINI_PLAYER_BACKDROP = "mini_player_backdrop"
        private const val ITEM_MINI_PLAYER_WATER_TINT = "mini_player_water_tint"
        private const val ITEM_MINI_PLAYER_WATER_ADVANCED = "mini_player_water_advanced"

        fun start(context: Context) {
            context.startActivity(Intent(context, AppearanceSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
