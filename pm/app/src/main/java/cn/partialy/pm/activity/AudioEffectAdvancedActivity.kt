package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import cn.partialy.pm.R
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class AudioEffectAdvancedActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_advanced_tuning) }
    override fun createSettingsSections() = listOf(SubSettingsSection("dsp_advanced",
        items = DspControlPage.advanced.map { SubSettingsItem.Navigation(it.name, it.label) }))
    override fun onSettingsItemClick(item: SubSettingsItem) {
        DspControlPage.advanced.firstOrNull { it.name == item.id }?.let { AudioEffectModuleActivity.start(this, it) }
    }
    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, AudioEffectAdvancedActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
