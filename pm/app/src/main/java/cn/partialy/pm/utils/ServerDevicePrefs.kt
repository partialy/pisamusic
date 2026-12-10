package cn.partialy.pm.utils

import android.content.Context

object ServerDevicePrefs {
    const val PREFS_NAME = "pm_device_identity"
    private const val LEGACY_PREFS_NAME = "splash_prefs"
    private const val KEY_INSTALLATION_ID = "installation_id"

    private var cachedInstallationId: String? = null

    @Synchronized
    fun installationId(context: Context): String {
        cachedInstallationId?.let { return it }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val marker = java.io.File(context.noBackupFilesDir, "pm_installation_id")
        val existing = runCatching { marker.readText().trim() }.getOrNull()
        if (existing != null && runCatching { java.util.UUID.fromString(existing) }.isSuccess &&
            prefs.getString(KEY_INSTALLATION_ID, null) == existing) { cachedInstallationId = existing; return existing }
        // 升级或备份恢复时不信任旧凭证，重新上报后仍可匹配原服务端设备。
        val id = java.util.UUID.randomUUID().toString()
        marker.writeText(id)
        check(prefs.edit().clear().putString(KEY_INSTALLATION_ID, id).commit()) { "设备身份保存失败" }
        cachedInstallationId = id
        context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_SERVER_DEVICE_UUID).remove(KEY_MESSAGE_TOKEN).apply()
        return id
    }
    private const val KEY_SERVER_DEVICE_UUID = "server_device_uuid"
    private const val KEY_MESSAGE_TOKEN = "message_token"

    fun getDeviceId(context: Context): String {
        installationId(context)
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SERVER_DEVICE_UUID, "")
            .orEmpty()
    }

    fun getMessageToken(context: Context): String {
        installationId(context)
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGE_TOKEN, "")
            .orEmpty()
    }

    fun saveReportIdentity(context: Context, deviceId: String, messageToken: String) {
        installationId(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVER_DEVICE_UUID, deviceId)
            .putString(KEY_MESSAGE_TOKEN, messageToken)
            .apply()
    }
}
