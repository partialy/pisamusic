package cn.partialy.pm.utils

import android.content.Context
import android.os.Environment
import android.os.StatFs
import java.io.File
import java.nio.file.Files
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.storage.DownloadReferenceLeases
import cn.partialy.pm.download.storage.DownloadArtifactAvailability

object AppStorageInspector {

    data class PhoneStorage(
        val totalBytes: Long,
        val usedBytes: Long,
        val availableBytes: Long,
    )

    data class AppCacheBreakdown(
        val phone: PhoneStorage,
        val songCacheBytes: Long,
        val imageCacheBytes: Long = 0L,
        val lyricCacheBytes: Long,
        val downloadedBytes: Long,
        val downloadedAudioCount: Int,
        val stagingBytes: Long = 0,
        val repairBytes: Long = 0,
        val inaccessibleCount: Int = 0,
        val localMediaBytes: Long = 0,
    ) {
        val appUsageBytes: Long
            get() = songCacheBytes + imageCacheBytes + lyricCacheBytes + downloadedBytes + stagingBytes + repairBytes + localMediaBytes
    }

    /** 歌曲缓存大小由 [PlaybackMediaCache] 的 facade 提供，避免扫描无关缓存目录。 */
    fun compute(
        context: Context,
        songCacheBytes: Long,
        tasks: List<DownloadTask>,
        localMediaBytes: Long = 0,
        imageCacheBytes: Long = 0L,
    ): AppCacheBreakdown {
        val phone = queryPhoneStorage()
        var downloadedBytes = 0L
        var downloadedCount = 0
        var inaccessibleCount = 0
        val seen = hashSetOf<String>()
        fun count(reference: String, audio: Boolean) {
            val keys = DownloadReferenceLeases.keys(context, reference)
            if (keys.any { it in seen }) return
            seen += keys
            val stat = DownloadReadAccess.stat(context, reference)
            if (stat.availability == DownloadArtifactAvailability.AVAILABLE) {
                downloadedBytes += stat.size ?: 0L
                if (audio) downloadedCount++
            } else if (audio && stat.availability != DownloadArtifactAvailability.MISSING) inaccessibleCount++
        }
        tasks.filter { it.status == DownloadTaskStatus.COMPLETED }.forEach { task ->
            task.finalReference?.let { count(it, true) }
            (if (task.usesStaging) task.finalSidecars.map { it.reference } else task.sidecarPaths).forEach { count(it, false) }
        }
        val privateRoots = listOfNotNull(context.getExternalFilesDir(null), context.filesDir).distinctBy { it.absolutePath }
        val stagingBytes = privateRoots.sumOf { directorySize(File(it, "download_tasks")) }
        val repairBytes = directorySize(File(context.filesDir, "download_repairs"))
        val lyricBytes = lyricCacheSize(context.cacheDir)
        val indexedLyricBytes = LocalMediaIndexDbStore(context).lyricBytes()
        return AppCacheBreakdown(
            phone = phone,
            songCacheBytes = songCacheBytes.coerceAtLeast(0L),
            imageCacheBytes = imageCacheBytes.coerceAtLeast(0L),
            lyricCacheBytes = lyricBytes + indexedLyricBytes,
            downloadedBytes = downloadedBytes,
            downloadedAudioCount = downloadedCount,
            stagingBytes = stagingBytes,
            repairBytes = repairBytes,
            inaccessibleCount = inaccessibleCount,
            localMediaBytes = localMediaBytes.coerceAtLeast(0),
        )
    }

    private fun isLyricCacheFileName(name: String): Boolean {
        if (name.startsWith("local_")) return true
        return name.startsWith("KG_") || name.startsWith("WY_") || name.startsWith("KW_")
    }

    private fun lyricCacheSize(cacheDir: File): Long {
        var sum = 0L
        cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && isLyricCacheFileName(f.name)) {
                sum += f.length()
            }
        }
        return sum
    }

    fun directorySize(root: File): Long {
        if (!root.exists() || Files.isSymbolicLink(root.toPath())) return 0L
        var size = 0L
        try {
            root.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.forEach { f ->
                if (f.isFile && !Files.isSymbolicLink(f.toPath())) size += f.length()
            }
        } catch (_: Exception) {
        }
        return size
    }

    private fun countAudioFiles(root: File): Int {
        if (!root.exists()) return 0
        val extOk = setOf("mp3", "flac", "m4a", "aac", "ogg", "wav", "opus")
        var n = 0
        try {
            root.walkTopDown().forEach { f ->
                if (f.isFile) {
                    val ext = f.extension.lowercase()
                    if (ext in extOk) n++
                }
            }
        } catch (_: Exception) {
        }
        return n
    }

    private fun queryPhoneStorage(): PhoneStorage {
        return try {
            val path = Environment.getExternalStorageDirectory().absolutePath
            val stat = StatFs(path)
            val total = stat.blockCountLong * stat.blockSizeLong
            val avail = stat.availableBlocksLong * stat.blockSizeLong
            val used = (total - avail).coerceAtLeast(0L)
            PhoneStorage(total, used, avail.coerceAtLeast(0L))
        } catch (_: Exception) {
            PhoneStorage(0L, 0L, 0L)
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.2f KB", kb)
        val mb = kb / 1024
        if (mb < 1024) return String.format("%.2f MB", mb)
        val gb = mb / 1024
        return String.format("%.2f GB", gb)
    }

    fun clearLyricCache(cacheDir: File) {
        cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && isLyricCacheFileName(f.name)) {
                f.delete()
            }
        }
    }

    fun clearLyricCache(context: Context) {
        clearLyricCache(context.cacheDir)
        LocalMediaIndexDbStore(context).clearLyrics()
    }

}
