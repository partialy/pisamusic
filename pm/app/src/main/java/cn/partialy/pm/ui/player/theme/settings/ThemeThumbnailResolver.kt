package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import java.io.File

internal object ThemeThumbnailResolver {
    private const val DEFAULT_ASSET = "assets/preview.webp"

    fun isSafeRelativePath(path: String): Boolean =
        path.isNotBlank() && !path.startsWith("/") && !path.contains(':') &&
            !path.contains('\\') && path.split('/').all { it.isNotBlank() && it != "." && it != ".." } &&
            path.substringAfterLast('.').lowercase() in setOf("webp", "png", "jpg", "jpeg")

    fun candidates(context: Context, definition: PlayerThemeDefinition?, remoteUrl: String? = null): List<Any> = buildList {
        val root = definition?.assetRootPath
        if (root != null) {
            listOfNotNull(definition.thumbnailAsset, DEFAULT_ASSET).distinct().forEach { relative ->
                if (isSafeRelativePath(relative)) {
                    resolveLocal(context, root, relative)?.let { add(it) }
                }
            }
        }
        remoteUrl?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { add(it) }
    }

    fun classic(context: Context, style: ClassicBackgroundStyle): List<Any> =
        listOfNotNull(resolveLocal(context, "player-themes/classic", "${style.id}.webp"))

    private fun resolveLocal(context: Context, root: String, relative: String): Any? = runCatching {
        val directory = File(root)
        if (directory.isAbsolute) {
            val canonicalRoot = directory.canonicalFile
            val target = File(canonicalRoot, relative).canonicalFile
            target.takeIf { it.path.startsWith(canonicalRoot.path + File.separator) && it.isFile }
        } else {
            val assetPath = "$root/$relative"
            context.assets.open(assetPath).use { }
            "file:///android_asset/$assetPath"
        }
    }.getOrNull()
}
