package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import cn.partialy.pm.R
import cn.partialy.pm.permission.PermissionRequestController
import cn.partialy.pm.permission.PmPermission
import cn.partialy.pm.permission.PmPermissionManager
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.ui.settings.SettingsTone

@dagger.hilt.android.AndroidEntryPoint
class PermissionSettingsActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence get() = getString(R.string.permission_settings_title)
    private val requests = PermissionRequestController(this) { refreshSettings() }

    override fun createSettingsSections(): List<SubSettingsSection> = listOf(
        SubSettingsSection("permission_basic", getString(R.string.permission_group_basic),
            PmPermission.entries.filter { it.basic }.map(::permissionRow)),
        SubSettingsSection("permission_extra", getString(R.string.permission_group_extra),
            PmPermission.entries.filterNot { it.basic }.map(::permissionRow), SettingsTone.VIOLET),
        SubSettingsSection("permission_info", getString(R.string.permission_group_info), listOf(
            SubSettingsItem.Info("permission_info", getString(R.string.permission_settings_summary)),
        )),
    )

    private fun permissionRow(permission: PmPermission): SubSettingsItem {
        val state = PmPermissionManager.status(this, permission)
        return if (state.actionable) SubSettingsItem.Navigation(
            id = permission.name, title = getString(permission.title), summary = getString(permission.summary),
            value = getString(state.label), accentValue = true,
        ) else SubSettingsItem.Info(
            id = permission.name, title = getString(permission.title), summary = getString(permission.summary),
            value = getString(state.label),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        val permission = PmPermission.entries.firstOrNull { it.name == item.id } ?: return
        if (!PmPermissionManager.status(this, permission).actionable || requests.inFlight) return
        if (!requests.request(permission)) PmMessage.warning(this, R.string.permission_request_failed)
        refreshSettings()
    }

    companion object {
        fun start(context: Context) = context.startActivity(Intent(context, PermissionSettingsActivity::class.java))
    }
}
