package cn.partialy.pm.ui.player.theme.pkg

import cn.partialy.pm.BuildConfig
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.PlayerThemePreset
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * 在线主题包安全与完整性校验器（纯 JVM 可测）：
 * 1. SHA-256 摘要校验（防篡改/传输损坏）
 * 2. ZIP 体积/总解压体积/文件数量硬上限（防 ZIP Bomb）
 * 3. 路径规范化校验（严防 ZIP Slip 越界写入）
 * 4. 严格文件后缀白名单（仅允许 .json / .svg / .png / .webp / .jpg / .jpeg，杜绝可执行代码）
 * 5. theme.json Schema、引擎版本、受信任 rendererId 与引用资产存在性校验
 */
object ThemePackageValidator {

    const val MAX_ZIP_BYTES = 12L * 1024L * 1024L
    const val MAX_UNCOMPRESSED_BYTES = 24L * 1024L * 1024L
    const val MAX_ENTRY_COUNT = 128

    private val ALLOWED_EXTENSIONS = setOf("json", "svg", "png", "webp", "jpg", "jpeg")
    private val SAFE_THEME_ID_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,47}$")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    sealed class ValidationResult {
        data class Valid(
            val definition: PlayerThemeDefinition,
            val extractedBytes: Long,
        ) : ValidationResult()

        data class Invalid(val reason: String) : ValidationResult()
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        BufferedInputStream(FileInputStream(file)).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun isSafeThemeId(themeId: String): Boolean =
        themeId.isNotEmpty() &&
            !ThemeIds.isCustomThemeId(themeId) &&
            SAFE_THEME_ID_REGEX.matches(themeId)

    /**
     * 校验 ZIP 文件、安全解压至 stagingDir，并验证 theme.json 与全部引用资产。
     */
    fun verifyAndExtract(
        zipFile: File,
        stagingDir: File,
        expectedThemeId: String,
        expectedSha256: String?,
    ): ValidationResult {
        if (!isSafeThemeId(expectedThemeId)) {
            return ValidationResult.Invalid("非法主题 ID: $expectedThemeId")
        }
        if (!zipFile.isFile) {
            return ValidationResult.Invalid("主题包文件不存在")
        }
        val zipSize = zipFile.length()
        if (zipSize <= 0L || zipSize > MAX_ZIP_BYTES) {
            return ValidationResult.Invalid("主题包大小超出限制")
        }
        val normalizedExpectedSha = expectedSha256?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalizedExpectedSha.isNotEmpty()) {
            val actualSha = sha256Hex(zipFile)
            if (actualSha != normalizedExpectedSha) {
                return ValidationResult.Invalid("主题包 SHA-256 校验失败")
            }
        }

        if (!stagingDir.exists() && !stagingDir.mkdirs()) {
            return ValidationResult.Invalid("无法创建解压工作目录")
        }
        val canonicalRoot = runCatching { stagingDir.canonicalFile }.getOrNull()
            ?: return ValidationResult.Invalid("无法解析工作目录路径")
        val canonicalRootPrefix = canonicalRoot.path + File.separator

        var entryCount = 0
        var totalExtractedBytes = 0L
        val seenPaths = mutableSetOf<String>()
        val buffer = ByteArray(16 * 1024)

        try {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_ENTRY_COUNT) {
                        return ValidationResult.Invalid("主题包文件数量超出上限")
                    }

                    val rawName = entry.name.replace('\\', '/')
                    if (rawName.isBlank() || rawName.startsWith("/") || rawName.contains("..") || rawName.contains(":")) {
                        return ValidationResult.Invalid("检测到非法路径条目: $rawName")
                    }

                    if (!seenPaths.add(rawName.trimEnd('/').lowercase(Locale.US))) {
                        return ValidationResult.Invalid("主题包存在重复路径")
                    }
                    val targetFile = File(canonicalRoot, rawName)
                    val canonicalTarget = targetFile.canonicalFile
                    if (!canonicalTarget.path.startsWith(canonicalRootPrefix)) {
                        return ValidationResult.Invalid("检测到越界解压路径: $rawName")
                    }

                    if (entry.isDirectory) {
                        canonicalTarget.mkdirs()
                    } else {
                        val ext = canonicalTarget.extension.lowercase(Locale.US)
                        if (ext !in ALLOWED_EXTENSIONS) {
                            return ValidationResult.Invalid("包含不允许的文件类型: .$ext")
                        }
                        canonicalTarget.parentFile?.mkdirs()
                        FileOutputStream(canonicalTarget).use { out ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                totalExtractedBytes += read
                                if (totalExtractedBytes > MAX_UNCOMPRESSED_BYTES) {
                                    return ValidationResult.Invalid("解压后体积超出安全上限")
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        } catch (t: Throwable) {
            return ValidationResult.Invalid("ZIP 解压失败: ${t.message ?: t.javaClass.simpleName}")
        }

        val definitionResult = validateExtractedDirectory(canonicalRoot, expectedThemeId)
        return when (definitionResult) {
            is ValidationResult.Valid -> ValidationResult.Valid(definitionResult.definition, totalExtractedBytes)
            is ValidationResult.Invalid -> definitionResult
        }
    }

    /**
     * 对已解压目录执行 theme.json 结构、受信任渲染器与资产存在性校验。
     */
    fun validateExtractedDirectory(
        packageDir: File,
        expectedThemeId: String? = null,
    ): ValidationResult {
        val themeJsonFile = File(packageDir, "theme.json")
        if (!themeJsonFile.isFile) {
            return ValidationResult.Invalid("主题包缺少 theme.json")
        }
        val rawJson = runCatching { themeJsonFile.readText(Charsets.UTF_8) }.getOrNull()
            ?: return ValidationResult.Invalid("无法读取 theme.json")
        val rawDef = runCatching { json.decodeFromString<PlayerThemeDefinition>(rawJson) }.getOrNull()
            ?: return ValidationResult.Invalid("theme.json 格式非法")

        if (rawDef.schemaVersion != 1 || rawDef.version < 1 || rawDef.minEngineVersion < 1 ||
            rawDef.minAppVersionCode !in 1..BuildConfig.VERSION_CODE ||
            !rawDef.config.background.imageUri.isNullOrBlank() || !rawDef.assetRootPath.isNullOrBlank()) {
            return ValidationResult.Invalid("主题包协议、客户端版本或本地资源路径非法")
        }
        val cleanId = rawDef.id.trim()
        if (!isSafeThemeId(cleanId)) {
            return ValidationResult.Invalid("theme.json 包含非法 id: $cleanId")
        }
        if (expectedThemeId != null && cleanId != expectedThemeId) {
            return ValidationResult.Invalid("theme.json id($cleanId) 与目录声明($expectedThemeId)不匹配")
        }
        if (rawDef.minEngineVersion > ThemeIds.ENGINE_VERSION) {
            return ValidationResult.Invalid("需要更高版本的客户端渲染引擎 (minEngineVersion=${rawDef.minEngineVersion})")
        }

        val rawBgRenderer = rawDef.config.background.rendererId.trim().lowercase(Locale.US)
        if (rawBgRenderer !in ThemeIds.TRUSTED_BACKGROUND_RENDERERS &&
            rawBgRenderer != "cover-flow" &&
            rawBgRenderer != "cover-blur"
        ) {
            return ValidationResult.Invalid("不受信任的背景渲染器: $rawBgRenderer")
        }
        val rawProgressRenderer = rawDef.config.progress.rendererId.trim().lowercase(Locale.US)
        if (rawProgressRenderer !in ThemeIds.TRUSTED_PROGRESS_RENDERERS) {
            return ValidationResult.Invalid("不受信任的进度条渲染器: $rawProgressRenderer")
        }

        if (rawDef.thumbnailAsset != null && !cn.partialy.pm.ui.player.theme.settings.ThemeThumbnailResolver.isSafeRelativePath(rawDef.thumbnailAsset.trim())) {
            return ValidationResult.Invalid("非法主题缩略图路径")
        }
        val normalizedDef = rawDef.normalized()
        // 校验全部显式声明的本地相对资产是否存在且不越界
        val referencedAssets = buildList {
            normalizedDef.config.background.imageAsset?.let(::add)
            normalizedDef.config.particles.spriteAsset?.let(::add)
            normalizedDef.config.coverStage.frameAsset?.let(::add)
            normalizedDef.config.progress.thumbAsset?.let(::add)
            addAll(normalizedDef.config.buttons.iconAssets.values)
        }
        val canonicalRoot = runCatching { packageDir.canonicalFile }.getOrNull()
            ?: return ValidationResult.Invalid("无法解析主题包目录")
        val rootPrefix = canonicalRoot.path + File.separator
        for (relPath in referencedAssets) {
            val cleanRel = relPath.trim()
            if (cleanRel.isEmpty() || cleanRel.startsWith("/") || cleanRel.contains("\\") || cleanRel.contains("..") || cleanRel.contains(":")) {
                return ValidationResult.Invalid("资产路径非法: $relPath")
            }
            val assetFile = File(canonicalRoot, cleanRel).canonicalFile
            if (!assetFile.path.startsWith(rootPrefix) || !assetFile.isFile) {
                return ValidationResult.Invalid("引用的资产文件不存在: $relPath")
            }
        }

        // 合并可选 presets/*.json
        val externalPresets = loadExternalPresets(File(canonicalRoot, "presets"))
        val mergedPresets = mergePresets(normalizedDef.presets, externalPresets)

        val finalDef = normalizedDef.copy(
            source = ThemeSource.REMOTE.id,
            presets = mergedPresets,
            assetRootPath = canonicalRoot.absolutePath,
        )
        return ValidationResult.Valid(finalDef, extractedBytes = 0L)
    }

    private fun loadExternalPresets(presetsDir: File): List<PlayerThemePreset> {
        if (!presetsDir.isDirectory) return emptyList()
        return presetsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.mapNotNull { file ->
                runCatching {
                    json.decodeFromString<PlayerThemePreset>(file.readText(Charsets.UTF_8)).normalized()
                }.getOrNull()
            }
            .orEmpty()
    }

    private fun mergePresets(
        inlinePresets: List<PlayerThemePreset>,
        externalPresets: List<PlayerThemePreset>,
    ): List<PlayerThemePreset> {
        if (externalPresets.isEmpty()) return inlinePresets
        val byId = linkedMapOf<String, PlayerThemePreset>()
        inlinePresets.forEach { byId[it.id] = it }
        externalPresets.forEach { byId[it.id] = it }
        return byId.values.toList()
    }
}
