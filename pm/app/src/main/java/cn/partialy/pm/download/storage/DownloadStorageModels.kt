package cn.partialy.pm.download.storage

import org.json.JSONObject
import java.io.File

/** Persist the actual destination, never a path inferred from a document URI. */
sealed interface DownloadDestination {
    data object MediaStoreDefault : DownloadDestination
    data class SafTree(val treeUri: String, val label: String) : DownloadDestination
    data class LegacyFile(val directory: String) : DownloadDestination

    val displayName: String
        get() = when (this) {
            MediaStoreDefault -> "Download/Pisa Music"
            is SafTree -> label
            is LegacyFile -> directory
        }

    fun encode(): String = JSONObject().apply {
        put("version", 1)
        when (val destination = this@DownloadDestination) {
            MediaStoreDefault -> put("mode", "MEDIA_STORE")
            is SafTree -> {
                put("mode", "SAF_TREE")
                put("treeUri", destination.treeUri)
                put("label", destination.label)
            }
            is LegacyFile -> {
                put("mode", "LEGACY_FILE")
                put("directory", destination.directory)
            }
        }
    }.toString()

    companion object {
        fun decode(raw: String): DownloadDestination {
            val json = JSONObject(raw)
            require(json.getInt("version") == 1) { "不支持的下载目录配置版本" }
            return when (json.getString("mode")) {
                "MEDIA_STORE" -> MediaStoreDefault
                "SAF_TREE" -> SafTree(json.getString("treeUri"), json.getString("label"))
                "LEGACY_FILE" -> LegacyFile(json.getString("directory"))
                else -> error("不支持的下载目录类型")
            }
        }
    }
}

enum class DownloadArtifactKind { MEDIA_STORE, SAF_DOCUMENT, LEGACY_FILE }

/** The reference is the actual provider URI or an absolute path, not a display label. */
data class DownloadArtifactRef(
    val kind: DownloadArtifactKind,
    val reference: String,
    val displayName: String,
    val mimeType: String,
) {
    fun encode(): String = JSONObject().apply {
        put("version", 1)
        put("kind", kind.name)
        put("reference", reference)
        put("displayName", displayName)
        put("mimeType", mimeType)
    }.toString()

    companion object {
        fun decode(raw: String): DownloadArtifactRef {
            val json = JSONObject(raw)
            require(json.getInt("version") == 1)
            return DownloadArtifactRef(
                DownloadArtifactKind.valueOf(json.getString("kind")),
                json.getString("reference"),
                json.getString("displayName"),
                json.getString("mimeType"),
            )
        }
    }
}

enum class DownloadArtifactAvailability {
    AVAILABLE, MISSING, PERMISSION_REQUIRED, VOLUME_UNAVAILABLE, UNREADABLE, UNKNOWN,
}

data class DownloadArtifactStat(
    val availability: DownloadArtifactAvailability,
    val size: Long? = null,
    val displayName: String? = null,
)

object DownloadStorageNames {
    fun requireSafe(name: String): String {
        require(name.isNotBlank() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.isISOControl() } &&
            !name.endsWith('.') && !name.endsWith(' ')) { "文件名不合法" }
        return name
    }

    /** Leave room for the extension, collision suffix and intermediate sidecar names. */
    fun fitBasename(value: String, maxBytes: Int = 180): String {
        require(maxBytes > 0)
        var index = 0
        var bytes = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val chars = Character.charCount(codePoint)
            val count = value.substring(index, index + chars).toByteArray(Charsets.UTF_8).size
            if (bytes + count > maxBytes) break
            bytes += count
            index += chars
        }
        return value.substring(0, index).trim().trimEnd('.').trimEnd().ifBlank { "music" }
    }

    /** Only direct, canonical children; do not follow an existing symlink. */
    fun directChild(root: File, name: String): File {
        requireSafe(name)
        val canonicalRoot = root.canonicalFile
        val child = File(canonicalRoot, name)
        require(child.canonicalFile == child && child.parentFile == canonicalRoot &&
            !java.nio.file.Files.isSymbolicLink(child.toPath())) { "目标文件越界" }
        return child
    }
}
