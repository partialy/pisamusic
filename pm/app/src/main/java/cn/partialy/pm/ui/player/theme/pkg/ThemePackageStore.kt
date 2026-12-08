package cn.partialy.pm.ui.player.theme.pkg

import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * 本地在线主题包磁盘仓库（纯 JVM 可测）：
 * - 目录结构：
 *   - `<rootDir>/catalog-cache.json`：远端目录缓存（离线浏览）
 *   - `<rootDir>/installed-index.json`：已安装在线主题包索引
 *   - `<rootDir>/packages/<themeId>/v<version>/`：不可变版本化解压目录
 *   - `<rootDir>/staging/<uuid>/`：临时下载与解压工作区
 * - 安装/升级采用「staging 校验 -> 原子切换目录 -> 原子写索引 -> 清理旧版本」保证崩溃安全
 */
class ThemePackageStore(
    private val rootDir: File,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val catalogCacheFile: File get() = File(rootDir, "catalog-cache.json")
    private val installedIndexFile: File get() = File(rootDir, "installed-index.json")
    private val packagesDir: File get() = File(rootDir, "packages")
    private val stagingRootDir: File get() = File(rootDir, "staging")

    fun createStagingWorkspace(): File {
        stagingRootDir.mkdirs()
        return File(stagingRootDir, UUID.randomUUID().toString().replace("-", "")).apply { mkdirs() }
    }

    fun readCatalogCache(): RemoteThemeCatalogResponse? = synchronized(lock) {
        if (!catalogCacheFile.isFile) return null
        runCatching {
            json.decodeFromString<RemoteThemeCatalogResponse>(catalogCacheFile.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun writeCatalogCache(catalog: RemoteThemeCatalogResponse) = synchronized(lock) {
        rootDir.mkdirs()
        writeAtomically(catalogCacheFile, json.encodeToString(catalog))
    }

    fun readInstalledRecords(): List<InstalledThemeRecord> = synchronized(lock) {
        if (!installedIndexFile.isFile) return emptyList()
        val parsed = runCatching {
            json.decodeFromString<InstalledThemeIndex>(installedIndexFile.readText(Charsets.UTF_8))
        }.getOrNull() ?: return emptyList()
        parsed.packages.filter { record ->
            ThemePackageValidator.isSafeThemeId(record.id) &&
                File(File(packagesDir, record.id), record.dirName).isDirectory
        }
    }

    fun findInstalledRecord(themeId: String): InstalledThemeRecord? =
        readInstalledRecords().firstOrNull { it.id == themeId }

    fun loadInstalledDefinitions(): List<PlayerThemeDefinition> = synchronized(lock) {
        readInstalledRecords().mapNotNull { record ->
            val dir = File(File(packagesDir, record.id), record.dirName)
            when (val res = ThemePackageValidator.validateExtractedDirectory(dir, expectedThemeId = record.id)) {
                is ThemePackageValidator.ValidationResult.Valid -> res.definition
                is ThemePackageValidator.ValidationResult.Invalid -> null
            }
        }
    }

    /**
     * 校验并原子安装/升级一个 ZIP 主题包。
     */
    fun installFromZip(
        zipFile: File,
        expectedThemeId: String,
        expectedVersion: Int,
        expectedSha256: String?,
    ): Result<PlayerThemeDefinition> {
        val workspace = createStagingWorkspace()
        val extractDir = File(workspace, "extracted")
        return try {
            val validation = ThemePackageValidator.verifyAndExtract(
                zipFile = zipFile,
                stagingDir = extractDir,
                expectedThemeId = expectedThemeId,
                expectedSha256 = expectedSha256,
            )
            when (validation) {
                is ThemePackageValidator.ValidationResult.Invalid -> {
                    Result.failure(IllegalArgumentException(validation.reason))
                }
                is ThemePackageValidator.ValidationResult.Valid -> {
                    val actualSha = ThemePackageValidator.sha256Hex(zipFile)
                    require(expectedVersion > 0 && expectedVersion == validation.definition.version) { "主题包版本与目录不一致" }
                    val version = expectedVersion
                    val dirName = "v$version"

                    val installedDef = synchronized(lock) {
                        val previous = findInstalledRecord(expectedThemeId)
                        require(previous == null || previous.version <= version) { "不允许自动降级主题包" }
                        if (previous?.version == version) {
                            require(previous.sha256.equals(actualSha, ignoreCase = true)) { "同版本主题包内容不可变" }
                            return@synchronized loadInstalledDefinitions().firstOrNull { it.id == expectedThemeId }
                                ?: error("已安装主题包损坏，请卸载后重新安装")
                        }
                        val themeDir = File(packagesDir, expectedThemeId).apply { mkdirs() }
                        val targetVersionDir = File(themeDir, dirName)
                        if (targetVersionDir.exists()) {
                            targetVersionDir.deleteRecursively()
                        }
                        moveDirectory(extractDir, targetVersionDir)

                        val record = InstalledThemeRecord(
                            id = expectedThemeId,
                            version = version,
                            installedAtMs = clockMs(),
                            sizeBytes = validation.extractedBytes.coerceAtLeast(zipFile.length()),
                            sha256 = actualSha,
                            dirName = dirName,
                        )
                        val existing = readInstalledRecords().filterNot { it.id == expectedThemeId }
                        val nextIndex = InstalledThemeIndex(packages = existing + record)
                        rootDir.mkdirs()
                        writeAtomically(installedIndexFile, json.encodeToString(nextIndex))

                        // 清理同主题的旧版本目录
                        themeDir.listFiles()?.forEach { child ->
                            if (child.name != dirName) {
                                child.deleteRecursively()
                            }
                        }

                        validation.definition.copy(
                            version = version,
                            assetRootPath = targetVersionDir.canonicalPath,
                        )
                    }
                    Result.success(installedDef)
                }
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            workspace.deleteRecursively()
        }
    }

    /**
     * 卸载指定在线主题包并清理磁盘目录。
     */
    fun uninstall(themeId: String): Boolean = synchronized(lock) {
        if (!ThemePackageValidator.isSafeThemeId(themeId)) return false
        val current = readInstalledRecords()
        val remaining = current.filterNot { it.id == themeId }
        val removedFromIndex = remaining.size != current.size
        if (removedFromIndex) {
            rootDir.mkdirs()
            writeAtomically(installedIndexFile, json.encodeToString(InstalledThemeIndex(packages = remaining)))
        }
        val themeDir = File(packagesDir, themeId)
        val removedFiles = if (themeDir.exists()) themeDir.deleteRecursively() else false
        removedFromIndex || removedFiles
    }

    fun totalInstalledBytes(): Long =
        readInstalledRecords().sumOf { it.sizeBytes.coerceAtLeast(0L) }

    fun cleanupStaleStaging() {
        if (stagingRootDir.isDirectory) {
            stagingRootDir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun writeAtomically(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun moveDirectory(source: File, target: File) {
        if (source.renameTo(target)) return
        if (!source.copyRecursively(target, overwrite = true)) {
            throw IOException("无法复制主题包目录至 ${target.absolutePath}")
        }
        source.deleteRecursively()
    }

    companion object {
        const val ROOT_DIR_REL = "player-themes"
    }
}
