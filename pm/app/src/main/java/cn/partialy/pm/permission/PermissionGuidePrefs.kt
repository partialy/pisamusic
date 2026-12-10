package cn.partialy.pm.permission

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.Properties

/** 授权状态永远从系统读取；这里只记录本安装实例的引导和申请历史。 */
internal class PermissionGuidePrefs(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "pm_permission_guide.properties"))

    private fun read(): Properties = Properties().apply {
        runCatching { file.openRead().use { load(it) } }
    }

    private fun write(change: (Properties) -> Unit) {
        synchronized(lock) {
            val data = read()
            change(data)
            val out = file.startWrite()
            try {
                data.store(out, null)
                file.finishWrite(out)
            } catch (error: Exception) {
                file.failWrite(out)
                throw error
            }
        }
    }

    fun wasRequested(permission: PmPermission): Boolean =
        synchronized(lock) { read().getProperty("asked." + permission.name) == "true" }

    fun markRequested(permission: PmPermission) = write {
        it.setProperty("asked." + permission.name, "true")
    }

    fun wasGuideAttempted(permission: PmPermission): Boolean =
        synchronized(lock) { read().getProperty("guide.v1." + permission.name) == "true" }

    fun markGuideAttempted(permission: PmPermission) = write {
        it.setProperty("guide.v1." + permission.name, "true")
    }

    fun isGuideFinished(): Boolean = synchronized(lock) { read().getProperty("guide.v1.finished") == "true" }

    fun finishGuide() = write { it.setProperty("guide.v1.finished", "true") }

    fun isGuideDismissed(): Boolean = synchronized(lock) { read().getProperty("guide.v1.dismissed") == "true" }

    fun dismissGuide() = write { it.setProperty("guide.v1.dismissed", "true") }

    private companion object { val lock = Any() }
}
