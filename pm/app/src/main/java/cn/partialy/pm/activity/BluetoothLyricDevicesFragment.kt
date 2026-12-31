package cn.partialy.pm.activity

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.bluetoothlyric.BluetoothLyricPrefs
import cn.partialy.pm.bluetoothlyric.BluetoothRouteMonitor
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class BluetoothLyricDevicesFragment : SubSettingsFragment() {
    @Inject lateinit var prefs: BluetoothLyricPrefs
    @Inject lateinit var routes: BluetoothRouteMonitor
    override val settingsPageTitle: CharSequence get() = "蓝牙设备管理"

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        routes.refresh()
        refreshSettings()
    }

    override fun createPage(savedInstanceState: Bundle?) {
        super.createPage(savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch { routes.state.collect { refreshSettings() } }
        viewLifecycleOwner.lifecycleScope.launch { prefs.devices.collect { refreshSettings() } }
        viewLifecycleOwner.lifecycleScope.launch { prefs.profiles.collect { refreshSettings() } }
    }

    override fun onResume() {
        super.onResume()
        routes.refresh()
        refreshSettings()
    }

    override fun createSettingsSections(): List<SubSettingsSection> {
        if (!routes.hasPermission()) return listOf(
            SubSettingsSection(
                id = "permission",
                title = "权限授权",
                tone = SettingsTone.VIOLET,
                items = listOf(
                    SubSettingsItem.Navigation(
                        id = "permission",
                        title = "授权附近设备权限",
                        summary = "仅用于读取已配对蓝牙设备，不进行扫描",
                        value = "去授权",
                        accentValue = true,
                        iconRes = R.drawable.ic_permission_24,
                        iconTone = SettingsTone.VIOLET,
                    ),
                ),
            ),
        )
        val paired = routes.pairedDevices()
        val current = routes.state.value.device?.address
        val authorized = prefs.devices.value
        val rows = paired.flatMap { d ->
            val isAuth = d.address in authorized
            buildList {
                add(
                    SubSettingsItem.Switch(
                        id = "device:" + d.address,
                        title = d.name,
                        checked = isAuth,
                        summary = listOf(
                            if (d.car) "车载音频设备" else "蓝牙设备",
                            if (current == d.address) "当前输出" else "已配对",
                        ).joinToString(" · "),
                        iconRes = if (d.car) R.drawable.ic_car_24 else R.drawable.ic_bluetooth_24,
                        iconTone = if (isAuth) SettingsTone.SKY else SettingsTone.NEUTRAL,
                    ),
                )
                if (isAuth) {
                    val hasProfile = d.address in prefs.profiles.value
                    add(
                        SubSettingsItem.Navigation(
                            id = "profile:" + d.address,
                            title = "独立配置",
                            value = if (hasProfile) "已配置" else "跟随全局",
                            accentValue = hasProfile,
                            iconRes = R.drawable.ic_settings_24,
                            iconTone = SettingsTone.VIOLET,
                        ),
                    )
                }
            }
        }
        val stale = (authorized - paired.map { it.address }.toSet()).mapIndexed { index, address ->
            SubSettingsItem.Switch(
                id = "device:" + address,
                title = "不可用设备 ${index + 1}",
                checked = true,
                summary = "取消授权可移除",
                iconRes = R.drawable.ic_bluetooth_24,
                iconTone = SettingsTone.AMBER,
            )
        }
        return listOf(
            SubSettingsSection(
                id = "devices",
                title = "已配对设备",
                tone = SettingsTone.SKY,
                items = rows + stale + if (rows.isEmpty() && stale.isEmpty()) {
                    listOf(
                        SubSettingsItem.Info(
                            id = "empty",
                            title = "暂无已配对设备",
                            summary = "请先在系统蓝牙设置中完成配对",
                            iconRes = R.drawable.ic_detail_24,
                            iconTone = SettingsTone.NEUTRAL,
                        ),
                    )
                } else {
                    emptyList()
                },
            ),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        if (item.id == "permission" && Build.VERSION.SDK_INT >= 31) permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        if (item.id.startsWith("profile:")) AppActivityTransitions.startDrawerPage(
            settingsHost,
            SettingsActivity.pageIntent(settingsHost, BluetoothLyricSettingsFragment::class.java)
                .putExtra(BluetoothLyricSettingsFragment.EXTRA_DEVICE_ADDRESS, item.id.removePrefix("profile:")),
        )
    }

    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        if (item.id.startsWith("device:")) prefs.authorize(item.id.removePrefix("device:"), checked)
        refreshSettings()
    }

    companion object {
        fun start(context: android.content.Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, BluetoothLyricDevicesFragment::class.java),
            )
        }
    }
}
