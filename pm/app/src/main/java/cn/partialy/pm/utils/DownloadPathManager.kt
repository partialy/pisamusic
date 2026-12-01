package cn.partialy.pm.utils

import android.content.Context
import android.os.Environment
import cn.partialy.pm.download.storage.DownloadDestination
import java.io.File
import java.util.Locale

object DownloadPathManager {
    private const val PREFS_NAME = "download_settings"
    private const val KEY_DOWNLOAD_PATH = "download_path"
    private const val KEY_DESTINATION = "download_destination_v1"

    fun getDefaultPath(): String {
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloadDir, "Pisa Music").absolutePath
    }

    /** 新存储流程的配置入口；旧流程切换前不读取此值。 */
    fun getDestination(context: Context): DownloadDestination {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_DESTINATION, null)?.let { return DownloadDestination.decode(it) }
        val oldPath = getDownloadPath(context)
        val defaultPath = getDefaultPath()
        return if (oldPath.trimEnd('/') == defaultPath.trimEnd('/')) {
            DownloadDestination.MediaStoreDefault
        } else {
            DownloadDestination.LegacyFile(oldPath)
        }
    }

    /** 仅在新存储流程已验证配置后调用；不覆盖旧版绝对路径。 */
    fun setDestination(context: Context, destination: DownloadDestination) {
        check(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_DESTINATION, destination.encode()).commit()) { "下载目录配置保存失败" }
    }

    fun getDownloadPath(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_DOWNLOAD_PATH, getDefaultPath()) ?: getDefaultPath()
    }

    /**
     * 设置页等 UI 展示用短路径，例如 `Download/Pisa Music`，避免整段 `/storage/emulated/0/...`。
     */
    fun getDisplayPath(context: Context): String {
        val raw = getDownloadPath(context).replace('\\', '/').trimEnd('/')
        if (raw.isEmpty()) return raw
        val lower = raw.lowercase(Locale.US)
        val downloadIdx = lower.indexOf("/download/")
        if (downloadIdx >= 0) {
            return raw.substring(downloadIdx + 1)
        }
        val prefixes = listOf(
            "/storage/emulated/0/",
            "/storage/emulated/1/",
            "/sdcard/",
            "/mnt/sdcard/",
        )
        for (prefix in prefixes) {
            val pl = prefix.lowercase(Locale.US)
            if (lower.startsWith(pl)) {
                return raw.substring(pl.length).trimStart('/')
            }
        }
        val parts = raw.split('/').filter { it.isNotEmpty() }
        return parts.takeLast(3).joinToString("/")
    }

    fun setDownloadPath(context: Context, path: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_DOWNLOAD_PATH, path).apply()
    }

    fun createDownloadDirectory(path: String) {
        val dir = File(path)
        if (!dir.exists()) {
            dir.mkdirs()
        }
    }
} 