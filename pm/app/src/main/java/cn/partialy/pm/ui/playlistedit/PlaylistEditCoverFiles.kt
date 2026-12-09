package cn.partialy.pm.ui.playlistedit

import android.content.Context
import cn.partialy.pm.ui.imageupload.ImageUploadController
import android.net.Uri
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import java.io.File
import java.util.UUID

/** 编辑会话仅使用独立临时文件，提交时再生成新文件，始终不覆盖原封面。 */
internal class PlaylistEditCoverFiles(private val context: Context) {
    private val pendingDirectory = File(context.cacheDir, "playlist_edit_covers")
    private val persistentDirectory = File(context.filesDir, "playlist_covers")

    fun normalize(uri: Uri): String {
        pendingDirectory.mkdirs()
        val output = File(pendingDirectory, "${UUID.randomUUID()}.jpg")
        try {
            val encoded = ImageUploadController.encode(
                ImageUploadController.sourceFromUri(context, uri), ImageUploadController.Policy.PLAYLIST_COVER,
            )
            output.writeBytes(encoded)
            return MinePlaylistCoverResolver.storageValueForAbsolutePath(output.absolutePath)
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }

    fun persist(cover: String): File? {
        val pending = ownedFile(cover, pendingDirectory) ?: return null
        check(pending.isFile) { "封面临时文件已失效" }
        persistentDirectory.mkdirs()
        val output = File(persistentDirectory, "${UUID.randomUUID()}.jpg")
        try {
            pending.copyTo(output, overwrite = false)
            return output
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }

    fun deleteTemporary(cover: String) {
        ownedFile(cover, pendingDirectory)?.delete()
    }

    fun deletePersistentIfUnused(cover: String, referencedCovers: Collection<String>) {
        val file = ownedFile(cover, persistentDirectory) ?: return
        if (referencedCovers.any { other ->
            MinePlaylistCoverResolver.isLocalFileCover(other) &&
                runCatching { File(other.removePrefix(MinePlaylistCoverResolver.LOCAL_FILE_PREFIX)).canonicalFile == file }.getOrDefault(false)
        }) return
        file.delete()
    }

    private fun ownedFile(cover: String, directory: File): File? {
        if (!MinePlaylistCoverResolver.isLocalFileCover(cover)) return null
        return runCatching {
            File(cover.trim().removePrefix(MinePlaylistCoverResolver.LOCAL_FILE_PREFIX)).canonicalFile
                .takeIf { it.parentFile == directory.canonicalFile }
        }.getOrNull()
    }
}
