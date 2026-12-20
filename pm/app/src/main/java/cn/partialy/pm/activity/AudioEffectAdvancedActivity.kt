package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import cn.partialy.pm.R
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class AudioEffectAdvancedActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_advanced_tuning) }

    override fun createSettingsSections() = listOf(
        SubSettingsSection(
            id = "dsp_advanced",
            title = if (isRefreshedLayout) getString(R.string.settings_advanced_tuning) else null,
            tone = SettingsTone.VIOLET,
            items = DspControlPage.advanced.map { page ->
                SubSettingsItem.Navigation(
                    id = page.name,
                    title = page.label,
                    iconRes = iconFor(page),
                    iconTone = toneFor(page),
                )
            },
        ),
    )

    override fun onSettingsItemClick(item: SubSettingsItem) {
        DspControlPage.advanced.firstOrNull { it.name == item.id }?.let { AudioEffectModuleActivity.start(this, it) }
    }

    private fun iconFor(page: DspControlPage): Int = when (page) {
        DspControlPage.PEQ -> R.drawable.ic_settings_diagnostics_v2
        DspControlPage.TONE -> R.drawable.ic_audio_quality_24
        DspControlPage.SPATIAL -> R.drawable.ic_scan_radio_24
        DspControlPage.REVERB -> R.drawable.ic_nav_home_24
        DspControlPage.OUTPUT -> R.drawable.ic_permission_24
        else -> R.drawable.ic_equalizer_24
    }

    private fun toneFor(page: DspControlPage): SettingsTone = when (page) {
        DspControlPage.PEQ -> SettingsTone.VIOLET
        DspControlPage.TONE -> SettingsTone.ROSE
        DspControlPage.SPATIAL -> SettingsTone.SKY
        DspControlPage.REVERB -> SettingsTone.AMBER
        DspControlPage.OUTPUT -> SettingsTone.EMERALD
        else -> SettingsTone.SKY
    }

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, AudioEffectAdvancedActivity::class.java),
            )
        }
    }
}
