package cn.partialy.pm.activity

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.bluetoothlyric.*
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class BluetoothLyricSettingsActivity : SubSettingsActivity() {
    @Inject lateinit var prefs: BluetoothLyricPrefs
    @Inject lateinit var routes: BluetoothRouteMonitor
    @Inject lateinit var controller: BluetoothLyricController
    private val address: String? get() = intent.getStringExtra(EXTRA_DEVICE_ADDRESS)
    override val settingsPageTitle: CharSequence get() = if (address == null) getString(R.string.settings_bluetooth_lyrics) else "设备歌词配置"
    private fun update(transform: (BluetoothLyricConfig) -> BluetoothLyricConfig) {
        val target = address
        if (target != null) prefs.updateProfile(target, transform) else prefs.update(transform)
        refreshSettings()
    }

    companion object {
        const val EXTRA_DEVICE_ADDRESS = "bluetooth_lyric_device_address"
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        routes.refresh()
        refreshSettings()
    }
    private fun requestPermission() {
        if (Build.VERSION.SDK_INT >= 31 && !routes.hasPermission()) permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { routes.state.collect { refreshSettings() } }
        lifecycleScope.launch { prefs.config.collect { refreshSettings() } }
        lifecycleScope.launch { prefs.manual.collect { refreshSettings() } }
        lifecycleScope.launch { prefs.profiles.collect { refreshSettings() } }
        lifecycleScope.launch { prefs.devices.collect { refreshSettings() } }
        lifecycleScope.launch { controller.state.map { it.stage }.distinctUntilChanged().collect { refreshSettings() } }
    }
    override fun onResume() {
        super.onResume()
        routes.refresh()
        refreshSettings()
    }
    override fun createSettingsSections(): List<SubSettingsSection> {
        val target = address
        val route = routes.state.value
        if (target != null && target !in prefs.devices.value) return listOf(SubSettingsSection("unavailable", items = listOf(
            SubSettingsItem.Info("unavailable", "设备已取消授权")
        )))
        val c = prefs.effective(target ?: route.device?.address?.takeIf { it in prefs.devices.value })
        val global = prefs.config.value
        val active = BluetoothLyricActivationPolicy.active(global, route, prefs.devices.value, prefs.manual.value)
        val deviceMode = target != null
        val display = if (deviceMode) c else global
        val preview = when (display.displayMode) {
            DisplayMode.TITLE -> "沿着风吹来的方向 / 示例歌曲 · 示例歌手"
            DisplayMode.ARTIST -> "示例歌曲 / 沿着风吹来的方向"
            DisplayMode.DUAL -> "沿着风吹来的方向 / " + if (display.dualLineMode == DualLineMode.TRANSLATION) "示例翻译" else "去寻找远方的微光"
        }
        return buildList {
            if (!deviceMode) add(SubSettingsSection("status", items = listOf(
                SubSettingsItem.Switch("enabled", "启用车载蓝牙歌词", c.enabled, summary = "通过蓝牙媒体信息同步当前歌词"),
                SubSettingsItem.Info("route", "当前连接状态", if (active) controller.state.value.stage.label else if (!c.enabled) "功能关闭"
                    else if (controller.state.value.stage == BluetoothLyricStage.DISABLED) "等待播放服务" else route.status.label,
                    summary = route.device?.name),
                SubSettingsItem.Navigation("permission", "附近设备权限", if (routes.hasPermission()) "已授权" else "未授权", enabled = !routes.hasPermission()),
                SubSettingsItem.Info("preview", "显示预览", summary = preview),
            )))
            if (deviceMode) add(SubSettingsSection("profile", items = listOf(
                SubSettingsItem.Info("device", "设备", routes.pairedDevices().firstOrNull { it.address == target }?.name ?: "已授权设备",
                    summary = if (target in prefs.profiles.value) "已设置独立参数；未修改的项目跟随全局设置" else "全部跟随全局设置"),
                SubSettingsItem.Info("preview", "显示预览", summary = preview),
            )))
            if (!deviceMode) add(SubSettingsSection("connection", "连接设置", listOf(
                SubSettingsItem.Option("trigger", "触发条件", c.triggerMode.label),
                SubSettingsItem.Navigation("devices", "授权设备管理", prefs.devices.value.size.toString()),
                SubSettingsItem.Switch("manual", "本次手动开启", prefs.manual.value != null && prefs.manual.value == route.device?.address,
                    enabled = c.enabled && c.triggerMode == TriggerMode.MANUAL && route.status == RouteStatus.ROUTE_CONFIRMED),
            )))
            add(SubSettingsSection("display", "歌词显示", buildList {
                add(SubSettingsItem.Option("mode", "显示模式", display.displayMode.label))
                if (display.displayMode == DisplayMode.DUAL) add(SubSettingsItem.Option("dual", "双行内容", display.dualLineMode.label))
                add(SubSettingsItem.Stepper("offset", "歌词时间补偿（100毫秒）", (display.offsetMs / 100).toInt(), -30..30, summary = "正值提前，负值延后"))
                add(SubSettingsItem.Option("interval", "最小推送间隔", "${display.minUpdateIntervalMs}ms"))
                add(SubSettingsItem.Option("interlude", "间奏显示", display.interludeMode.label))
                add(SubSettingsItem.Switch("restore", "暂停时恢复歌曲信息", display.restoreOnPause))
            }))
            add(SubSettingsSection("compatibility", "兼容性", buildList {
                if (!deviceMode) {
                    add(SubSettingsItem.Navigation("test", "测试当前设备", enabled = active,
                        summary = "播放中短暂推送测试歌词，需在车机上确认"))
                    add(SubSettingsItem.Navigation("diagnostics", "蓝牙歌词诊断"))
                }
                add(SubSettingsItem.Info("note", "车机兼容性", summary = "部分车机不会实时刷新媒体信息。系统通知、锁屏和手表可能同步显示歌词。同步中仅表示 PM 正在尝试推送，不代表车机实际显示成功。"))
                add(SubSettingsItem.Navigation("reset", if (deviceMode) "恢复全局配置" else "恢复默认设置", dangerTitle = true))
            }))
        }
    }
    override fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) {
        when (item.id) {
            "enabled" -> { prefs.update { it.copy(enabled = checked) }; if (checked) requestPermission() }
            "restore" -> update { it.copy(restoreOnPause = checked) }
            "manual" -> prefs.setManual(routes.state.value.device?.address?.takeIf { checked && routes.state.value.status == RouteStatus.ROUTE_CONFIRMED })
        }
        refreshSettings()
    }
    override fun onSettingsStepperChanged(item: SubSettingsItem.Stepper, value: Int) {
        if (item.id == "offset") update { it.copy(offsetMs = value * 100L) }
    }
    override fun onSettingsItemClick(item: SubSettingsItem) {
        val c = prefs.effective(address)
        when (item.id) {
            "permission" -> requestPermission()
            "devices" -> startActivity(Intent(this, BluetoothLyricDevicesActivity::class.java))
            "trigger" -> pick("触发条件", TriggerMode.entries, c.triggerMode, { it.label }) { v -> prefs.update { it.copy(triggerMode = v) } }
            "mode" -> pick("显示模式", DisplayMode.entries, c.displayMode, { it.label }) { v -> update { it.copy(displayMode = v) } }
            "dual" -> pick("双行内容", DualLineMode.entries, c.dualLineMode, { it.label }) { v -> update { it.copy(dualLineMode = v) } }
            "interval" -> pick("最小推送间隔", listOf(250L, 500L, 1000L, 1500L), c.minUpdateIntervalMs, { "${it}ms" }) { v -> update { it.copy(minUpdateIntervalMs = v) } }
            "interlude" -> pick("间奏显示", InterludeMode.entries, c.interludeMode, { it.label }) { v -> update { it.copy(interludeMode = v) } }
            "test" -> {
                if (!controller.testCurrentDevice()) PmMinimalDialog.show(this, title = "无法测试",
                    message = "请先连接已激活的车载蓝牙设备并播放音乐。", singleButton = true)
            }
            "diagnostics" -> {
                val state = controller.state.value
                PmMinimalDialog.show(this, title = "蓝牙歌词诊断",
                    message = "状态：${state.stage.label}\n路由：${routes.state.value.status.label}\n歌词行数：${state.lineCount}\n会话元数据更新：${state.pushes}\n去重：${state.deduplicated}\n限频：${state.throttled}\n失败：${state.failures}\n\n车机没有显示回执，需实机确认。",
                    singleButton = true)
            }
            "reset" -> PmMinimalDialog.show(this, title = if (address != null) "恢复全局配置" else "恢复默认设置",
                message = if (address != null) "清除该设备独立参数并跟随全局设置？" else "恢复全局蓝牙歌词参数？已授权设备不会被删除。",
                confirmText = "恢复", onConfirm = {
                    val target = address
                    if (target != null) prefs.clearProfile(target) else prefs.update { BluetoothLyricConfig() }
                })
        }
    }
    private fun <T> pick(title: String, values: List<T>, selected: T, label: (T) -> String, apply: (T) -> Unit) {
        lifecycleScope.launch {
            val choice = showSettingsOptionPicker(this@BluetoothLyricSettingsActivity, title,
                values.mapIndexed { index, v -> SettingsOption(index.toString(), label(v)) }, values.indexOf(selected))
            choice?.id?.toIntOrNull()?.let { values.getOrNull(it) }?.let(apply)
            refreshSettings()
        }
    }
}
