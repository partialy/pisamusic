package cn.partialy.pm.download.storage

import android.content.Context
import org.json.JSONObject

/**
 * Small durable probe journal. If the provider creates an object but fails to
 * return its reference, retain only the intent; never guess what to delete.
 */
internal class DownloadProbeJournal(context: Context, private val destination: DownloadDestination) {
    private val prefs = context.applicationContext.getSharedPreferences("download_directory_probes", Context.MODE_PRIVATE)

    fun intent(token: String, name: String) = record(token, name, null)

    fun created(token: String, name: String, ref: DownloadArtifactRef) = record(token, name, ref)

    fun publishing(token: String, name: String, ref: DownloadArtifactRef) = record(token, name, ref, true)

    private fun record(token: String, name: String, ref: DownloadArtifactRef?, publishing: Boolean = false) {
        val value = JSONObject().apply {
            put("destination", destination.encode())
            put("name", name)
            put("ref", ref?.encode())
            put("publishing", publishing)
            put("updatedAt", System.currentTimeMillis())
        }
        check(prefs.edit().putString(token, value.toString()).commit()) { "目录检测记录保存失败" }
    }

    /** Retry only a recorded reference whose original probe payload still matches. */
    fun retryKnownCleanup(backend: DownloadStorageBackend): List<String> {
        val pending = mutableListOf<String>()
        prefs.all.forEach { (token, raw) ->
            val value = runCatching { JSONObject(raw as String) }.getOrNull() ?: return@forEach
            val stored = runCatching { DownloadDestination.decode(value.getString("destination")) }.getOrNull()
                ?: return@forEach
            if (!DownloadDestinationPreferences.sameTarget(stored, destination)) return@forEach
            val name = value.optString("name")
            val ref = runCatching { DownloadArtifactRef.decode(value.getString("ref")) }.getOrNull()
            val cleaned = ref != null && !value.optBoolean("publishing") && runCatching {
                val stat = backend.stat(ref)
                if (stat.availability == DownloadArtifactAvailability.MISSING) {
                    true
                } else {
                    check(stat.availability == DownloadArtifactAvailability.AVAILABLE && stat.displayName == name)
                    val expected = DownloadArtifactDigest.read(token.byteInputStream(Charsets.UTF_8))
                    val actual = DownloadArtifactDigest.read(backend.openInput(ref))
                    check(expected == actual) { "检测文件内容已经变化" }
                    backend.delete(ref)
                }
            }.getOrDefault(false)
            if (cleaned && runCatching { cleared(token) }.isSuccess) return@forEach
            pending += name
        }
        return pending
    }

    fun cleared(token: String) {
        check(prefs.edit().remove(token).commit()) { "目录检测记录清理失败" }
    }
}
