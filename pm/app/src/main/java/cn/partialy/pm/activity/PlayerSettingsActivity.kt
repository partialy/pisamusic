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
        val resolvedTheme = ThemeConfigRepository.resolvePlan(this)
        val linkageSummary = if (resolvedTheme.supportsCoverLinkage) {
            getString(R.string.settings_player_cover_linkage_summary)
        } else {
            getString(R.string.settings_player_cover_linkage_vinyl_paused)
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
                items = listOf(
                    SubSettingsItem.Navigation(
                        id = ITEM_PLAYER_APPEARANCE,
                        title = getString(R.string.settings_player_appearance_title),
                        value = resolvedTheme.displayName,
                        summary = getString(R.string.settings_player_appearance_summary),
                        iconRes = R.drawable.ic_sider_theme_24,
                        iconTone = SettingsTone.VIOLET,
                        accentValue = true,
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_PLAYER_COVER_LINKAGE,
                        title = getString(R.string.settings_player_cover_linkage),
                        checked = SettingsPrefs.isPlayerCoverLinkageEnabled(this),
                        summary = linkageSummary,
                        iconRes = R.drawable.ic_settings_player_v2,
                        iconTone = SettingsTone.ROSE,
                    ),
                ),
            ),
            SubSettingsSection(
                id = "mini_player",
                title = getString(R.string.settings_appearance_section_mini_player),
                tone = SettingsTone.SKY,
                extraLabel = getString(R.string.settings_extra_mini_capsule),
                footnote = getString(R.string.settings_player_mini_footnote),
                items = listOf(
                    SubSettingsItem.Option(
                        id = ITEM_MINI_PLAYER_BACKDROP,
                        title = getString(R.string.settings_appearance_mini_player_backdrop_title),
                        value = backdropModeLabel(miniConfig.backdropMode),
                        summary = backdropModeSummary(miniConfig.backdropMode),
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
            ITEM_PLAYER_APPEARANCE -> PlayerThemeActivity.start(this)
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
            ITEM_PLAYER_COVER_LINKAGE -> {
                SettingsPrefs.setPlayerCoverLinkageEnabled(this, checked)
                refreshSettings()
            }
        }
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
            val currentConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(this@PlayerSettingsActivity)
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

    companion object {
        const val EXTRA_SHEET_TARGET = "settings_sheet_target"
        private const val ITEM_MINI_PLAYER_BACKDROP = "mini_player_backdrop"
        private const val ITEM_MINI_PLAYER_WATER_TINT = "mini_player_water_tint"
        private const val ITEM_MINI_PLAYER_WATER_ADVANCED = "mini_player_water_advanced"

        private const val ITEM_PLAYER_APPEARANCE = "player_appearance"
        private const val ITEM_DYNAMIC_BACKGROUND_SETTINGS = "dynamic_background_settings"
        private const val ITEM_PLAYER_COVER_LINKAGE = "player_cover_linkage"
        fun start(context: Context) {
            context.startActivity(Intent(context, PlayerSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
