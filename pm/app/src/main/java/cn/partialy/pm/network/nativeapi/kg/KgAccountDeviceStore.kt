package cn.partialy.pm.network.nativeapi.kg

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** Device-local account identity only. No token, no account sync, no logging. */
internal class KgAccountDeviceStore(context: Context, prefsName: String = "kg_account_devices_v2") {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private fun key(profile: KgProtocolProfile, uid: String): String {
        require(uid.matches(Regex("[1-9][0-9]{0,29}")))
        return "${profile.source}:$uid"
    }
    private fun decode(raw: String?): KgDeviceContext? {
        if (raw == null) return null
        val obj = JSONObject(raw)
        return KgDeviceContext(obj.getString("guid"), obj.getString("mid"), obj.getString("dfid"),
            obj.optString("dev").ifBlank { null }, obj.optString("mac").ifBlank { null })
            .also { check(valid(it)) { "Invalid stored KG device binding" } }
    }
    private fun valid(device: KgDeviceContext) = KgDeviceContext.validDfid(device.dfid) &&
        device.guid.isNotBlank() && device.mid.isNotBlank() &&
        KgDeviceContext.validCookieValue(device.guid) && KgDeviceContext.validCookieValue(device.mid)
    fun find(profile: KgProtocolProfile, uid: String): KgDeviceContext? = synchronized(lock) {
        decode(prefs.getString(key(profile, uid), null))
    }
    fun adopt(profile: KgProtocolProfile, uid: String, device: KgDeviceContext): KgDeviceContext = synchronized(lock) {
        val k = key(profile, uid)
        decode(prefs.getString(k, null))?.let { return@synchronized it }
        check(valid(device)) { "Invalid KG account device binding" }
        check(prefs.all.none { (other, raw) -> other != k && (raw as? String)?.let(::decode)?.dfid == device.dfid }) {
            "DFID already bound to another account or source"
        }
        val raw = JSONObject().put("guid", device.guid).put("mid", device.mid).put("dfid", device.dfid)
            .put("dev", device.dev.orEmpty()).put("mac", device.mac.orEmpty())
        check(prefs.edit().putString(k, raw.toString()).commit()) { "Failed to persist KG account device" }
        device
    }
    suspend fun resolve(profile: KgProtocolProfile, uid: String, candidate: KgDeviceContext,
                        register: suspend (KgDeviceContext) -> String): KgDeviceContext = mutex.withLock {
        find(profile, uid)?.let { return@withLock it }
        if (valid(candidate)) return@withLock adopt(profile, uid, candidate)
        val base = candidate.copy(dfid = null)
        val dfid = register(base)
        adopt(profile, uid, base.copy(dfid = dfid))
    }
    companion object {
        private val lock = Any()
        private val mutex = Mutex()
    }
}
