package cn.partialy.pm.ui.player.theme.pkg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import cn.partialy.pm.ui.player.theme.settings.ThemePosterDrawable
import cn.partialy.pm.ui.player.theme.settings.ThemeSettingsUiKit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 导出只包含声明式配置、可移植资源和静态预览，不包含账号或本机路径。 */
internal object ThemePackageExporter {
    private val json = Json { encodeDefaults = true; prettyPrint = true }
    private val extensions = setOf("png", "webp", "jpg", "jpeg", "svg")
    fun suggestedId(entry: CustomThemeEntry): String = "pm-" + MessageDigest.getInstance("SHA-256")
        .digest(entry.id.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun create(context: Context, entry: CustomThemeEntry, id: String, version: Int): File {
        require(ThemePackageValidator.isSafeThemeId(id) && version > 0) { "主题 ID 或版本号非法" }
        val dir = File(context.cacheDir, "theme-exports").apply { mkdirs() }
        val output = File.createTempFile("theme-", ".zip", dir)
        val roots = ThemeConfigRepository.registry(context).allThemeDefinitions().mapNotNull { it.assetRootPath }.distinct()
        val cfg = entry.config.normalized()
        var total = 0L
        var count = 0
        try {
            ZipOutputStream(output.outputStream().buffered()).use { zip ->
                fun add(path: String, data: ByteArray): String {
                    total += data.size
                    require(total <= ThemePackageValidator.MAX_UNCOMPRESSED_BYTES && ++count <= ThemePackageValidator.MAX_ENTRY_COUNT) { "主题资源超出大小或数量限制" }
                    zip.putNextEntry(ZipEntry(path).apply { time = 0L })
                    zip.write(data)
                    zip.closeEntry()
                    return path
                }
                fun read(input: InputStream): ByteArray = input.use {
                    val data = it.readBytesLimited()
                    require(data.isNotEmpty()) { "主题资源为空" }
                    data
                }
                fun asset(ref: String?, label: String): String? {
                    if (ref.isNullOrBlank()) return null
                    require(cn.partialy.pm.ui.player.theme.settings.ThemeThumbnailResolver.isSafeRelativePath(ref)) { "资源路径非法" }
                    val ext = ref.substringAfterLast('.').lowercase(Locale.US)
                    require(ext in extensions) { "资源格式不支持" }
                    val candidates = roots.mapNotNull { root ->
                        if (File(root).isAbsolute) {
                            val parent = File(root).canonicalFile
                            val file = File(parent, ref).canonicalFile
                            val packages = File(context.filesDir, "player-themes/packages").canonicalPath + File.separator
                            if (parent.path.startsWith(packages) && file.path.startsWith(parent.path + File.separator) && file.isFile) read(file.inputStream()) else null
                        } else if (root.startsWith("player-themes/") && !root.contains("..")) {
                            runCatching { context.assets.open("$root/$ref") }.getOrNull()?.let(::read)
                        } else null
                    }
                    val bytes = candidates.firstOrNull() ?: error("引用的主题资源不存在：$ref")
                    require(candidates.all { it.contentEquals(bytes) }) { "存在同名但内容不同的主题资源：$ref" }
                    return add("assets/$label.$ext", bytes)
                }
                val photo = cfg.background.imageUri?.takeIf { it.isNotBlank() &&
                    cfg.background.rendererId in setOf("image", "custom-photo") }
                val backgroundAsset = if (photo != null) {
                    val name = ThemeSettingsUiKit.extractUserBgFileName(photo) ?: error("背景图片路径非法")
                    val parent = File(context.filesDir, "player-themes/user-bg").canonicalFile
                    val file = File(parent, name).canonicalFile
                    require(file.path.startsWith(parent.path + File.separator) && file.isFile) { "背景图片不存在" }
                    add("assets/background.webp", read(file.inputStream()))
                } else if (cfg.background.rendererId in setOf("image", "custom-photo")) asset(cfg.background.imageAsset, "background") else null
                val frame = cfg.coverStage.frameAsset ?: cfg.coverStage.vinylFrame.takeIf { it != "none" }?.let { "assets/frames/$it.svg" }
                val portable = cfg.copy(
                    background = cfg.background.copy(imageUri = null, imageAsset = backgroundAsset),
                    particles = cfg.particles.copy(spriteAsset = asset(cfg.particles.spriteAsset, "particle")),
                    coverStage = cfg.coverStage.copy(frameAsset = asset(frame, "frame")),
                    progress = cfg.progress.copy(thumbAsset = asset(cfg.progress.thumbAsset, "thumb")),
                    buttons = cfg.buttons.copy(iconAssets = cfg.buttons.iconAssets.entries.sortedBy { it.key }.mapIndexed { index, (key, ref) ->
                        key to requireNotNull(asset(ref, "icon-$index"))
                    }.toMap()),
                )
                val bitmap = Bitmap.createBitmap(270, 480, Bitmap.Config.ARGB_8888)
                try {
                    ThemePosterDrawable(cfg).apply { setBounds(0, 0, bitmap.width, bitmap.height); draw(Canvas(bitmap)) }
                    val preview = java.io.ByteArrayOutputStream()
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, preview))
                    add("preview.png", preview.toByteArray())
                } finally { bitmap.recycle() }
                val definition = PlayerThemeDefinition(
                    id = id, name = entry.name, source = ThemeSource.REMOTE.id,
                    version = version, minAppVersionCode = BuildConfig.VERSION_CODE,
                    surfaceTone = portable.surfaceTone, config = portable, thumbnailAsset = "preview.png",
                )
                add("theme.json", json.encodeToString(definition).toByteArray(Charsets.UTF_8))
            }
            require(output.length() <= ThemePackageValidator.MAX_ZIP_BYTES) { "主题包压缩后超过 12MB" }
            val checkDir = File(dir, output.nameWithoutExtension + "-check")
            try {
                val result = ThemePackageValidator.verifyAndExtract(output, checkDir, id, ThemePackageValidator.sha256Hex(output))
                require(result is ThemePackageValidator.ValidationResult.Valid) {
                    (result as? ThemePackageValidator.ValidationResult.Invalid)?.reason ?: "导出主题包校验失败"
                }
            } finally { checkDir.deleteRecursively() }
            return output
        } catch (t: Throwable) { output.delete(); throw t }
    }

    private fun InputStream.readBytesLimited(): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            require(output.size().toLong() + n <= ThemePackageValidator.MAX_UNCOMPRESSED_BYTES) { "主题资源过大" }
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }
}
