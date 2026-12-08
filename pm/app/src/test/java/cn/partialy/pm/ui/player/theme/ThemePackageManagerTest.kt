package cn.partialy.pm.ui.player.theme

import cn.partialy.pm.ui.player.theme.data.BuiltinThemeCatalog
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.ThemeBackgroundSpec
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import cn.partialy.pm.ui.player.theme.pkg.InstalledThemeRecord
import cn.partialy.pm.ui.player.theme.pkg.RemoteThemeCatalogItem
import cn.partialy.pm.ui.player.theme.pkg.RemoteThemeCatalogResponse
import cn.partialy.pm.ui.player.theme.pkg.RemoteThemeCategoryDto
import cn.partialy.pm.ui.player.theme.pkg.ThemeCatalogMerger
import cn.partialy.pm.ui.player.theme.pkg.ThemeCatalogState
import cn.partialy.pm.ui.player.theme.pkg.ThemePackageStore
import cn.partialy.pm.ui.player.theme.pkg.ThemePackageValidator
import cn.partialy.pm.ui.player.theme.settings.StoreCategoryOption
import cn.partialy.pm.ui.player.theme.settings.StoreThemeInstallStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ThemePackageManagerTest {

    private val json = Json { encodeDefaults = true }

    private fun buildZip(destZip: File, entries: Map<String, ByteArray>): File {
        ZipOutputStream(FileOutputStream(destZip)).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return destZip
    }

    private fun sampleThemeDef(
        id: String = "sakura-rain",
        version: Int = 1,
        minEngineVersion: Int = ThemeIds.ENGINE_VERSION,
        bgRendererId: String = ThemeIds.BG_GRADIENT,
        progressRendererId: String = ThemeIds.PROGRESS_WATER,
        iconAssets: Map<String, String> = mapOf(ThemeIds.SLOT_PLAY to "assets/icons/play.svg"),
    ): PlayerThemeDefinition = PlayerThemeDefinition(
        id = id,
        name = "樱雨夜曲",
        description = "测试在线主题包",
        categoryId = "season",
        badgeText = "在线",
        source = ThemeSource.REMOTE.id,
        version = version,
        minEngineVersion = minEngineVersion,
        config = PlayerThemeConfigSpec(
            background = ThemeBackgroundSpec(rendererId = bgRendererId, colors = listOf("#1A1025", "#3B1C4A")),
            progress = ThemeProgressSpec(rendererId = progressRendererId),
            buttons = ThemeButtonsSpec(iconAssets = iconAssets),
        ),
    )

    @Test
    fun optionalThumbnailMayBeMissingButCannotEscapeThemeRoot() {
        val tempDir = Files.createTempDirectory("pm_theme_thumbnail").toFile()
        try {
            val def = sampleThemeDef(iconAssets = emptyMap())
            val theme = File(tempDir, "theme.json")
            theme.writeText(json.encodeToString(def.copy(thumbnailAsset = "assets/preview.webp")))
            assertTrue(ThemePackageValidator.validateExtractedDirectory(tempDir) is ThemePackageValidator.ValidationResult.Valid)
            for (path in listOf("../preview.webp", "/preview.webp", "file:///preview.webp", "assets/../preview.webp", "assets/preview.svg")) {
                theme.writeText(json.encodeToString(def.copy(thumbnailAsset = path)))
                assertTrue("Unsafe thumbnail: $path", ThemePackageValidator.validateExtractedDirectory(tempDir) is ThemePackageValidator.ValidationResult.Invalid)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun validatorAcceptsValidPackageAndRejectsTamperedOrUnsafeZips() {
        val tempDir = Files.createTempDirectory("pm_theme_pkg_val").toFile()
        try {
            val validDef = sampleThemeDef()
            val validZip = buildZip(
                File(tempDir, "valid.zip"),
                mapOf(
                    "theme.json" to json.encodeToString(validDef).toByteArray(Charsets.UTF_8),
                    "assets/icons/play.svg" to "<svg viewBox=\"0 0 24 24\"></svg>".toByteArray(Charsets.UTF_8),
                ),
            )
            val validSha = ThemePackageValidator.sha256Hex(validZip)

            // 1. 合法包通过校验
            val ok = ThemePackageValidator.verifyAndExtract(
                zipFile = validZip,
                stagingDir = File(tempDir, "stage_ok"),
                expectedThemeId = "sakura-rain",
                expectedSha256 = validSha,
            )
            assertTrue("Expected Valid, got $ok", ok is ThemePackageValidator.ValidationResult.Valid)
            val okValid = ok as ThemePackageValidator.ValidationResult.Valid
            assertEquals("sakura-rain", okValid.definition.id)
            assertEquals(ThemeSource.REMOTE, okValid.definition.themeSource)

            // 2. SHA-256 不匹配必须拦截
            val badSha = ThemePackageValidator.verifyAndExtract(
                zipFile = validZip,
                stagingDir = File(tempDir, "stage_sha"),
                expectedThemeId = "sakura-rain",
                expectedSha256 = "0".repeat(64),
            )
            assertTrue(badSha is ThemePackageValidator.ValidationResult.Invalid)

            // 3. ZIP Slip 越界路径必须拦截
            val slipZip = buildZip(
                File(tempDir, "slip.zip"),
                mapOf(
                    "../evil.json" to "{}".toByteArray(),
                    "theme.json" to json.encodeToString(validDef).toByteArray(),
                ),
            )
            val slipRes = ThemePackageValidator.verifyAndExtract(
                zipFile = slipZip,
                stagingDir = File(tempDir, "stage_slip"),
                expectedThemeId = "sakura-rain",
                expectedSha256 = null,
            )
            assertTrue(slipRes is ThemePackageValidator.ValidationResult.Invalid)

            // 4. 非白名单可执行文件 (.dex) 必须拦截
            val dexZip = buildZip(
                File(tempDir, "dex.zip"),
                mapOf(
                    "theme.json" to json.encodeToString(validDef).toByteArray(),
                    "classes.dex" to byteArrayOf(1, 2, 3),
                ),
            )
            val dexRes = ThemePackageValidator.verifyAndExtract(
                zipFile = dexZip,
                stagingDir = File(tempDir, "stage_dex"),
                expectedThemeId = "sakura-rain",
                expectedSha256 = null,
            )
            assertTrue(dexRes is ThemePackageValidator.ValidationResult.Invalid)

            // 5. 不受信任 rendererId 必须拦截
            val untrustedDef = sampleThemeDef(bgRendererId = "com.evil.ArbitraryRenderer")
            val untrustedZip = buildZip(
                File(tempDir, "untrusted.zip"),
                mapOf(
                    "theme.json" to json.encodeToString(untrustedDef).toByteArray(),
                    "assets/icons/play.svg" to "<svg/>".toByteArray(),
                ),
            )
            val untrustedRes = ThemePackageValidator.verifyAndExtract(
                zipFile = untrustedZip,
                stagingDir = File(tempDir, "stage_untrusted"),
                expectedThemeId = "sakura-rain",
                expectedSha256 = null,
            )
            assertTrue(untrustedRes is ThemePackageValidator.ValidationResult.Invalid)

            // 6. 引擎版本不兼容必须拦截
            val futureDef = sampleThemeDef(minEngineVersion = ThemeIds.ENGINE_VERSION + 2)
            val futureZip = buildZip(
                File(tempDir, "future.zip"),
                mapOf(
                    "theme.json" to json.encodeToString(futureDef).toByteArray(),
                    "assets/icons/play.svg" to "<svg/>".toByteArray(),
                ),
            )
            val futureRes = ThemePackageValidator.verifyAndExtract(
                zipFile = futureZip,
                stagingDir = File(tempDir, "stage_future"),
                expectedThemeId = "sakura-rain",
                expectedSha256 = null,
            )
            assertTrue(futureRes is ThemePackageValidator.ValidationResult.Invalid)

            // 7. theme.json 引用但包内缺失的资产必须拦截
            val missingAssetZip = buildZip(
                File(tempDir, "missing_asset.zip"),
                mapOf("theme.json" to json.encodeToString(validDef).toByteArray()),
            )
            val missingAssetRes = ThemePackageValidator.verifyAndExtract(
                zipFile = missingAssetZip,
                stagingDir = File(tempDir, "stage_missing"),
                expectedThemeId = "sakura-rain",
                expectedSha256 = null,
            )
            assertTrue(missingAssetRes is ThemePackageValidator.ValidationResult.Invalid)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun storeHandlesAtomicInstallUpgradeCleanupUninstallAndCatalogCache() {
        val tempDir = Files.createTempDirectory("pm_theme_pkg_store").toFile()
        try {
            val store = ThemePackageStore(File(tempDir, "player-themes"), clockMs = { 1_700_000_000_000L })

            // 目录缓存读写
            val catalog = RemoteThemeCatalogResponse(
                categories = listOf(RemoteThemeCategoryDto("season", "四季景致")),
                items = listOf(
                    RemoteThemeCatalogItem(
                        id = "sakura-rain",
                        name = "樱雨夜曲",
                        version = 1,
                        sizeBytes = 2048L,
                    ),
                ),
            )
            store.writeCatalogCache(catalog)
            assertEquals(catalog, store.readCatalogCache())

            // 安装 v1
            val v1Zip = buildZip(
                File(tempDir, "v1.zip"),
                mapOf(
                    "theme.json" to json.encodeToString(sampleThemeDef(version = 1)).toByteArray(),
                    "assets/icons/play.svg" to "<svg/>".toByteArray(),
                ),
            )
            val installV1 = store.installFromZip(
                zipFile = v1Zip,
                expectedThemeId = "sakura-rain",
                expectedVersion = 1,
                expectedSha256 = ThemePackageValidator.sha256Hex(v1Zip),
            )
            assertTrue(installV1.isSuccess)
            assertEquals(1, store.findInstalledRecord("sakura-rain")?.version)
            val loadedV1 = store.loadInstalledDefinitions()
            assertEquals(1, loadedV1.size)
            assertNotNull(loadedV1.first().assetRootPath)

            // 升级 v2 并验证旧 v1 目录已被自动清理
            val v2Zip = buildZip(
                File(tempDir, "v2.zip"),
                mapOf(
                    "theme.json" to json.encodeToString(sampleThemeDef(version = 2)).toByteArray(),
                    "assets/icons/play.svg" to "<svg id=\"v2\"/>".toByteArray(),
                ),
            )
            val installV2 = store.installFromZip(
                zipFile = v2Zip,
                expectedThemeId = "sakura-rain",
                expectedVersion = 2,
                expectedSha256 = ThemePackageValidator.sha256Hex(v2Zip),
            )
            assertTrue(installV2.isSuccess)
            assertEquals(2, store.findInstalledRecord("sakura-rain")?.version)
            assertTrue(store.installFromZip(v1Zip, "sakura-rain", 1, ThemePackageValidator.sha256Hex(v1Zip)).isFailure)
            assertTrue(store.installFromZip(v2Zip, "sakura-rain", 3, ThemePackageValidator.sha256Hex(v2Zip)).isFailure)
            assertEquals(2, store.findInstalledRecord("sakura-rain")?.version)
            assertFalse(File(tempDir, "player-themes/packages/sakura-rain/v1").exists())
            assertTrue(File(tempDir, "player-themes/packages/sakura-rain/v2").isDirectory)

            // 卸载清理索引与磁盘文件
            assertTrue(store.uninstall("sakura-rain"))
            assertTrue(store.readInstalledRecords().isEmpty())
            assertFalse(File(tempDir, "player-themes/packages/sakura-rain").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun catalogMergerResolvesBuiltinAvailableUpdateInstalledAndIncompatibleStatuses() {
        val builtins = BuiltinThemeCatalog.fallbackBuiltins()
        val installedDef = sampleThemeDef(id = "sakura-rain", version = 1)
        val state = ThemeCatalogState(
            categories = listOf(RemoteThemeCategoryDto("season", "四季景致")),
            remoteItems = listOf(
                RemoteThemeCatalogItem(id = "sakura-rain", name = "樱雨夜曲", version = 2, sizeBytes = 4096L),
                RemoteThemeCatalogItem(id = "aurora-mist", name = "极光雾林", version = 1, sizeBytes = 3072L),
                RemoteThemeCatalogItem(
                    id = "future-3d",
                    name = "未来引擎主题",
                    version = 1,
                    minEngineVersion = ThemeIds.ENGINE_VERSION + 1,
                ),
            ),
            installedRecords = mapOf(
                "sakura-rain" to InstalledThemeRecord(
                    id = "sakura-rain",
                    version = 1,
                    installedAtMs = 100L,
                    sizeBytes = 2048L,
                    sha256 = "abc",
                    dirName = "v1",
                ),
            ),
            downloadProgress = mapOf("aurora-mist" to 48),
        )

        val merged = ThemeCatalogMerger.mergeStoreItems(builtins, listOf(installedDef), state)
        val byId = merged.associateBy { it.id }

        assertEquals(StoreThemeInstallStatus.BUILTIN, byId[ThemeIds.THEME_WINTER_SNOW]?.status)
        assertEquals(StoreThemeInstallStatus.UPDATE_AVAILABLE, byId["sakura-rain"]?.status)
        assertEquals(StoreThemeInstallStatus.AVAILABLE, byId["aurora-mist"]?.status)
        assertEquals(48, byId["aurora-mist"]?.downloadProgressPercent)
        assertEquals(StoreThemeInstallStatus.INCOMPATIBLE, byId["future-3d"]?.status)

        val resolvedCats = ThemeCatalogMerger.resolveCategories(
            defaultCategories = listOf(StoreCategoryOption("all", "精选")),
            remoteCategories = state.categories,
        )
        assertEquals(listOf("all", "season"), resolvedCats.map { it.id })
    }
    @Test
    fun downlinedBuiltinUpdateAndRolledBackCatalogRetainInstalledVersion() {
        val builtin = BuiltinThemeCatalog.fallbackBuiltins().first()
        val installed = builtin.copy(version = builtin.version + 2, name = "已安装新版", source = "remote")
        val records = mapOf(installed.id to InstalledThemeRecord(installed.id, installed.version, 1L, 100L, "abc", "v2"))
        val downlined = ThemeCatalogMerger.mergeStoreItems(listOf(builtin), listOf(installed), ThemeCatalogState(installedRecords = records)).single()
        assertEquals(StoreThemeInstallStatus.INSTALLED, downlined.status)
        assertEquals(installed.version, downlined.version)
        val rollback = RemoteThemeCatalogItem(id = installed.id, name = "旧版", version = builtin.version)
        val rolledBack = ThemeCatalogMerger.mergeStoreItems(listOf(builtin), listOf(installed), ThemeCatalogState(remoteItems = listOf(rollback), installedRecords = records)).single()
        assertEquals(StoreThemeInstallStatus.INSTALLED, rolledBack.status)
        assertEquals(installed.name, rolledBack.name)
        assertEquals(installed.version, rolledBack.version)
    }

}
