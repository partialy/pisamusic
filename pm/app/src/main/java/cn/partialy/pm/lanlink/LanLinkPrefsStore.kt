package cn.partialy.pm.lanlink

import android.content.Context
import android.content.SharedPreferences
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncConfig
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID

/**
 * 局域网联动本地持久化存储：
 * - 持久化稳定的本机设备 ID（重启不变，跨会话识别同一台设备）；
 * - 按主/子设备对持久化硬件声学校准偏移（deviceOffsetMs），下次连接自动生效；
 * - 持久化主设备默认配对码策略与同步容差/缓冲参数。
 */
class LanLinkPrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val lock = Any()

    fun getOrCreateDeviceId(): String = synchronized(lock) {
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        created
    }

    fun loadHostPinRequired(): Boolean =
        prefs.getBoolean(KEY_HOST_PIN_REQUIRED, true)

    fun saveHostPinRequired(required: Boolean) {
        prefs.edit().putBoolean(KEY_HOST_PIN_REQUIRED, required).apply()
    }

    fun loadHostSyncConfig(): LanLinkSyncConfig {
        val tol = prefs.getInt(KEY_HOST_DRIFT_TOLERANCE_MS, LanLinkProtocol.DRIFT_TOLERANCE_DEFAULT_MS)
        val buf = prefs.getInt(KEY_HOST_SYNC_BUFFER_MS, LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS)
        return LanLinkSyncConfig(driftToleranceMs = tol, syncBufferMs = buf).clamped()
    }

    fun saveHostSyncConfig(config: LanLinkSyncConfig) {
        val clamped = config.clamped()
        prefs.edit()
            .putInt(KEY_HOST_DRIFT_TOLERANCE_MS, clamped.driftToleranceMs)
            .putInt(KEY_HOST_SYNC_BUFFER_MS, clamped.syncBufferMs)
            .apply()
    }

    fun getClientOffsetForHost(hostId: String?): Int? = synchronized(lock) {
        if (hostId.isNullOrBlank()) return null
        loadMapLocked(KEY_CLIENT_OFFSETS_BY_HOST)[hostId]?.coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
    }

    fun getLastClientOffset(): Int? = synchronized(lock) {
        if (!prefs.contains(KEY_LAST_CLIENT_OFFSET_MS)) return null
        prefs.getInt(KEY_LAST_CLIENT_OFFSET_MS, 0).coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
    }

    fun saveClientOffset(hostId: String?, offsetMs: Int) = synchronized(lock) {
        val clamped = offsetMs.coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
        val editor = prefs.edit().putInt(KEY_LAST_CLIENT_OFFSET_MS, clamped)
        if (!hostId.isNullOrBlank()) {
            val map = loadMapLocked(KEY_CLIENT_OFFSETS_BY_HOST)
            map[hostId] = clamped
            trimMap(map)
            editor.putString(KEY_CLIENT_OFFSETS_BY_HOST, gson.toJson(map))
        }
        editor.apply()
    }

    fun getHostOffsetForClient(clientId: String?): Int? = synchronized(lock) {
        if (clientId.isNullOrBlank()) return null
        loadMapLocked(KEY_HOST_OFFSETS_BY_CLIENT)[clientId]?.coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
    }

    fun saveHostOffsetForClient(clientId: String?, offsetMs: Int) = synchronized(lock) {
        if (clientId.isNullOrBlank()) return
        val clamped = offsetMs.coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
        val map = loadMapLocked(KEY_HOST_OFFSETS_BY_CLIENT)
        map[clientId] = clamped
        trimMap(map)
        prefs.edit().putString(KEY_HOST_OFFSETS_BY_CLIENT, gson.toJson(map)).apply()
    }

    private fun loadMapLocked(key: String): LinkedHashMap<String, Int> {
        val raw = prefs.getString(key, null)
        if (raw.isNullOrBlank()) return LinkedHashMap()
        return runCatching {
            val parsed: Map<String, Int>? = gson.fromJson(raw, MAP_TYPE)
            LinkedHashMap(parsed.orEmpty())
        }.getOrElse { LinkedHashMap() }
    }

    private fun trimMap(map: LinkedHashMap<String, Int>) {
        while (map.size > MAX_SAVED_PEERS) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
    }

    companion object {
        private const val PREFS_NAME = "pm_lan_link_prefs"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_HOST_PIN_REQUIRED = "host_pin_required"
        private const val KEY_HOST_DRIFT_TOLERANCE_MS = "host_drift_tolerance_ms"
        private const val KEY_HOST_SYNC_BUFFER_MS = "host_sync_buffer_ms"
        private const val KEY_LAST_CLIENT_OFFSET_MS = "last_client_offset_ms"
        private const val KEY_CLIENT_OFFSETS_BY_HOST = "client_offsets_by_host_json"
        private const val KEY_HOST_OFFSETS_BY_CLIENT = "host_offsets_by_client_json"
        private const val MAX_SAVED_PEERS = 64
        private val MAP_TYPE = object : TypeToken<Map<String, Int>>() {}.type
    }
}
