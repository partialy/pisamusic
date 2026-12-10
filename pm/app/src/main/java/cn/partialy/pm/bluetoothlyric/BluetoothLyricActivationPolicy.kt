package cn.partialy.pm.bluetoothlyric

internal object BluetoothLyricActivationPolicy {
    fun active(config: BluetoothLyricConfig, route: BluetoothRouteState, authorized: Set<String>, manual: String?): Boolean {
        val device = route.device ?: return false
        if (!config.enabled || route.status != RouteStatus.ROUTE_CONFIRMED) return false
        return when (config.triggerMode) {
            TriggerMode.DEVICE -> device.address in authorized
            TriggerMode.AUTO -> device.car
            TriggerMode.MANUAL -> manual == device.address
        }
    }
}
