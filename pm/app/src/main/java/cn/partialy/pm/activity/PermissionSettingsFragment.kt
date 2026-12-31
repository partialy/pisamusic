package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import androidx.annotation.ColorRes
import cn.partialy.pm.R
import cn.partialy.pm.permission.PermissionRequestController
import cn.partialy.pm.permission.PermissionStatus
import cn.partialy.pm.permission.PmPermission
import cn.partialy.pm.permission.PmPermissionManager
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection

@dagger.hilt.android.AndroidEntryPoint
class PermissionSettingsFragment : SubSettingsFragment() {
    override val settingsPageTitle: CharSequence get() = getString(R.string.permission_settings_title)
    private val requests = PermissionRequestController(this) { refreshSettings() }

    override fun createSettingsSections(): List<SubSettingsSection> = listOf(
        SubSettingsSection(
            id = "permission_basic",
            title = getString(R.string.permission_group_basic),
            items = PmPermission.entries.filter { it.basic }.map(::permissionRow),
            tone = SettingsTone.SKY,
        ),
        SubSettingsSection(
            id = "permission_extra",
            title = getString(R.string.permission_group_extra),
            items = PmPermission.entries.filterNot { it.basic }.map(::permissionRow),
            tone = SettingsTone.VIOLET,
        ),
        SubSettingsSection(
            id = "permission_info",
            title = getString(R.string.permission_group_info),
            items = listOf(
                SubSettingsItem.Info(
                    id = "permission_info",
                    title = getString(R.string.permission_settings_summary),
                    iconRes = R.drawable.ic_detail_24,
                    iconTone = SettingsTone.NEUTRAL,
                ),
            ),
            tone = SettingsTone.EMERALD,
        ),
    )

    private fun permissionRow(permission: PmPermission): SubSettingsItem {
        val state = PmPermissionManager.status(settingsHost, permission)
        val (iconRes, iconTone) = iconMetaFor(permission)
        val valueColorRes = statusValueColorRes(state)
        return if (state.actionable) {
            SubSettingsItem.Navigation(
                id = permission.name,
                title = getString(permission.title),
                summary = getString(permission.summary),
                value = getString(state.label),
                accentValue = valueColorRes == 0,
                valueTextColorRes = valueColorRes,
                iconRes = iconRes,
                iconTone = iconTone,
            )
        } else {
            SubSettingsItem.Info(
                id = permission.name,
                title = getString(permission.title),
                summary = getString(permission.summary),
                value = getString(state.label),
                iconRes = iconRes,
                iconTone = iconTone,
                valueTextColorRes = valueColorRes,
            )
        }
    }

    private fun iconMetaFor(permission: PmPermission): Pair<Int, SettingsTone> = when (permission) {
        PmPermission.NOTIFICATION -> R.drawable.ic_notifications_24 to SettingsTone.SKY
        PmPermission.AUDIO -> R.drawable.ic_audio_quality_24 to SettingsTone.VIOLET
        PmPermission.FILES -> R.drawable.ic_local_music_folder to SettingsTone.AMBER
        PmPermission.CAMERA -> R.drawable.ic_camera_24 to SettingsTone.SKY
        PmPermission.MICROPHONE -> R.drawable.ic_microphone_24 to SettingsTone.SKY
        PmPermission.BLUETOOTH -> R.drawable.ic_bluetooth_24 to SettingsTone.EMERALD
        PmPermission.PHOTOS -> R.drawable.ic_image_24 to SettingsTone.ROSE
        PmPermission.OVERLAY -> R.drawable.ic_pip_overlay_24 to SettingsTone.VIOLET
        PmPermission.INSTALL -> R.drawable.ic_sider_update_24 to SettingsTone.AMBER
    }

    @ColorRes
    private fun statusValueColorRes(status: PermissionStatus): Int = when (status) {
        PermissionStatus.GRANTED -> R.color.settings_tone_emerald_fg
        PermissionStatus.PARTIALLY_GRANTED -> R.color.settings_tone_amber_fg
        PermissionStatus.NOT_REQUIRED, PermissionStatus.UNSUPPORTED -> R.color.search_text_tertiary
        PermissionStatus.NOT_GRANTED, PermissionStatus.SETTINGS_REQUIRED -> 0
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        val permission = PmPermission.entries.firstOrNull { it.name == item.id } ?: return
        if (!PmPermissionManager.status(settingsHost, permission).actionable || requests.inFlight) return
        if (!requests.request(permission)) PmMessage.warning(settingsHost, R.string.permission_request_failed)
        refreshSettings()
    }

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, PermissionSettingsFragment::class.java),
            )
        }
    }
}
