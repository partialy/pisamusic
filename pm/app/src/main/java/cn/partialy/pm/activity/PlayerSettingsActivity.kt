package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.background.DynamicBackgroundSettingsSheet
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import cn.partialy.pm.ui.dialog.ColorPickerBottomSheet
import cn.partialy.pm.ui.dialog.MiniPlayerWaterSettingsBottomSheet
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.settings.MiniPlayerSettingsPreviewController
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.ui.widget.MiniPlayerBackdropMode
import cn.partialy.pm.ui.widget.MiniPlayerWaterPalette
import cn.partialy.pm.ui.widget.MiniPlayerWaterTintMode
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class PlayerSettingsActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_player_title) }
    private var miniPreviewController: MiniPlayerSettingsPreviewController? = null

    override fun createRefreshedHeaderView(parent: ViewGroup): View =
        MiniPlayerSettingsPreviewController(this, parent).also { miniPreviewController = it }.root

    override fun bindRefreshedHeaderView(view: View) {
        val miniConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this)
        miniPreviewController?.bind(
            config = miniConfig,
            currentSong = musicController.currentSong.value,
            modeLabel = backdropModeLabel(miniConfig.backdropMode),
        )
    }

    override fun onRefreshedHeaderDetached(view: View) {
        miniPreviewController?.release()
        miniPreviewController = null
    }

    override fun onStart() {
        super.onStart()
        miniPreviewController?.setActive(true)
    }

    override fun onStop() {
        miniPreviewController?.setActive(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        val target = intent.getIntExtra(EXTRA_SHEET_TARGET, 0)
        if (target == 0) return
        intent.removeExtra(EXTRA_SHEET_TARGET)
        val item = intent.getStringExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_ITEM)
        when (item) {
            ITEM_DYNAMIC_BACKGROUND_SETTINGS -> if (SettingsPrefs.isDynamicLyricBackgroundEnabled(this)) {
                DynamicBackgroundSettingsSheet.show(this, musicController.currentSong.value, ::refreshSettings, target)
            }
            ITEM_MINI_PLAYER_WATER_ADVANCED -> if (SettingsPrefs.getMiniPlayerAppearanceConfig(this).backdropMode.isWaterEnabled) {
                MiniPlayerWaterSettingsBottomSheet.show(this, musicController.currentSong.value, ::refreshSettings, target)
            }
        }
    }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val interfaceStyle = SettingsPrefs.getPlayerInterfaceStyle(this)
        val isAppleMusic = interfaceStyle == SettingsPrefs.PlayerInterfaceStyle.AppleMusic
        val resolvedTheme = ThemeConfigRepository.resolvePlan(this)
        val linkageSummary = when {
            isAppleMusic -> getString(R.string.settings_player_cover_linkage_apple_music_disabled)
            resolvedTheme.supportsCoverLinkage -> getString(R.string.settings_player_cover_linkage_summary)
            else -> getString(R.string.settings_player_cover_linkage_vinyl_paused)
        }
        val miniConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this)
        val isWaterMode = miniConfig.backdropMode.isWaterEnabled
        val fpsLabel = if (miniConfig.targetFps <= 0) {
            getString(R.string.mini_player_water_fps_unlimited_label)
        } else {
            getString(R.string.mini_player_water_fps_value, miniConfig.targetFps)
        }
        val waterTintSwatch = MiniPlayerWaterPalette.resolveStatic(miniConfig).primary

        return listOf(
            SubSettingsSection(
                id = "full_player",
                title = getString(R.string.settings_full_player),
                tone = SettingsTone.VIOLET,
                items = buildList {
                    add(
                        SubSettingsItem.Option(
                            id = ITEM_PLAYER_INTERFACE_STYLE,
                            title = getString(R.string.settings_player_interface_style_title),
                            value = interfaceStyleLabel(interfaceStyle),
                            summary = interfaceStyleSummary(interfaceStyle),
                            iconRes = R.drawable.ic_settings_player_v2,
                            iconTone = SettingsTone.VIOLET,
                            accentValue = true,
                        ),
                    )
                    if (isAppleMusic) {
                        add(
                            SubSettingsItem.Switch(
                                id = ITEM_APPLE_SIDE_TRANSPORT_BUTTONS,
                                title = getString(R.string.settings_player_apple_side_buttons_title),
                                summary = getString(R.string.settings_player_apple_side_buttons_summary),
                                checked = !SettingsPrefs.isAppleMusicSideTransportButtonsEnabled(this@PlayerSettingsActivity),
                                iconRes = R.drawable.ic_play_24,
                                iconTone = SettingsTone.SKY,
                            ),
                        )
                    }
                    add(
                        SubSettingsItem.Navigation(
                            id = ITEM_PLAYER_APPEARANCE,
                            title = if (isAppleMusic) {
                                getString(R.string.player_apple_music_flow_bg_action)
                            } else {
                                getString(R.string.settings_player_appearance_title)
                            },
                            value = if (isAppleMusic) {
                                getString(R.string.settings_player_apple_music_bg_locked_value)
                            } else {
                                resolvedTheme.displayName
                            },
                            summary = if (isAppleMusic) {
                                getString(R.string.settings_player_apple_music_bg_locked_summary)
                            } else {
                                null
                            },
                            iconRes = R.drawable.ic_sider_theme_24,
                            iconTone = SettingsTone.VIOLET,
                            accentValue = true,
                        ),
                    )
                    add(
                        SubSettingsItem.Switch(
                            id = ITEM_PLAYER_COVER_LINKAGE,
                            title = getString(R.string.settings_player_cover_linkage),
                            checked = !isAppleMusic && SettingsPrefs.isPlayerCoverLinkageEnabled(this@PlayerSettingsActivity),
                            summary = linkageSummary,
                            enabled = !isAppleMusic,
                            iconRes = R.drawable.ic_settings_player_v2,
                            iconTone = SettingsTone.ROSE,
                        ),
                    )
                },
            ),
            SubSettingsSection(
                id = "mini_player",
                title = getString(R.string.settings_appearance_section_mini_player),
                tone = SettingsTone.SKY,
                items = listOf(
                    SubSettingsItem.Option(
                        id = ITEM_MINI_PLAYER_BACKDROP,
                        title = getString(R.string.settings_appearance_mini_player_backdrop_title),
                        value = backdropModeLabel(miniConfig.backdropMode),
                        iconRes = R.drawable.ic_settings_player_v2,
                        iconTone = SettingsTone.SKY,
                        accentValue = true,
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
                        iconRes = R.drawable.ic_sider_theme_auto_24,
                        iconTone = SettingsTone.EMERALD,
                        valueSwatchColor = if (isWaterMode) waterTintSwatch else null,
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
                        iconRes = R.drawable.ic_equalizer_24,
                        iconTone = SettingsTone.AMBER,
                    ),
                ).filter { isWaterMode || it.id == ITEM_MINI_PLAYER_BACKDROP },
            ),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            ITEM_PLAYER_INTERFACE_STYLE -> showPlayerInterfaceStylePicker()
            ITEM_PLAYER_APPEARANCE -> {
                if (SettingsPrefs.isAppleMusicPlayerEnabled(this)) {
                    DynamicBackgroundSettingsSheet.show(
                        activity = this,
                        song = musicController.currentSong.value,
                        onSaved = ::refreshSettings,
                    )
                } else {
                    PlayerThemeActivity.start(this)
                }
            }
            ITEM_DYNAMIC_BACKGROUND_SETTINGS -> DynamicBackgroundSettingsSheet.show(
                activity = this,
                song = musicController.currentSong.value,
                onSaved = ::refreshSettings,
            )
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
            ITEM_APPLE_SIDE_TRANSPORT_BUTTONS -> {
                SettingsPrefs.setAppleMusicSideTransportButtonsEnabled(this, !checked)
                refreshSettings()
            }
            ITEM_PLAYER_COVER_LINKAGE -> {
                SettingsPrefs.setPlayerCoverLinkageEnabled(this, checked)
                refreshSettings()
            }
        }
    }

    private fun backdropModeLabel(mode: MiniPlayerBackdropMode): String = when (mode) {
        MiniPlayerBackdropMode.CLASSIC -> getString(R.string.settings_appearance_mini_player_backdrop_classic)
        MiniPlayerBackdropMode.GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_glass)
        MiniPlayerBackdropMode.LIQUID_GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_liquid_glass)
        MiniPlayerBackdropMode.WATER_GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_water_glass)
        MiniPlayerBackdropMode.WATER_SOLID -> getString(R.string.settings_appearance_mini_player_backdrop_water_solid)
    }

    private fun backdropModeSummary(mode: MiniPlayerBackdropMode): String = when (mode) {
        MiniPlayerBackdropMode.CLASSIC -> getString(R.string.settings_appearance_mini_player_backdrop_classic_summary)
        MiniPlayerBackdropMode.GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_glass_summary)
        MiniPlayerBackdropMode.LIQUID_GLASS -> getString(R.string.settings_appearance_mini_player_backdrop_liquid_glass_summary)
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

    private fun waterTintSummary(tint: MiniPlayerWaterTintMode): String? =
        if (tint == MiniPlayerWaterTintMode.CUSTOM) getString(R.string.settings_appearance_mini_player_tint_custom_summary) else null

    private fun showMiniPlayerBackdropPicker() {
        lifecycleScope.launch {
            val currentConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this@PlayerSettingsActivity)
            val options = listOf(
                SettingsOption(
                    id = MiniPlayerBackdropMode.WATER_GLASS.key,
                    label = backdropModeLabel(MiniPlayerBackdropMode.WATER_GLASS),
                    summary = backdropModeSummary(MiniPlayerBackdropMode.WATER_GLASS),
                    badge = getString(R.string.settings_option_badge_default),
                ),
                SettingsOption(
                    id = MiniPlayerBackdropMode.LIQUID_GLASS.key,
                    label = backdropModeLabel(MiniPlayerBackdropMode.LIQUID_GLASS),
                    summary = backdropModeSummary(MiniPlayerBackdropMode.LIQUID_GLASS),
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
                context = this@PlayerSettingsActivity,
                title = getString(R.string.settings_appearance_mini_player_backdrop_title),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val nextMode = MiniPlayerBackdropMode.fromKey(picked.id) ?: return@launch
            SettingsPrefs.setMiniPlayerAppearanceConfig(
                this@PlayerSettingsActivity,
                currentConfig.copy(backdropMode = nextMode),
            )
            refreshSettings()
        }
    }

    private fun showMiniPlayerTintPicker() {
        lifecycleScope.launch {
            val currentConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this@PlayerSettingsActivity)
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
                context = this@PlayerSettingsActivity,
                title = getString(R.string.settings_appearance_mini_player_tint_title),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val nextTint = MiniPlayerWaterTintMode.fromKey(picked.id) ?: return@launch
            if (nextTint == MiniPlayerWaterTintMode.CUSTOM) {
                SettingsPrefs.setMiniPlayerAppearanceConfig(
                    this@PlayerSettingsActivity,
                    currentConfig.copy(tintMode = MiniPlayerWaterTintMode.CUSTOM),
                )
                refreshSettings()
                ColorPickerBottomSheet.show(
                    activity = this@PlayerSettingsActivity,
                    initialColor = currentConfig.customPrimaryColor,
                    allowAlpha = false,
                    title = getString(R.string.mini_player_water_custom_pick_primary_title),
                ) { pickedColor ->
                    val latest = SettingsPrefs.getMiniPlayerAppearanceConfig(this@PlayerSettingsActivity)
                    SettingsPrefs.setMiniPlayerAppearanceConfig(
                        this@PlayerSettingsActivity,
                        latest.copy(
                            tintMode = MiniPlayerWaterTintMode.CUSTOM,
                            customPrimaryColor = pickedColor,
                        ),
                    )
                    refreshSettings()
                }
            } else {
                SettingsPrefs.setMiniPlayerAppearanceConfig(
                    this@PlayerSettingsActivity,
                    currentConfig.copy(tintMode = nextTint),
                )
                refreshSettings()
            }
        }
    }

    private fun interfaceStyleLabel(style: SettingsPrefs.PlayerInterfaceStyle): String = when (style) {
        SettingsPrefs.PlayerInterfaceStyle.Classic -> getString(R.string.settings_player_interface_style_classic)
        SettingsPrefs.PlayerInterfaceStyle.AppleMusic -> getString(R.string.settings_player_interface_style_apple_music)
    }

    private fun interfaceStyleSummary(style: SettingsPrefs.PlayerInterfaceStyle): String = when (style) {
        SettingsPrefs.PlayerInterfaceStyle.Classic -> getString(R.string.settings_player_interface_style_classic_summary)
        SettingsPrefs.PlayerInterfaceStyle.AppleMusic -> getString(R.string.settings_player_interface_style_apple_music_summary)
    }

    private fun showPlayerInterfaceStylePicker() {
        lifecycleScope.launch {
            val current = SettingsPrefs.getPlayerInterfaceStyle(this@PlayerSettingsActivity)
            val options = listOf(
                SettingsOption(
                    id = SettingsPrefs.PlayerInterfaceStyle.Classic.key,
                    label = interfaceStyleLabel(SettingsPrefs.PlayerInterfaceStyle.Classic),
                    summary = interfaceStyleSummary(SettingsPrefs.PlayerInterfaceStyle.Classic),
                    badge = getString(R.string.settings_option_badge_default),
                ),
                SettingsOption(
                    id = SettingsPrefs.PlayerInterfaceStyle.AppleMusic.key,
                    label = interfaceStyleLabel(SettingsPrefs.PlayerInterfaceStyle.AppleMusic),
                    summary = interfaceStyleSummary(SettingsPrefs.PlayerInterfaceStyle.AppleMusic),
                ),
            )
            val selectedIndex = options.indexOfFirst { it.id == current.key }.coerceAtLeast(0)
            val picked = showSettingsOptionPicker(
                context = this@PlayerSettingsActivity,
                title = getString(R.string.settings_player_interface_style_title),
                options = options,
                selectedIndex = selectedIndex,
            ) ?: return@launch
            val next = SettingsPrefs.PlayerInterfaceStyle.fromKey(picked.id)
            SettingsPrefs.setPlayerInterfaceStyle(this@PlayerSettingsActivity, next)
            refreshSettings()
        }
    }

    companion object {
        const val EXTRA_SHEET_TARGET = "settings_sheet_target"
        private const val ITEM_MINI_PLAYER_BACKDROP = "mini_player_backdrop"
        private const val ITEM_MINI_PLAYER_WATER_TINT = "mini_player_water_tint"
        private const val ITEM_MINI_PLAYER_WATER_ADVANCED = "mini_player_water_advanced"

        private const val ITEM_PLAYER_INTERFACE_STYLE = "player_interface_style"
        private const val ITEM_APPLE_SIDE_TRANSPORT_BUTTONS = "apple_music_side_transport_buttons"
        private const val ITEM_PLAYER_APPEARANCE = "player_appearance"
        private const val ITEM_DYNAMIC_BACKGROUND_SETTINGS = "dynamic_background_settings"
        private const val ITEM_PLAYER_COVER_LINKAGE = "player_cover_linkage"
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, PlayerSettingsActivity::class.java),
            )
        }
    }
}
