package cn.partialy.pm.bluetoothlyric

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class BluetoothLyricPrefs @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("bluetooth_lyric_v1", Context.MODE_PRIVATE)
    private inline fun <reified T : Enum<T>> enum(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == prefs.getString(key, null) } ?: default
    private val _config = MutableStateFlow(BluetoothLyricConfig(
        prefs.getBoolean("enabled", false), enum("trigger", TriggerMode.DEVICE),
        enum("display", DisplayMode.TITLE), enum("dual", DualLineMode.NEXT),
        prefs.getLong("offset", 0), prefs.getLong("interval", 500),
        enum("interlude", InterludeMode.SONG), prefs.getBoolean("restore", true),
    ).normalized())
    val config = _config.asStateFlow()
    private val _devices = MutableStateFlow(prefs.getStringSet("devices", emptySet())?.toSet().orEmpty())
    val devices = _devices.asStateFlow()
    private val _profiles = MutableStateFlow(_devices.value.mapNotNull { address ->
        readProfile(address)?.let { address to it }
    }.toMap())
    val profiles = _profiles.asStateFlow()

    private fun readProfile(address: String): BluetoothLyricDeviceProfile? {
        val fields = prefs.getString("profile:$address", null)?.split("|") ?: return null
        if (fields.size != 6) return null
        return BluetoothLyricDeviceProfile(
            DisplayMode.entries.firstOrNull { it.name == fields[0] },
            DualLineMode.entries.firstOrNull { it.name == fields[1] },
            fields[2].toLongOrNull(), fields[3].toLongOrNull(),
            InterludeMode.entries.firstOrNull { it.name == fields[4] },
            fields[5].toBooleanStrictOrNull(),
        )
    }

    fun effective(address: String?): BluetoothLyricConfig =
        _profiles.value[address]?.applyTo(_config.value) ?: _config.value

    fun updateProfile(address: String, transform: (BluetoothLyricConfig) -> BluetoothLyricConfig) {
        if (address !in _devices.value) return
        val global = _config.value
        val profile = _profiles.value[address] ?: BluetoothLyricDeviceProfile()
        val next = profile.withChange(global, transform(profile.applyTo(global)).normalized())
        prefs.edit().putString("profile:$address", listOf(next.displayMode?.name, next.dualLineMode?.name,
            next.offsetMs?.toString(), next.minUpdateIntervalMs?.toString(), next.interludeMode?.name,
            next.restoreOnPause?.toString()).joinToString("|") { it.orEmpty() }).apply()
        _profiles.value = _profiles.value + (address to next)
    }

    fun clearProfile(address: String) {
        prefs.edit().remove("profile:$address").apply()
        _profiles.value = _profiles.value - address
    }
    // 手动会话绑定设备地址，不持久化；不能在设备切换后继续启用。
    private val _manual = MutableStateFlow<String?>(null)
    val manual = _manual.asStateFlow()

    fun update(transform: (BluetoothLyricConfig) -> BluetoothLyricConfig) {
        val value = transform(_config.value).normalized()
        prefs.edit().putBoolean("enabled", value.enabled).putString("trigger", value.triggerMode.name)
            .putString("display", value.displayMode.name).putString("dual", value.dualLineMode.name)
            .putLong("offset", value.offsetMs).putLong("interval", value.minUpdateIntervalMs)
            .putString("interlude", value.interludeMode.name).putBoolean("restore", value.restoreOnPause).apply()
        _config.value = value
        if (!value.enabled || value.triggerMode != TriggerMode.MANUAL) setManual(null)
    }

    fun authorize(address: String, authorized: Boolean) {
        val updated = if (authorized) _devices.value + address else _devices.value - address
        prefs.edit().putStringSet("devices", updated).apply()
        _devices.value = updated
        if (!authorized) clearProfile(address)
    }

    fun setManual(address: String?) { _manual.value = address }
}
