package cn.partialy.pm.download.storage

import android.os.Build
import android.os.Environment
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException

internal class LegacyFileDownloadBackend(
    override val destination: DownloadDestination.LegacyFile,
) : DownloadStorageBackend {
    private val root: File
        get() {
            val file = File(destination.directory)
            require(file.isAbsolute) { "下载目录必须为绝对路径" }
            return file.canonicalFile
        }

    override fun checkDirectory() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            throw SecurityException("兼容模式需要文件夹访问权限")
        }
        val dir = root
        check(dir.isDirectory || dir.mkdirs()) { "无法创建下载目录" }
        check(dir.canRead() && dir.canWrite()) { "下载目录不可读写" }
    }

    override fun listNames(): Set<String> {
        checkDirectory()
        return checkNotNull(root.list()) { "无法读取下载目录" }.toSet()
    }

    private fun file(ref: DownloadArtifactRef): File {
        require(ref.kind == DownloadArtifactKind.LEGACY_FILE)
        val path = File(ref.reference)
        val child = DownloadStorageNames.directChild(root, path.name)
        require(path.isAbsolute && path.absoluteFile == child) { "文件引用越界" }
        return child
    }

    override fun create(name: String, mimeType: String): DownloadArtifactRef {
        checkDirectory()
        val file = DownloadStorageNames.directChild(root, name)
        check(file.createNewFile()) { "目标文件已存在" }
        return DownloadArtifactRef(DownloadArtifactKind.LEGACY_FILE, file.path, file.name, mimeType)
    }

    override fun openInput(ref: DownloadArtifactRef) = FileInputStream(file(ref))
    override fun openOutput(ref: DownloadArtifactRef): FileOutputStream {
        val target = file(ref)
        check(target.isFile) { "保存文件不存在" }
        return FileOutputStream(target, false)
    }

    override fun stat(ref: DownloadArtifactRef): DownloadArtifactStat = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            DownloadArtifactStat(DownloadArtifactAvailability.PERMISSION_REQUIRED)
        } else if (!root.isDirectory || !root.canRead()) {
            DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
        } else {
            val file = file(ref)
            val attributes = Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java)
            if (attributes.isRegularFile && file.canRead()) DownloadArtifactStat(DownloadArtifactAvailability.AVAILABLE, attributes.size(), file.name)
            else DownloadArtifactStat(DownloadArtifactAvailability.UNREADABLE)
        }
    } catch (_: NoSuchFileException) {
        DownloadArtifactStat(DownloadArtifactAvailability.MISSING)
    } catch (_: SecurityException) {
        DownloadArtifactStat(DownloadArtifactAvailability.PERMISSION_REQUIRED)
    } catch (_: Exception) {
        DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
    }

    override fun publish(ref: DownloadArtifactRef, finalName: String): DownloadArtifactRef {
        val source = file(ref)
        val target = DownloadStorageNames.directChild(root, finalName)
        if (source != target) Files.move(source.toPath(), target.toPath()) // No REPLACE_EXISTING.
        return ref.copy(reference = target.path, displayName = target.name)
    }

    override fun delete(ref: DownloadArtifactRef): Boolean {
        checkDirectory()
        val file = file(ref)
        return Files.deleteIfExists(file.toPath()) || stat(ref).availability == DownloadArtifactAvailability.MISSING
    }
}
