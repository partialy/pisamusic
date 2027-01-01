package cn.partialy.pm.activity

import android.content.Intent
import cn.partialy.pm.R
import cn.partialy.pm.bluetoothlyric.BluetoothLyricPrefs
import cn.partialy.pm.lockscreen.LockScreenPrefs
import cn.partialy.pm.statusbarlyric.StatusBarLyricPrefs
import cn.partialy.pm.ui.player.LyricSettingsScope
import cn.partialy.pm.ui.player.LyricSettingsSheet
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfigRepository
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsMeta
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.utils.LyricDisplayPrefs
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class LyricSettingsFragment : SubSettingsFragment() {

    @Inject
    lateinit var bluetoothLyricPrefs: BluetoothLyricPrefs

    @Inject
    lateinit var lockScreenPrefs: LockScreenPrefs

    override val settingsPageTitle: CharSequence get() = getString(R.string.settings_lyrics_center)

    override fun createSettingsSections(): List<SubSettingsSection> {
        val activeScope = activeLyricScope()
        val effectConfig = LyricEffectConfigRepository.read(settingsHost, activeScope)
        val styleLabel = LyricStyleParamsMeta.styleLabel(settingsHost, effectConfig.styleId)
        val styleSummary = if (activeScope == LyricSettingsScope.APPLE_MUSIC) {
            "当前作用于类 Apple Music 播放页（与经典播放页独立保存）"
        } else {
            "逐字歌词特效、副歌词翻译、字号与对齐方式"
        }

        val normalPresets = LyricDisplayPrefs.getNormalColorRgbPresets(settingsHost)
        val currentPresets = LyricDisplayPrefs.getCurrentColorArgbPresets(settingsHost)
        val swatchColors = currentPresets.take(3)
        val colorSummaryValue = "常规 ${normalPresets.size} · 高亮 ${currentPresets.size}"

        val statusBarEnabled = StatusBarLyricPrefs.read(settingsHost).enabled
        val lockScreenEnabled = lockScreenPrefs.current().enabled
        val btConfig = bluetoothLyricPrefs.config.value
        val btDeviceCount = bluetoothLyricPrefs.devices.value.size
        val btValue = if (btConfig.enabled) {
            if (btDeviceCount > 0) "已开启 · $btDeviceCount 台" else "已开启"
        } else {
            "已关闭"
        }

        return listOf(
            SubSettingsSection(
                id = "lyrics_style",
                title = "歌词样式与配色",
                tone = SettingsTone.VIOLET,
                items = listOf(
                    SubSettingsItem.Navigation(
                        id = "style",
                        title = "歌词样式",
                        summary = styleSummary,
                        value = styleLabel,
                        accentValue = true,
                        iconRes = R.drawable.ic_lyric_setting,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Navigation(
                        id = "colors",
                        title = "歌词颜色预设",
                        summary = "管理常规行与高亮行的自定义色板预设",
                        value = colorSummaryValue,
                        valueSwatchColors = swatchColors,
                        iconRes = R.drawable.ic_sider_theme_24,
                        iconTone = SettingsTone.ROSE,
                    ),
                ),
            ),
            SubSettingsSection(
                id = "lyrics_external",
                title = "外部歌词显示",
                tone = SettingsTone.SKY,
                items = listOf(
                    SubSettingsItem.Navigation(
                        id = "status_bar",
                        title = getString(R.string.settings_status_bar_lyric_title),
                        summary = "在系统状态栏或悬浮条同步滚动单行歌词与样式动效",
                        value = if (statusBarEnabled) "已开启" else "已关闭",
                        accentValue = statusBarEnabled,
                        iconRes = R.drawable.ic_status_bar_lyric_24,
                        iconTone = SettingsTone.SKY,
                    ),
                    SubSettingsItem.Navigation(
                        id = "lock_screen",
                        title = getString(R.string.settings_lock_screen_lyric_title),
                        summary = getString(R.string.settings_lock_screen_lyric_summary),
                        value = if (lockScreenEnabled) "已开启" else "已关闭",
                        accentValue = lockScreenEnabled,
                        iconRes = R.drawable.ic_login_lock_24,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Navigation(
                        id = "bluetooth",
                        title = getString(R.string.settings_bluetooth_lyrics),
                        summary = "通过蓝牙媒体信息向车机、手表同步推送当前歌词",
                        value = btValue,
                        accentValue = btConfig.enabled,
                        iconRes = R.drawable.ic_bluetooth_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                ),
            ),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            "style" -> LyricSettingsSheet.show(settingsHost, scope = activeLyricScope()) { refreshSettings() }
            "status_bar" -> StatusBarLyricSettingsFragment.start(settingsHost)
            "lock_screen" -> LockScreenSettingsFragment.start(settingsHost)
            "bluetooth" -> BluetoothLyricSettingsFragment.start(settingsHost)
            "colors" -> LyricColorPresetsFragment.start(settingsHost)
        }
    }

    private fun activeLyricScope(): LyricSettingsScope =
        if (SettingsPrefs.isAppleMusicPlayerEnabled(settingsHost)) {
            LyricSettingsScope.APPLE_MUSIC
        } else {
            LyricSettingsScope.CLASSIC
        }

    companion object {
        fun start(context: android.content.Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, LyricSettingsFragment::class.java),
            )
        }
    }
}
