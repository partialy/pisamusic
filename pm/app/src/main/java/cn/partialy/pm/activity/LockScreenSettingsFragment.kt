package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.lockscreen.LockScreenActivity
import cn.partialy.pm.lockscreen.LockScreenClockWeight
import cn.partialy.pm.lockscreen.LockScreenController
import cn.partialy.pm.lockscreen.LockScreenDefaultView
import cn.partialy.pm.lockscreen.LockScreenPrefs
import cn.partialy.pm.lockscreen.LockScreenSwipeDirection
import cn.partialy.pm.lockscreen.LockScreenTabletClockAlign
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 锁屏歌词设置页：
 * - 继承 SubSettingsFragment，自动适配手机全屏、平板横屏右侧 430dp 抽屉与深浅色主题；
 * - 提供总开关、实时预览入口、时间/日期/农历自定义、锁屏内容精简、手势与一键解锁、系统权限跳转。
 */
@UnstableApi
@AndroidEntryPoint
class LockScreenSettingsFragment : SubSettingsFragment() {

    @Inject lateinit var lockScreenPrefs: LockScreenPrefs
    @Inject lateinit var lockScreenController: LockScreenController

    override val settingsPageTitle: CharSequence get() = getString(R.string.settings_lock_screen_lyric_title)

    override fun createPage(savedInstanceState: Bundle?) {
        super.createPage(savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            lockScreenPrefs.config.collect { refreshSettings() }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSettings()
    }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val c = lockScreenPrefs.current()
        val hasOverlay = lockScreenController.hasOverlayPermission()

        return listOf(
            SubSettingsSection(
                id = "lock_screen_status",
                title = getString(R.string.lock_screen_section_basic),
                tone = SettingsTone.SKY,
                items = listOf(
                    SubSettingsItem.Switch(
                        id = "enabled",
                        title = getString(R.string.lock_screen_enable_title),
                        summary = getString(R.string.lock_screen_enable_summary),
                        checked = c.enabled,
                        iconRes = R.drawable.ic_login_lock_24,
                        iconTone = SettingsTone.SKY,
                    ),
                    SubSettingsItem.Switch(
                        id = "keep_on_paused",
                        title = getString(R.string.lock_screen_keep_on_paused_title),
                        summary = getString(R.string.lock_screen_keep_on_paused_summary),
                        checked = c.keepOnPaused,
                        iconRes = R.drawable.ic_pause_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                    SubSettingsItem.Navigation(
                        id = "preview",
                        title = getString(R.string.lock_screen_preview_title),
                        summary = getString(R.string.lock_screen_preview_summary),
                        value = getString(R.string.lock_screen_preview_action),
                        accentValue = true,
                        iconRes = R.drawable.ic_im_eye_24,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Navigation(
                        id = "overlay_permission",
                        title = getString(R.string.lock_screen_overlay_permission_title),
                        summary = getString(R.string.lock_screen_overlay_permission_summary),
                        value = getString(if (hasOverlay) R.string.permission_granted else R.string.permission_not_granted),
                        accentValue = !hasOverlay,
                        valueTextColorRes = if (hasOverlay) R.color.settings_tone_emerald_fg else 0,
                        iconRes = R.drawable.ic_pip_overlay_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                    SubSettingsItem.Navigation(
                        id = "rom_permission",
                        title = getString(R.string.lock_screen_rom_permission_title),
                        summary = getString(R.string.lock_screen_rom_permission_summary),
                        value = getString(R.string.lock_screen_open_system_settings),
                        iconRes = R.drawable.ic_permission_24,
                        iconTone = SettingsTone.AMBER,
                    ),
                ),
            ),
            SubSettingsSection(
                id = "lock_screen_clock",
                title = getString(R.string.lock_screen_section_clock),
                tone = SettingsTone.VIOLET,
                items = listOf(
                    SubSettingsItem.Switch(
                        id = "show_time",
                        title = getString(R.string.lock_screen_show_time),
                        summary = getString(R.string.lock_screen_show_time_summary),
                        checked = c.showTime,
                        iconRes = R.drawable.ic_alarm_24,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Switch(
                        id = "show_seconds",
                        title = getString(R.string.lock_screen_show_seconds),
                        summary = getString(R.string.lock_screen_show_seconds_summary),
                        checked = c.showSeconds,
                        enabled = c.showTime,
                        iconRes = R.drawable.ic_alarm_24,
                        iconTone = SettingsTone.SKY,
                    ),
                    SubSettingsItem.Switch(
                        id = "use_24h",
                        title = getString(R.string.lock_screen_use_24h),
                        summary = getString(R.string.lock_screen_use_24h_summary),
                        checked = c.use24Hour,
                        enabled = c.showTime,
                        iconRes = R.drawable.ic_alarm_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                    SubSettingsItem.Switch(
                        id = "show_date",
                        title = getString(R.string.lock_screen_show_date),
                        summary = getString(R.string.lock_screen_show_date_summary),
                        checked = c.showDate,
                        iconRes = R.drawable.ic_detail_24,
                        iconTone = SettingsTone.AMBER,
                    ),
                    SubSettingsItem.Switch(
                        id = "show_lunar",
                        title = getString(R.string.lock_screen_show_lunar),
                        summary = getString(R.string.lock_screen_show_lunar_summary),
                        checked = c.showLunar,
                        iconRes = R.drawable.ic_detail_24,
                        iconTone = SettingsTone.ROSE,
                    ),
                    SubSettingsItem.Option(
                        id = "clock_weight",
                        title = getString(R.string.lock_screen_clock_weight),
                        value = c.clockWeight.label,
                        enabled = c.showTime,
                        accentValue = true,
                        iconRes = R.drawable.ic_lyric_setting,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Option(
                        id = "tablet_clock_align",
                        title = getString(R.string.lock_screen_tablet_clock_align),
                        summary = getString(R.string.lock_screen_tablet_clock_align_summary),
                        value = c.tabletClockAlign.label,
                        enabled = c.showTime || c.showDate || c.showLunar,
                        iconRes = R.drawable.ic_sider_theme_24,
                        iconTone = SettingsTone.SKY,
                    ),
                ),
            ),
            SubSettingsSection(
                id = "lock_screen_content",
                title = getString(R.string.lock_screen_section_content),
                tone = SettingsTone.EMERALD,
                items = listOf(
                    SubSettingsItem.Option(
                        id = "default_view",
                        title = getString(R.string.lock_screen_default_view),
                        summary = getString(R.string.lock_screen_default_view_summary),
                        value = c.defaultView.label,
                        accentValue = true,
                        iconRes = R.drawable.ic_sider_theme_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                    SubSettingsItem.Switch(
                        id = "show_compact_lyrics",
                        title = getString(R.string.lock_screen_show_compact_lyrics),
                        summary = getString(R.string.lock_screen_show_compact_lyrics_summary),
                        checked = c.showCompactLyrics,
                        iconRes = R.drawable.ic_status_bar_lyric_24,
                        iconTone = SettingsTone.SKY,
                    ),
                    SubSettingsItem.Switch(
                        id = "show_translation",
                        title = getString(R.string.lock_screen_show_translation),
                        summary = getString(R.string.lock_screen_show_translation_summary),
                        checked = c.showTranslation,
                        iconRes = R.drawable.ic_lyric_setting,
                        iconTone = SettingsTone.VIOLET,
                    ),
                    SubSettingsItem.Switch(
                        id = "show_progress",
                        title = getString(R.string.lock_screen_show_progress),
                        summary = getString(R.string.lock_screen_show_progress_summary),
                        checked = c.showProgress,
                        iconRes = R.drawable.ic_equalizer_24,
                        iconTone = SettingsTone.AMBER,
                    ),
                    SubSettingsItem.Switch(
                        id = "show_aux_buttons",
                        title = getString(R.string.lock_screen_show_aux_buttons),
                        summary = getString(R.string.lock_screen_show_aux_buttons_summary),
                        checked = c.showAuxButtons,
                        iconRes = R.drawable.ic_love_24,
                        iconTone = SettingsTone.ROSE,
                    ),
                ),
            ),
            SubSettingsSection(
                id = "lock_screen_unlock",
                title = getString(R.string.lock_screen_section_unlock),
                tone = SettingsTone.AMBER,
                items = listOf(
                    SubSettingsItem.Option(
                        id = "swipe_direction",
                        title = getString(R.string.lock_screen_swipe_direction),
                        summary = getString(R.string.lock_screen_swipe_direction_summary),
                        value = c.swipeDirection.label,
                        accentValue = true,
                        iconRes = R.drawable.ic_chevron_right_24,
                        iconTone = SettingsTone.AMBER,
                    ),
                    SubSettingsItem.Switch(
                        id = "direct_unlock",
                        title = getString(R.string.lock_screen_direct_unlock),
                        summary = getString(R.string.lock_screen_direct_unlock_summary),
                        checked = c.directUnlock,
                        iconRes = R.drawable.ic_login_lock_24,
                        iconTone = SettingsTone.EMERALD,
                    ),
                    SubSettingsItem.Navigation(
                        id = "reset",
                        title = getString(R.string.lock_screen_reset_title),
                        dangerTitle = true,
                        iconRes = R.drawable.ic_restart_24,
                        iconTone = SettingsTone.ROSE,
                    ),
                ),
            ),
        )
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            "enabled" -> {
                lockScreenPrefs.update { it.copy(enabled = checked) }
                if (checked && !lockScreenController.hasOverlayPermission()) {
                    PmMessage.warning(settingsHost, R.string.lock_screen_overlay_needed_tip)
                }
            }
            "keep_on_paused" -> lockScreenPrefs.update { it.copy(keepOnPaused = checked) }
            "show_time" -> lockScreenPrefs.update { it.copy(showTime = checked) }
            "show_seconds" -> lockScreenPrefs.update { it.copy(showSeconds = checked) }
            "use_24h" -> lockScreenPrefs.update { it.copy(use24Hour = checked) }
            "show_date" -> lockScreenPrefs.update { it.copy(showDate = checked) }
            "show_lunar" -> lockScreenPrefs.update { it.copy(showLunar = checked) }
            "show_compact_lyrics" -> lockScreenPrefs.update { it.copy(showCompactLyrics = checked) }
            "show_translation" -> lockScreenPrefs.update { it.copy(showTranslation = checked) }
            "show_progress" -> lockScreenPrefs.update { it.copy(showProgress = checked) }
            "show_aux_buttons" -> lockScreenPrefs.update { it.copy(showAuxButtons = checked) }
            "direct_unlock" -> lockScreenPrefs.update { it.copy(directUnlock = checked) }
        }
        refreshSettings()
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        val c = lockScreenPrefs.current()
        when (item.id) {
            "preview" -> LockScreenActivity.startPreview(settingsHost)
            "overlay_permission" -> openOverlayPermissionSettings()
            "rom_permission" -> openAppDetailsSettings()
            "clock_weight" -> pick(
                title = getString(R.string.lock_screen_clock_weight),
                values = LockScreenClockWeight.entries,
                selected = c.clockWeight,
                label = { it.label },
            ) { v -> lockScreenPrefs.update { it.copy(clockWeight = v) } }
            "tablet_clock_align" -> pick(
                title = getString(R.string.lock_screen_tablet_clock_align),
                values = LockScreenTabletClockAlign.entries,
                selected = c.tabletClockAlign,
                label = { it.label },
            ) { v -> lockScreenPrefs.update { it.copy(tabletClockAlign = v) } }
            "default_view" -> pick(
                title = getString(R.string.lock_screen_default_view),
                values = LockScreenDefaultView.entries,
                selected = c.defaultView,
                label = { it.label },
            ) { v -> lockScreenPrefs.update { it.copy(defaultView = v) } }
            "swipe_direction" -> pick(
                title = getString(R.string.lock_screen_swipe_direction),
                values = LockScreenSwipeDirection.entries,
                selected = c.swipeDirection,
                label = { it.label },
            ) { v -> lockScreenPrefs.update { it.copy(swipeDirection = v) } }
            "reset" -> PmMinimalDialog.show(
                settingsHost,
                title = getString(R.string.lock_screen_reset_title),
                message = getString(R.string.lock_screen_reset_message),
                confirmText = getString(R.string.lock_screen_reset_confirm),
                onConfirm = {
                    lockScreenPrefs.reset()
                    refreshSettings()
                },
            )
        }
    }

    private fun openOverlayPermissionSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${settingsHost.packageName}")))
        }.onFailure {
            PmMessage.error(settingsHost, R.string.status_lyric_open_settings_failed)
        }
    }

    private fun openAppDetailsSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${settingsHost.packageName}")))
        }.onFailure {
            PmMessage.error(settingsHost, R.string.status_lyric_open_settings_failed)
        }
    }

    private fun <T> pick(
        title: String,
        values: List<T>,
        selected: T,
        label: (T) -> String,
        apply: (T) -> Unit,
    ) {
        viewLifecycleOwner.lifecycleScope.launch {
            val choice = showSettingsOptionPicker(
                settingsHost,
                title,
                values.mapIndexed { index, v -> SettingsOption(index.toString(), label(v)) },
                values.indexOf(selected),
            )
            choice?.id?.toIntOrNull()?.let { values.getOrNull(it) }?.let(apply)
            refreshSettings()
        }
    }

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, LockScreenSettingsFragment::class.java),
            )
        }
    }
}
