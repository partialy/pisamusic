package cn.partialy.pm.bluetoothlyric

/** null 表示跟随全局设置；设备只覆盖展示参数，不改变激活条件。 */
data class BluetoothLyricDeviceProfile(
    val displayMode: DisplayMode? = null,
    val dualLineMode: DualLineMode? = null,
    val offsetMs: Long? = null,
    val minUpdateIntervalMs: Long? = null,
    val interludeMode: InterludeMode? = null,
    val restoreOnPause: Boolean? = null,
) {
    fun applyTo(global: BluetoothLyricConfig) = global.copy(
        displayMode = displayMode ?: global.displayMode,
        dualLineMode = dualLineMode ?: global.dualLineMode,
        offsetMs = offsetMs ?: global.offsetMs,
        minUpdateIntervalMs = minUpdateIntervalMs ?: global.minUpdateIntervalMs,
        interludeMode = interludeMode ?: global.interludeMode,
        restoreOnPause = restoreOnPause ?: global.restoreOnPause,
    ).normalized()

    fun withChange(global: BluetoothLyricConfig, next: BluetoothLyricConfig): BluetoothLyricDeviceProfile {
        val previous = applyTo(global)
        return copy(
            displayMode = if (next.displayMode != previous.displayMode) next.displayMode else displayMode,
            dualLineMode = if (next.dualLineMode != previous.dualLineMode) next.dualLineMode else dualLineMode,
            offsetMs = if (next.offsetMs != previous.offsetMs) next.offsetMs else offsetMs,
            minUpdateIntervalMs = if (next.minUpdateIntervalMs != previous.minUpdateIntervalMs) next.minUpdateIntervalMs else minUpdateIntervalMs,
            interludeMode = if (next.interludeMode != previous.interludeMode) next.interludeMode else interludeMode,
            restoreOnPause = if (next.restoreOnPause != previous.restoreOnPause) next.restoreOnPause else restoreOnPause,
        )
    }
}
