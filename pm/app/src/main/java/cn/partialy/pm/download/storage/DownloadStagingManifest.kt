package cn.partialy.pm.download.storage

import android.content.Context
import cn.partialy.pm.download.AudioMetadataVerifier
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Work files stay inside an app-owned per-task directory, not the public destination. */
object DownloadStaging {
    fun directory(context: Context, taskId: String): File {
        require(UUID.fromString(taskId).toString() == taskId) { "下载任务标识不合法" }
        val app = context.applicationContext
        for (base in listOfNotNull(app.getExternalFilesDir(null), app.filesDir).distinct()) {
            val result = runCatching {
                val root = DownloadStorageNames.directChild(base, "download_tasks")
                check(root.isDirectory || root.mkdirs())
                val dir = DownloadStorageNames.directChild(root, taskId)
                check(dir.isDirectory || dir.mkdir())
                check(dir.canWrite())
                val noMedia = DownloadStorageNames.directChild(dir, ".nomedia")
                if (!noMedia.isFile) check(noMedia.createNewFile())
                dir
            }.getOrNull()
            if (result != null) return result
        }
        error("无法创建下载临时目录")
    }

    fun requireOwnedDirectory(context: Context, taskId: String, directory: File): File {
        require(UUID.fromString(taskId).toString() == taskId)
        val roots = listOfNotNull(context.getExternalFilesDir(null), context.filesDir).map {
            DownloadStorageNames.directChild(it, "download_tasks")
        }
        val canonical = directory.canonicalFile
        require(directory.absoluteFile == canonical && canonical.name == taskId &&
            roots.any { it == canonical.parentFile }) { "下载临时目录越界" }
        return canonical
    }
}

data class StagedDownloadArtifact(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val sha256: String,
) {
    init {
        DownloadStorageNames.requireSafe(fileName)
        require(size > 0 && sha256.matches(Regex("[0-9a-f]{64}")))
    }

    fun verifiedFile(directory: File): File {
        val file = DownloadStorageNames.directChild(directory, fileName)
        require(Files.isRegularFile(file.toPath()) && file.length() == size) { "下载临时文件不完整" }
        check(DownloadArtifactDigest.read(file.inputStream()) == DownloadArtifactDigest.Value(size, sha256)) { "下载临时文件校验失败" }
        return file
    }

    internal fun json() = JSONObject().apply {
        put("id", id)
        put("fileName", fileName)
        put("mimeType", mimeType)
        put("size", size)
        put("sha256", sha256)
    }

    companion object {
        internal fun decode(value: JSONObject) = StagedDownloadArtifact(
            value.getString("id"), value.getString("fileName"), value.getString("mimeType"),
            value.getLong("size"), value.getString("sha256"),
        )
    }
}

data class DownloadStagingManifest(
    val audio: StagedDownloadArtifact,
    val sidecars: List<StagedDownloadArtifact>,
    val wordLyricText: String? = null,
    val wordLyricExtension: String? = null,
) {
    init {
        require(audio.id == "audio")
        require(sidecars.all { it.id.startsWith("lyric:") })
        require((sidecars + audio).map { it.id }.distinct().size == sidecars.size + 1)
    }

    fun encode(): String = JSONObject().apply {
        put("version", 1)
        put("audio", audio.json())
        put("sidecars", JSONArray(sidecars.map { it.json() }))
        put("wordLyricText", wordLyricText)
        put("wordLyricExtension", wordLyricExtension)
    }.toString()

    companion object {
        fun decode(raw: String): DownloadStagingManifest {
            val json = JSONObject(raw)
            require(json.getInt("version") == 1)
            val sidecars = json.getJSONArray("sidecars")
            return DownloadStagingManifest(
                StagedDownloadArtifact.decode(json.getJSONObject("audio")),
                List(sidecars.length()) { StagedDownloadArtifact.decode(sidecars.getJSONObject(it)) },
                json.optString("wordLyricText").takeIf { !json.isNull("wordLyricText") && it.isNotBlank() },
                json.optString("wordLyricExtension").takeIf { !json.isNull("wordLyricExtension") && it in setOf("krc", "yrc") },
            )
        }

        fun capture(directory: File, audio: File, sidecars: List<File>): DownloadStagingManifest {
            fun captureOne(file: File, id: String, mime: String): StagedDownloadArtifact {
                val verified = DownloadStorageNames.directChild(directory, file.name)
                require(file.absoluteFile == verified && verified.isFile) { "产物不属于下载任务" }
                val digest = DownloadArtifactDigest.read(verified.inputStream())
                return StagedDownloadArtifact(id, verified.name, mime, digest.size, digest.sha256)
            }
            val audioMime = when (audio.extension.lowercase()) {
                "mp3" -> "audio/mpeg"
                "flac" -> "audio/flac"
                "m4a" -> "audio/mp4"
                "aac" -> "audio/aac"
                "ogg", "opus" -> "audio/ogg"
                "wav" -> "audio/wav"
                "wma" -> "audio/x-ms-wma"
                "ape" -> "audio/x-ape"
                "aiff", "aif" -> "audio/aiff"
                else -> "application/octet-stream"
            }
            val audioArtifact = captureOne(audio, "audio", audioMime)
            check(AudioMetadataVerifier.isReadable(audio)) { "音频文件无法读取" }
            val lyricArtifacts = sidecars.distinct().map {
                val extension = it.extension.lowercase()
                require(extension in setOf("lrc", "krc", "yrc", "txt") && it.nameWithoutExtension == audio.nameWithoutExtension) { "歌词文件名称不匹配" }
                // Unknown lyric suffixes must not acquire an automatic .txt extension.
                captureOne(it, "lyric:$extension", if (extension == "txt") "text/plain" else "application/octet-stream")
            }
            return DownloadStagingManifest(audioArtifact, lyricArtifacts)
        }
    }
}
