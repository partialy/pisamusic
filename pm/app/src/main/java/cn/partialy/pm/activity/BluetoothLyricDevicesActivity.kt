package cn.partialy.pm.activity

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.bluetoothlyric.BluetoothLyricPrefs
import cn.partialy.pm.bluetoothlyric.BluetoothRouteMonitor
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class BluetoothLyricDevicesActivity : SubSettingsActivity() {
    @Inject lateinit var prefs: BluetoothLyricPrefs
    @Inject lateinit var routes: BluetoothRouteMonitor
    override val settingsPageTitle: CharSequence get() = "蓝牙设备管理"
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        routes.refresh()
        refreshSettings()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { routes.state.collect { refreshSettings() } }
        lifecycleScope.launch { prefs.devices.collect { refreshSettings() } }
        lifecycleScope.launch { prefs.profiles.collect { refreshSettings() } }
    }
    override fun onResume() {
        super.onResume()
        routes.refresh()
        refreshSettings()
    }
    override fun createSettingsSections(): List<SubSettingsSection> {
        if (!routes.hasPermission()) return listOf(SubSettingsSection("permission", items = listOf(
            SubSettingsItem.Navigation("permission", "授权附近设备权限", summary = "仅用于读取已配对蓝牙设备，不进行扫描")
        )))
        val paired = routes.pairedDevices()
        val current = routes.state.value.device?.address
        val authorized = prefs.devices.value
        val rows = paired.flatMap { d ->
            buildList {
                add(SubSettingsItem.Switch("device:" + d.address, d.name, d.address in authorized,
                    summary = listOf(if (d.car) "车载音频设备" else "蓝牙设备", if (current == d.address) "当前输出" else "已配对").joinToString(" · ")))
                if (d.address in authorized) add(SubSettingsItem.Navigation("profile:" + d.address, "独立配置",
                    value = if (d.address in prefs.profiles.value) "已配置" else "跟随全局"))
            }
        }
        val stale = (authorized - paired.map { it.address }.toSet()).mapIndexed { index, address ->
            SubSettingsItem.Switch("device:" + address, "不可用设备 ${index + 1}", true, summary = "取消授权可移除")
        }
        return listOf(SubSettingsSection("devices", "已配对设备", rows + stale + if (rows.isEmpty() && stale.isEmpty())
            listOf(SubSettingsItem.Info("empty", "暂无已配对设备", summary = "请先在系统蓝牙设置中完成配对")) else emptyList()))
    }
    override fun onSettingsItemClick(item: SubSettingsItem) {
        if (item.id == "permission" && Build.VERSION.SDK_INT >= 31) permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        if (item.id.startsWith("profile:")) startActivity(Intent(this, BluetoothLyricSettingsActivity::class.java)
            .putExtra(BluetoothLyricSettingsActivity.EXTRA_DEVICE_ADDRESS, item.id.removePrefix("profile:")))
    }
    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        if (item.id.startsWith("device:")) prefs.authorize(item.id.removePrefix("device:"), checked)
        refreshSettings()
    }
}
