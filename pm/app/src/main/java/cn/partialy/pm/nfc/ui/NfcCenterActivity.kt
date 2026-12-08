package cn.partialy.pm.nfc.ui

import android.content.Intent
import android.nfc.NfcAdapter
import android.os.Bundle
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.nfc.protocol.NfcActionProtocol
import android.provider.Settings
import cn.partialy.pm.activity.SubSettingsActivity
import cn.partialy.pm.nfc.protocol.NfcAction
import cn.partialy.pm.R
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class NfcCenterActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence = "NFC 音乐贴纸"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openPendingWrite(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openPendingWrite(intent)
    }

    private fun openPendingWrite(intent: Intent) {
        val raw = intent.getStringExtra(NfcUiLauncher.EXTRA_TARGET_URI) ?: return
        val title = intent.getStringExtra(NfcUiLauncher.EXTRA_TARGET_TITLE).orEmpty()
        val subtitle = intent.getStringExtra(NfcUiLauncher.EXTRA_TARGET_SUBTITLE).orEmpty()
        // Consume once; recreating the center must not reopen the writer.
        intent.removeExtra(NfcUiLauncher.EXTRA_TARGET_URI)
        intent.removeExtra(NfcUiLauncher.EXTRA_TARGET_TITLE)
        intent.removeExtra(NfcUiLauncher.EXTRA_TARGET_SUBTITLE)
        NfcActionProtocol.parse(raw)?.let { NfcUiLauncher.openWriter(this, it, title, subtitle) }
    }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val adapter = NfcAdapter.getDefaultAdapter(this)
        return listOf(
            SubSettingsSection(id = "nfc_status", title = "设备状态", tone = SettingsTone.SKY, items = listOf(
                SubSettingsItem.Navigation(id = "hardware", title = "NFC 状态",
                    value = if (adapter == null) "设备不支持" else if (adapter.isEnabled) "已开启" else "未开启",
                    summary = "碰一碰，即刻听。建议在亮屏解锁状态下使用。", iconRes = R.drawable.ic_nfc_24, iconTone = SettingsTone.SKY),
            )),
            SubSettingsSection(id = "nfc_actions", title = "音乐贴纸", tone = SettingsTone.VIOLET, items = listOf(
                SubSettingsItem.Navigation(id = "song", title = "播放单曲", summary = "在搜索结果的更多菜单中选择写入 NFC", iconRes = R.drawable.ic_play_24, iconTone = SettingsTone.SKY),
                SubSettingsItem.Navigation(id = "playlist", title = "播放歌单", summary = "在歌单的更多菜单中选择写入 NFC", iconRes = R.drawable.ic_playlist_24, iconTone = SettingsTone.VIOLET),
                SubSettingsItem.Navigation(id = "favorites", title = "播放收藏", summary = "播放碰触手机的最新收藏", iconRes = R.drawable.ic_library_24, iconTone = SettingsTone.ROSE),
                SubSettingsItem.Navigation(id = "read", title = "读取标签", summary = "查看绑定内容，不触发播放", iconRes = R.drawable.ic_nfc_24, iconTone = SettingsTone.EMERALD),
            )),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            "hardware" -> if (NfcAdapter.getDefaultAdapter(this) != null) startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
            "song" -> SearchActivity.start(this)
            "playlist" -> SearchActivity.start(this, preferPlaylist = true)
            "favorites" -> NfcUiLauncher.openWriter(this, NfcAction.PlayFavorites, "我的收藏", "播放本机最新收藏")
            "read" -> NfcUiLauncher.read(this)
        }
    }
}
