package cn.partialy.pm.localmedia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import cn.partialy.pm.model.SongType
import cn.partialy.pm.download.DownloadCoverFetcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

@Singleton
class LocalMediaCoverStore @Inject constructor(@ApplicationContext context: Context) {
    private val root = File(context.filesDir, "local_media")
    private val lock = Any()

    /** 文件发布到 SQLite 提交期间与垃圾回收共用同一锁。禁止持有 DB 事务后再进入此锁。 */
    internal fun <T> withPublicationLock(block: () -> T): T = synchronized(lock) { block() }

    internal fun ownedFiles(): List<Pair<String,File>> {
        if (Files.isSymbolicLink(root.toPath())) return emptyList()
        val result = mutableListOf<Pair<String,File>>()
        val covers = File(root,"covers")
        if (!Files.isSymbolicLink(covers.toPath())) covers.listFiles()?.forEach { dir ->
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) dir.listFiles()?.forEach { file ->
                val path = "covers/${dir.name}/${file.name}"
                if (isStoredRelativePath(path) && file.isFile && !Files.isSymbolicLink(file.toPath())) result += path to file
            }
        }
        val temp = File(root,"temp")
        if (!Files.isSymbolicLink(temp.toPath())) temp.listFiles()?.forEach { file ->
            if (file.name.startsWith("cover-") && file.name.endsWith(".tmp") && file.isFile &&
                !Files.isSymbolicLink(file.toPath())) result += "temp/${file.name}" to file
        }
        return result
    }

    /** 不接受 SQLite 中任意绝对路径，只读取本模块的内容寻址文件。 */
    fun resolve(path: String): File? {
        if (!isStoredRelativePath(path)) return null
        val file = File(root, path)
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
        val base = runCatching { File(root, "covers").canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.path.startsWith(base.path + File.separator) && it.isFile &&
            it.length() in 1..MAX_SAVED_BYTES.toLong() }
    }

    internal fun read(path: String): ByteArray? = resolve(path)?.let { file ->
        runCatching { file.readBytes() }.getOrNull()?.takeIf { DownloadCoverFetcher.isValidImage(it) }
    }

    internal fun deleteOwnedCover(path: String): Boolean {
        if (!isStoredRelativePath(path)) return true
        val file = File(root.canonicalFile, path)
        if (file.canonicalFile != file) return false
        return !file.exists() || (file.isFile && file.delete())
    }

    internal fun write(source: SongType, encoded: ByteArray): String = synchronized(lock) {
        require(source != SongType.LOCAL && encoded.isNotEmpty() && encoded.size <= MAX_SAVED_BYTES)
        writeRelativeLocked(relativePath(source, encoded), encoded)
    }

    internal fun writeEmbedded(encoded: ByteArray): String = synchronized(lock) {
        require(encoded.isNotEmpty() && encoded.size <= MAX_SAVED_BYTES)
        writeRelativeLocked(embeddedRelativePath(encoded), encoded)
    }

    private fun writeRelativeLocked(relative: String, encoded: ByteArray): String {
        val dest = File(root, relative)
        if (read(relative)?.contentEquals(encoded) == true) return relative
        check(dest.parentFile!!.mkdirs() || dest.parentFile!!.isDirectory)
        val tmpDir = File(root, "temp")
        check(tmpDir.mkdirs() || tmpDir.isDirectory)
        val tmp = File.createTempFile("cover-", ".tmp", tmpDir)
        try {
            tmp.outputStream().use { it.write(encoded); it.fd.sync() }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
        return relative
    }

    internal fun encode(bytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth.toLong() * bounds.outHeight > 20_000_000L) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= TARGET_SIZE) sample *= 2
        val original = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        var bitmap = original
        try {
            val edge = max(bitmap.width, bitmap.height)
            if (edge > TARGET_SIZE) {
                val ratio = TARGET_SIZE.toDouble() / edge
                bitmap = Bitmap.createScaledBitmap(original, (original.width * ratio).roundToInt().coerceAtLeast(1),
                    (original.height * ratio).roundToInt().coerceAtLeast(1), true)
            }
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            for (quality in listOf(85, 75, 65, 55)) {
                val output = ByteArrayOutputStream()
                if (!bitmap.compress(format, quality, output)) return null
                val data = output.toByteArray()
                if (data.isNotEmpty() && data.size <= MAX_SAVED_BYTES) return data
            }
            return null
        } finally {
            if (bitmap !== original) bitmap.recycle()
            original.recycle()
        }
    }

    companion object {
        private const val TARGET_SIZE = 500
        private const val MAX_SAVED_BYTES = 200 * 1024
        internal fun isStoredRelativePath(path: String): Boolean = RELATIVE.matches(path)
        internal fun relativePath(source: SongType, encoded: ByteArray): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(encoded)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return "covers/${source.name.lowercase(Locale.ROOT)}/$hash.webp"
        }
        internal fun embeddedRelativePath(encoded: ByteArray): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(encoded)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return "covers/embedded/$hash.webp"
        }
        private val RELATIVE = Regex("covers/[a-z]+/[0-9a-f]{64}\\.webp")
    }
}
