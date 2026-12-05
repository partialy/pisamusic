package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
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
        return listOf(
            SubSettingsSection(
                id = "appearance",
                items = listOf(
                    SubSettingsItem.Option(
                        id = ITEM_LAYOUT_MODE,
                        title = getString(R.string.settings_appearance_layout_mode_title),
                        value = layoutModeLabel(layoutMode),
                        summary = getString(R.string.settings_appearance_layout_mode_summary),
                    ),
                    SubSettingsItem.Switch(
                        id = ITEM_FROSTED_GLASS,
                        title = getString(R.string.settings_appearance_frosted_glass_title),
                        checked = SettingsPrefs.isHeaderFrostedGlassEnabled(this),
                        summary = getString(R.string.settings_appearance_frosted_glass_summary),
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
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        if (item.id == ITEM_LAYOUT_MODE) {
            showLayoutModePicker()
        }
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            ITEM_FROSTED_GLASS -> {
                SettingsPrefs.setHeaderFrostedGlassEnabled(this, checked)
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
        private const val ITEM_FROSTED_GLASS = "header_frosted_glass"
        private const val ITEM_EDGE_FEATHER = "header_edge_feather"
        private const val ITEM_FEATHER_HEIGHT = "header_feather_height"

        fun start(context: Context) {
            context.startActivity(Intent(context, AppearanceSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
