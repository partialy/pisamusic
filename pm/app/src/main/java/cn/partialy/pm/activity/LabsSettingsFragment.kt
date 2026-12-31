package cn.partialy.pm.activity

import android.content.Intent
import cn.partialy.pm.R
import cn.partialy.pm.nfc.ui.NfcCenterFragment
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LabsSettingsFragment : SubSettingsFragment() {
    override val settingsPageTitle: CharSequence get() = getString(R.string.settings_labs_title)

    override fun createSettingsSections() = listOf(
        SubSettingsSection("labs", items = listOf(
            SubSettingsItem.Navigation("custom_source", getString(R.string.custom_source_title),
                summary = getString(R.string.custom_source_entry_summary),
                iconRes = R.drawable.ic_link_24, iconTone = SettingsTone.EMERALD),
            SubSettingsItem.Navigation("audio_analysis", getString(R.string.audio_analysis_title),
                summary = getString(R.string.audio_analysis_entry_summary),
                iconRes = R.drawable.ic_equalizer_24, iconTone = SettingsTone.SKY),
            SubSettingsItem.Navigation("nfc", getString(R.string.audio_analysis_nfc_title),
                summary = getString(R.string.audio_analysis_nfc_summary),
                iconRes = R.drawable.ic_nfc_24, iconTone = SettingsTone.VIOLET),
        ))
    )

    override fun onSettingsItemClick(item: SubSettingsItem) {
        val target = when (item.id) {
            "custom_source" -> CustomSourceFragment::class.java
            "audio_analysis" -> AudioAnalysisFragment::class.java
            "nfc" -> NfcCenterFragment::class.java
            else -> return
        }
        AppActivityTransitions.startConfiguredPage(settingsHost, SettingsActivity.pageIntent(settingsHost, target))
    }

    companion object {
        fun start(context: android.content.Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, LabsSettingsFragment::class.java),
            )
        }
    }
}
