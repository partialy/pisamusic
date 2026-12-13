package cn.partialy.pm.network.nativeapi.qq

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * QQ 原生直连设备身份与 24h 匿名会话（QIMEI / Android Session）持久化存储。
 */
@Singleton
class QqDeviceSessionStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("qq_native_device_v1", Context.MODE_PRIVATE)

    data class Identity(val guid: String, val guid2: String, val androidId: String)
    data class Qimei(val q16: String, val q36: String, val savedAtSec: Long)
    data class AndroidSession(val uid: String, val sid: String, val savedAtSec: Long)

    @Synchronized
    fun getOrCreateIdentity(): Identity {
        val guid = prefs.getString("guid", null)?.takeIf { it.matches(HEX32) }
            ?: QqNativeCrypto.randomHex(32).also { prefs.edit().putString("guid", it).apply() }
        val guid2 = prefs.getString("guid2", null)?.takeIf { it.matches(HEX32) }
            ?: QqNativeCrypto.randomHex(32).also { prefs.edit().putString("guid2", it).apply() }
        val aid = prefs.getString("aid", null)?.takeIf { it.matches(HEX16) }
            ?: QqNativeCrypto.randomHex(16).also { prefs.edit().putString("aid", it).apply() }
        return Identity(guid, guid2, aid)
    }

    @Synchronized
    fun getValidQimei(nowSec: Long = System.currentTimeMillis() / 1000L): Qimei? {
        val q16 = prefs.getString("q16", null).orEmpty()
        val q36 = prefs.getString("q36", null).orEmpty()
        val savedAt = prefs.getLong("qimei_at", 0L)
        if (q36.isBlank() || savedAt <= 0L || nowSec - savedAt >= TTL_SEC) return null
        return Qimei(q16, q36, savedAt)
    }

    @Synchronized
    fun saveQimei(q16: String, q36: String, savedAtSec: Long = System.currentTimeMillis() / 1000L) {
        prefs.edit()
            .putString("q16", q16)
            .putString("q36", q36)
            .putLong("qimei_at", savedAtSec)
            .apply()
    }

    @Synchronized
    fun getValidSession(nowSec: Long = System.currentTimeMillis() / 1000L): AndroidSession? {
        val uid = prefs.getString("uid", null).orEmpty()
        val sid = prefs.getString("sid", null).orEmpty()
        val savedAt = prefs.getLong("sess_at", 0L)
        if (uid.isBlank() || sid.isBlank() || savedAt <= 0L || nowSec - savedAt >= TTL_SEC) return null
        return AndroidSession(uid, sid, savedAt)
    }

    @Synchronized
    fun saveSession(uid: String, sid: String, savedAtSec: Long = System.currentTimeMillis() / 1000L) {
        prefs.edit()
            .putString("uid", uid)
            .putString("sid", sid)
            .putLong("sess_at", savedAtSec)
            .apply()
    }

    private companion object {
        const val TTL_SEC = 86_400L
        val HEX32 = Regex("[0-9a-f]{32}")
        val HEX16 = Regex("[0-9a-f]{16}")
    }
}
