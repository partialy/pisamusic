package cn.partialy.pm.download.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.FileNotFoundException

internal class MediaStoreDownloadBackend(context: Context) : DownloadStorageBackend {
    override val destination = DownloadDestination.MediaStoreDefault
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val relativePath = Environment.DIRECTORY_DOWNLOADS + "/Pisa Music/"
    private val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.OWNER_PACKAGE_NAME, MediaStore.MediaColumns.RELATIVE_PATH)

    override fun checkDirectory() {
        check(Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) { "主存储卷不可写" }
    }

    private fun uri(ref: DownloadArtifactRef): Uri {
        require(ref.kind == DownloadArtifactKind.MEDIA_STORE)
        val uri = Uri.parse(ref.reference)
        require(uri.scheme == "content" && uri.authority == collection.authority &&
            uri.pathSegments.dropLast(1) == collection.pathSegments &&
            uri.lastPathSegment?.toLongOrNull() != null) { "无效的媒体文件引用" }
        return uri
    }

    override fun listNames(): Set<String> {
        checkDirectory()
        return checkNotNull(resolver.query(collection, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            MediaStore.MediaColumns.RELATIVE_PATH + "=?", arrayOf(relativePath), null)) { "无法读取下载目录" }
            .use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
    }

    override fun create(name: String, mimeType: String): DownloadArtifactRef {
        checkDirectory()
        DownloadStorageNames.requireSafe(name)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val created = checkNotNull(resolver.insert(collection, values)) { "无法创建媒体文件" }
        // Return the URI immediately; the journal must persist it before any further provider I/O.
        return DownloadArtifactRef(DownloadArtifactKind.MEDIA_STORE, created.toString(), name, mimeType)
    }

    override fun openInput(ref: DownloadArtifactRef) =
        resolver.openInputStream(uri(ref)) ?: throw FileNotFoundException("无法读取媒体文件")

    override fun openOutput(ref: DownloadArtifactRef) =
        resolver.openOutputStream(uri(ref), "wt") ?: throw FileNotFoundException("无法写入媒体文件")

    override fun stat(ref: DownloadArtifactRef): DownloadArtifactStat = try {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) {
            DownloadArtifactStat(DownloadArtifactAvailability.VOLUME_UNAVAILABLE)
        } else {
            val result = resolver.query(uri(ref), columns, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) {
                    // A scoped query can hide a row. Only treat absence as confirmed when
                    // broad visibility is available and the primary volume is mounted.
                    val broad = if (android.os.Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
                        else Environment.isExternalStorageLegacy() && app.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    DownloadArtifactStat(if (broad) DownloadArtifactAvailability.MISSING else DownloadArtifactAvailability.UNKNOWN)
                } else if (cursor.getString(2) != app.packageName || cursor.getString(3) != relativePath) {
                    DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
                } else DownloadArtifactStat(DownloadArtifactAvailability.AVAILABLE,
                    if (cursor.isNull(1)) null else cursor.getLong(1), cursor.getString(0))
            } ?: DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
            if (result.availability == DownloadArtifactAvailability.AVAILABLE) openInput(ref).use { }
            result
        }
    } catch (_: SecurityException) {
        DownloadArtifactStat(DownloadArtifactAvailability.PERMISSION_REQUIRED)
    } catch (_: FileNotFoundException) {
        DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
    } catch (_: Exception) {
        DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
    }

    override fun publish(ref: DownloadArtifactRef, finalName: String): DownloadArtifactRef {
        DownloadStorageNames.requireSafe(finalName)
        val uri = uri(ref)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        check(resolver.update(uri, values, null, null) == 1) { "媒体文件发布失败" }
        // Return the same URI immediately; the journal must record it before further queries.
        return ref.copy(displayName = finalName)
    }

    override fun recoverPublished(ref: DownloadArtifactRef, finalName: String): DownloadArtifactRef? =
        resolver.query(uri(ref), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.IS_PENDING),
            null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && cursor.getString(0) == finalName && cursor.getInt(1) == 0 &&
                stat(ref.copy(displayName = finalName)).availability == DownloadArtifactAvailability.AVAILABLE)
                ref.copy(displayName = finalName) else null
        }

    override fun delete(ref: DownloadArtifactRef): Boolean = resolver.delete(uri(ref), null, null) == 1
}
