package cn.partialy.pm.activity

import android.content.Intent
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.LyricSettingsSheet
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection

class LyricSettingsActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence get() = getString(R.string.settings_lyrics_center)
    override fun createSettingsSections() = listOf(SubSettingsSection("lyrics", items = listOf(
        SubSettingsItem.Navigation("style", "歌词样式"),
        SubSettingsItem.Navigation("status_bar", getString(R.string.settings_status_bar_lyric_title)),
        SubSettingsItem.Navigation("bluetooth", getString(R.string.settings_bluetooth_lyrics)),
        SubSettingsItem.Navigation("colors", "歌词颜色预设"),
    )))
    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            "style" -> LyricSettingsSheet.show(this) {}
            "status_bar" -> StatusBarLyricSettingsActivity.start(this)
            "bluetooth" -> startActivity(Intent(this, BluetoothLyricSettingsActivity::class.java))
            "colors" -> LyricColorPresetsActivity.start(this)
        }
    }
}
