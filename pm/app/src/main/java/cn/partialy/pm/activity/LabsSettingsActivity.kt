package cn.partialy.pm.activity

import android.content.Intent
import cn.partialy.pm.R
import cn.partialy.pm.nfc.ui.NfcCenterActivity
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LabsSettingsActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence get() = getString(R.string.settings_labs_title)

    override fun createSettingsSections() = listOf(
        SubSettingsSection("labs", items = buildList {
            if (cn.partialy.pm.network.config.MusicSourceRuntime.isModuleEnabled("custom_source")) {
                add(
                    SubSettingsItem.Navigation("custom_source", getString(R.string.custom_source_title),
                        summary = getString(R.string.custom_source_entry_summary),
                        iconRes = R.drawable.ic_link_24, iconTone = SettingsTone.EMERALD),
                )
            }
            add(
                SubSettingsItem.Navigation("audio_analysis", getString(R.string.audio_analysis_title),
                    summary = getString(R.string.audio_analysis_entry_summary),
                    iconRes = R.drawable.ic_equalizer_24, iconTone = SettingsTone.SKY),
            )
            add(
                SubSettingsItem.Navigation("nfc", getString(R.string.audio_analysis_nfc_title),
                    summary = getString(R.string.audio_analysis_nfc_summary),
                    iconRes = R.drawable.ic_nfc_24, iconTone = SettingsTone.VIOLET),
            )
        })
    )

    override fun onSettingsItemClick(item: SubSettingsItem) {
        if (item.id == "custom_source" && !cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(this, "custom_source")) {
            return
        }
        val target = when (item.id) {
            "custom_source" -> CustomSourceActivity::class.java
            "audio_analysis" -> AudioAnalysisActivity::class.java
            "nfc" -> NfcCenterActivity::class.java
            else -> return
        }
        AppActivityTransitions.startConfiguredPage(this, Intent(this, target))
    }

    companion object {
        fun start(context: android.content.Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, LabsSettingsActivity::class.java),
            )
        }
    }
}
