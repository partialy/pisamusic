package cn.partialy.pm.ui.mine

import android.content.Context
import cn.partialy.pm.R
import java.io.File

/** 自建歌单封面：`local_chill` 等；自定义图为 [LOCAL_FILE_PREFIX] + 绝对路径；网络加载失败时用 [fallbackCoverRes]。 */
object MinePlaylistCoverResolver {

    /** 与内置 `local_*` 模板区分，避免被当成 drawable key。 */
    const val LOCAL_FILE_PREFIX = "local_file:"

    fun isLocalFileCover(cover: String): Boolean = cover.trim().startsWith(LOCAL_FILE_PREFIX)

    fun localFileForCover(cover: String): File? {
        if (!isLocalFileCover(cover)) return null
        val f = File(cover.trim().removePrefix(LOCAL_FILE_PREFIX))
        return f.takeIf { it.isFile && it.exists() }
    }

    fun storageValueForAbsolutePath(absolutePath: String): String =
        LOCAL_FILE_PREFIX + File(absolutePath).absolutePath

    fun pendingNewCoverFile(context: Context): File =
        File(context.cacheDir, "local_playlist_cover_pending")

    fun persistedCoverFile(context: Context, playlistId: String): File {
        val dir = File(context.filesDir, "playlist_covers")
        dir.mkdirs()
        return File(dir, playlistId)
    }

    val fallbackCoverRes: Int = R.drawable.default_playlist_cover

    /** 历史内置封面标识仅保留读取兼容，统一显示默认封面。 */
    fun localTemplateRes(cover: String): Int? {
        val key = cover.trim().lowercase().removePrefix("preset:")
        return when (key) {
            "local_chill", "local_focus", "local_gaming", "local_jazz", "local_pop", "local_workout" -> defaultLocalCoverRes()
            else -> null
        }
    }

    /** 清理 App 私有目录内已不再被任何歌单引用的旧封面，不触碰外部图片文件。 */
    fun deletePersistedCoverIfUnused(context: Context, cover: String, referenced: Collection<String>) {
        if (!isLocalFileCover(cover)) return
        val directory = File(context.filesDir, "playlist_covers").canonicalFile
        val file = runCatching { File(cover.trim().removePrefix(LOCAL_FILE_PREFIX)).canonicalFile }.getOrNull()
            ?: return
        if (file.parentFile != directory) return
        if (referenced.any { other ->
                isLocalFileCover(other) && runCatching {
                    File(other.trim().removePrefix(LOCAL_FILE_PREFIX)).canonicalFile == file
                }.getOrDefault(false)
            }) return
        file.delete()
    }

    internal fun privateFallback(context: Context, remoteUrl: String): File? {
        val account=cn.partialy.pm.network.auth.AccountSessionStore.read(context).user.id
        if(account.isBlank()) return null
        return cn.partialy.pm.playlistcover.PlaylistCoverStore(context).privateFallback(account,remoteUrl)?.let(::localFileForCover)
    }

    /** 无有效封面时按当前深浅色主题显示默认音乐封面。 */
    fun defaultLocalCoverRes(): Int = R.drawable.default_playlist_cover
}
