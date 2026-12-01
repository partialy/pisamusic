package cn.partialy.pm.download.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.security.MessageDigest
import java.util.UUID

class DownloadStorageRegistry(context: Context) {
    private val app = context.applicationContext
    fun backend(destination: DownloadDestination): DownloadStorageBackend = when (destination) {
        DownloadDestination.MediaStoreDefault -> MediaStoreDownloadBackend(app)
        is DownloadDestination.SafTree -> SafDownloadBackend(app, destination)
        is DownloadDestination.LegacyFile -> LegacyFileDownloadBackend(destination)
    }

    /** Persist only the read/write flags actually returned by the system picker. */
    fun authorizeTree(uri: Uri, resultFlags: Int): DownloadDestination.SafTree {
        require(DocumentsContract.isTreeUri(uri)) { "请选择文件夹" }
        val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val flags = resultFlags and readWrite
        require(flags == readWrite) { "需要文件夹读写权限" }
        app.contentResolver.takePersistableUriPermission(uri, flags)
        val name = DocumentFile.fromTreeUri(app, uri)?.name ?: "已授权文件夹"
        return DownloadDestination.SafTree(uri.toString(), name)
    }
}

data class DownloadDirectoryProbeResult(
    val created: Boolean,
    val written: Boolean,
    val readable: Boolean,
    val renamed: Boolean?,
    val deleted: Boolean,
    val error: String?,
    val cleanupRef: DownloadArtifactRef? = null,
    val pendingNames: List<String> = emptyList(),
) {
    val usable: Boolean get() = created && written && readable && renamed == true && deleted && error == null
}

object DownloadDirectoryProbe {
    private val probeLock = Any()
    /** Only delete the actual object created by this probe; report failures instead of sweeping. */
    fun run(backend: DownloadStorageBackend, context: Context? = null): DownloadDirectoryProbeResult = synchronized(probeLock) {
        var ref: DownloadArtifactRef? = null
        var created = false
        var written = false
        var readable = false
        var renamed: Boolean? = null
        var publishUncertain = false
        var deleted = false
        var error: String? = null
        val token = UUID.randomUUID().toString()
        val bytes = token.toByteArray(Charsets.UTF_8)
        val name = "pm-probe-$token.txt"
        val journal = context?.let { DownloadProbeJournal(it, backend.destination) }
        val pending = journal?.retryKnownCleanup(backend).orEmpty()
        try {
            backend.checkDirectory()
            journal?.intent(token, name)
            ref = backend.create(name, "text/plain")
            created = true
            journal?.created(token, name, ref)
            backend.openOutput(ref).use { it.write(bytes) }
            written = true
            readable = backend.openInput(ref).use { input ->
                val actual = ByteArray(bytes.size)
                var offset = 0
                while (offset < actual.size) {
                    val count = input.read(actual, offset, actual.size - offset)
                    if (count <= 0) break
                    offset += count
                }
                offset == actual.size && input.read() == -1 && actual.contentEquals(bytes)
            }
            check(readable) { "文件写入后校验失败" }
            val finalName = "pm-probe-$token-verified.txt"
            // Persist intent before a rename that can invalidate the original URI.
            journal?.publishing(token, finalName, ref)
            publishUncertain = true
            ref = backend.publish(ref, finalName)
            journal?.created(token, finalName, ref)
            publishUncertain = false
            renamed = backend.stat(ref).let {
                it.availability == DownloadArtifactAvailability.AVAILABLE && it.displayName == finalName
            } && DownloadArtifactDigest.read(backend.openInput(ref)) == DownloadArtifactDigest.read(bytes.inputStream())
            check(renamed == true) { "文件重命名后校验失败" }
        } catch (e: Exception) {
            error = when (e) {
                is SecurityException -> "文件夹权限不足，请重新授权"
                else -> e.message ?: "文件夹检测失败"
            }
        } finally {
            if (!publishUncertain) ref?.let { artifact ->
                deleted = runCatching { backend.delete(artifact) }.getOrDefault(false)
                if (deleted) {
                    runCatching { journal?.cleared(token) }.onFailure { if (error == null) error = "检测记录清理失败" }
                } else if (error == null) error = "检测文件清理失败"
            }
        }
        DownloadDirectoryProbeResult(created, written, readable, renamed, deleted, error,
            ref.takeUnless { deleted }, pending + if (!deleted) listOf(name) else emptyList())
    }
}

object DownloadArtifactDigest {
    data class Value(val size: Long, val sha256: String)
    fun read(input: java.io.InputStream): Value {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        input.use {
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                digest.update(buffer, 0, count)
                size += count
            }
        }
        return Value(size, digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) })
    }
}
