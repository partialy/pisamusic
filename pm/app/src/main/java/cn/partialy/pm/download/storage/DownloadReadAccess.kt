package cn.partialy.pm.download.storage

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

/** Read-only reference handling. Never infer a filesystem path from a content URI. */
object DownloadReadAccess {
    fun isContent(reference: String) = reference.startsWith("content://")
    fun displayName(context: Context, reference: String): String? = if (isContent(reference)) {
        runCatching {
            context.contentResolver.query(Uri.parse(reference), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    } else File(reference).takeIf { it.isAbsolute }?.name

    fun openInput(context: Context, reference: String): InputStream {
        if (isContent(reference)) return requireNotNull(context.contentResolver.openInputStream(Uri.parse(reference))) { "无法打开文件" }
        val file = File(reference)
        require(file.isAbsolute)
        return FileInputStream(file)
    }

    fun stat(context: Context, reference: String): DownloadArtifactStat {
        if (isContent(reference)) {
            return try {
                val uri = Uri.parse(reference)
                val result = context.contentResolver.query(uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
                    else DownloadArtifactStat(DownloadArtifactAvailability.AVAILABLE,
                        if (cursor.isNull(1)) null else cursor.getLong(1), cursor.getString(0))
                } ?: DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
                if (result.availability == DownloadArtifactAvailability.AVAILABLE) openInput(context, reference).use { }
                result
            } catch (_: SecurityException) {
                DownloadArtifactStat(DownloadArtifactAvailability.PERMISSION_REQUIRED)
            } catch (_: Exception) {
                DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
            }
        }
        val file = File(reference)
        if (!file.isAbsolute) return DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
        return try {
            val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
            if (attributes.isRegularFile && file.canRead()) DownloadArtifactStat(DownloadArtifactAvailability.AVAILABLE, attributes.size(), file.name)
            else DownloadArtifactStat(DownloadArtifactAvailability.UNREADABLE)
        } catch (_: NoSuchFileException) {
            val storage = runCatching { Environment.getExternalStorageState(file) }.getOrNull()
            val broadRead = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
                else Environment.isExternalStorageLegacy() && context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
            when {
                storage != null && storage !in setOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY) ->
                    DownloadArtifactStat(DownloadArtifactAvailability.VOLUME_UNAVAILABLE)
                broadRead && file.parentFile?.let { it.isDirectory && it.canRead() } == true ->
                    DownloadArtifactStat(DownloadArtifactAvailability.MISSING)
                else -> DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
            }
        } catch (_: SecurityException) {
            DownloadArtifactStat(DownloadArtifactAvailability.PERMISSION_REQUIRED)
        } catch (_: Exception) {
            DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
        }
    }

    /** Same provider document across tree grants; do not use a filename as identity. */
    fun referenceKey(context: Context, reference: String): String {
        if (!isContent(reference)) return runCatching { "file:" + File(reference).canonicalPath }.getOrDefault("raw:$reference")
        val uri = Uri.parse(reference)
        return runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                "document:${uri.authority}:${DocumentsContract.getDocumentId(uri)}"
            } else "uri:${uri.normalizeScheme()}"
        }.getOrDefault("uri:$reference")
    }

    /** A real regular-file inode can prove aliases across File/MediaStore/SAF without DATA. */
    fun physicalKey(context: Context, reference: String): String? = runCatching {
        val stat = if (isContent(reference)) {
            context.contentResolver.openFileDescriptor(Uri.parse(reference), "r")?.use { Os.fstat(it.fileDescriptor) }
        } else File(reference).takeIf { it.isAbsolute }?.let { Os.stat(it.path) }
        stat?.takeIf { OsConstants.S_ISREG(it.st_mode) && it.st_ino > 0 }?.let { "inode:${it.st_dev}:${it.st_ino}" }
    }.getOrNull()
}
