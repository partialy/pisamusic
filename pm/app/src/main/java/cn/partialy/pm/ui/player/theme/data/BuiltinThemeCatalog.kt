package cn.partialy.pm.ui.player.theme.data

import android.content.Context
import android.content.res.AssetManager
import cn.partialy.pm.ui.player.theme.model.ButtonIconPackId
import cn.partialy.pm.ui.player.theme.model.ButtonShellScope
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.PlayerThemePreset
import cn.partialy.pm.ui.player.theme.model.ThemeBackgroundSpec
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeCoverStageSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeParamValue
import cn.partialy.pm.ui.player.theme.model.ThemeParameterDef
import cn.partialy.pm.ui.player.theme.model.ThemeParameterSchema
import cn.partialy.pm.ui.player.theme.model.ThemeParameterType
import cn.partialy.pm.ui.player.theme.model.ThemeParticleSpec
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import cn.partialy.pm.ui.player.theme.model.VinylFrameId
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 抽象内置主题资产读取口，隔离 Android AssetManager 与 JVM 文件系统单测。
 */
interface ThemeAssetReader {
    fun readText(relativePath: String): String?
    fun list(relativePath: String): List<String>
}

class AndroidAssetThemeReader(
    private val assetManager: AssetManager,
) : ThemeAssetReader {
    override fun readText(relativePath: String): String? = runCatching {
        assetManager.open(relativePath).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrNull()

    override fun list(relativePath: String): List<String> = runCatching {
        assetManager.list(relativePath)?.toList().orEmpty()
    }.getOrDefault(emptyList())
}

class FileSystemThemeAssetReader(
    private val assetsRootDir: File,
) : ThemeAssetReader {
    override fun readText(relativePath: String): String? {
        val target = File(assetsRootDir, relativePath)
        if (!target.isFile) return null
        return runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
    }

    override fun list(relativePath: String): List<String> {
        val dir = File(assetsRootDir, relativePath)
        if (!dir.isDirectory) return emptyList()
        return dir.list()?.sorted().orEmpty()
    }
}

/**
 * 加载 assets/player-themes/{winter-snow,sparkling-water,planet} 内置声明式主题定义。
 */
class BuiltinThemeCatalog(
    private val assetReader: ThemeAssetReader? = null,
) {
    @Volatile
    private var cachedThemes: List<PlayerThemeDefinition>? = null
    private val lock = Any()

    fun loadAll(): List<PlayerThemeDefinition> {
        cachedThemes?.let { return it }
        synchronized(lock) {
            cachedThemes?.let { return it }
            val loaded = loadInternal()
            cachedThemes = loaded
            return loaded
        }
    }

    fun findById(themeId: String): PlayerThemeDefinition? =
        loadAll().firstOrNull { it.id == themeId }

    fun invalidate() {
        cachedThemes = null
    }

    private fun loadInternal(): List<PlayerThemeDefinition> {
        val reader = assetReader ?: return fallbackBuiltins()
        val parsed = ThemeIds.BUILTIN_THEME_ORDER.mapNotNull { folderName ->
            loadSingleTheme(reader, folderName)
        }
        if (parsed.isEmpty()) return fallbackBuiltins()
        val existingIds = parsed.mapTo(hashSetOf()) { it.id }
        val missingFallbacks = fallbackBuiltins().filter { it.id !in existingIds }
        return parsed + missingFallbacks
    }

    private fun loadSingleTheme(
        reader: ThemeAssetReader,
        folderName: String,
    ): PlayerThemeDefinition? {
        val basePath = "$ASSETS_ROOT/$folderName"
        val rawThemeJson = reader.readText("$basePath/theme.json") ?: return null
        val parsed = runCatching {
            json.decodeFromString<PlayerThemeDefinition>(rawThemeJson)
        }.getOrNull() ?: return null

        val presetFiles = reader.list("$basePath/presets")
            .filter { it.endsWith(".json", ignoreCase = true) }
            .sorted()
        val externalPresets = presetFiles.mapNotNull { fileName ->
            val rawPreset = reader.readText("$basePath/presets/$fileName") ?: return@mapNotNull null
            runCatching { json.decodeFromString<PlayerThemePreset>(rawPreset) }.getOrNull()
        }

        val mergedPresets = mergePresets(parsed.presets, externalPresets)
        return parsed.copy(
            source = ThemeSource.BUILTIN.id,
            presets = mergedPresets,
            assetRootPath = basePath,
        ).normalized()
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

    companion object {
        const val ASSETS_ROOT = "player-themes"

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        fun fromContext(context: Context): BuiltinThemeCatalog =
            BuiltinThemeCatalog(AndroidAssetThemeReader(context.applicationContext.assets))

        fun fromDirectory(assetsRootDir: File): BuiltinThemeCatalog =
            BuiltinThemeCatalog(FileSystemThemeAssetReader(assetsRootDir))

        /**
         * 极端情况下资产读取失败时的最小安全兜底，与 assets/player-themes JSON 保持一致。
         */
        fun fallbackBuiltins(): List<PlayerThemeDefinition> = listOf(
            PlayerThemeDefinition(
                id = ThemeIds.THEME_WINTER_SNOW,
                name = "冬日初雪",
                description = "精细雪花 · 轨道结冰 · 按钮结霜与积雪帽",
                categoryId = "season",
                badgeText = "内置",
                metaNote = "V1 首发",
                source = ThemeSource.BUILTIN.id,
                defaultPresetId = "default",
                config = PlayerThemeConfigSpec(
                    background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_WINTER, scrimAlpha = 0.22f),
                    particles = ThemeParticleSpec(preset = ParticlePresetId.SNOW.id, density = 54, speed = 0.95f),
                    coverStage = ThemeCoverStageSpec(
                        type = CoverStageType.CLASSIC_DISC.id,
                        vinylFrame = VinylFrameId.ICE_CRYSTAL.id,
                        frameAsset = "assets/frames/ice-crystal.svg",
                    ),
                    progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WINTER),
                    buttons = ThemeButtonsSpec(
                        shell = ButtonShellStyle.FROZEN.id,
                        scope = ButtonShellScope.LOWER.id,
                        iconPack = ButtonIconPackId.FROST.id,
                        iconTint = "#D8F3FF",
                        shellTint = "#BCE8FF",
                    ),
                ),
                parameterSchema = defaultParticleSchema(defaultDensity = 54, defaultSpeed = 0.95f),
                assetRootPath = "$ASSETS_ROOT/${ThemeIds.THEME_WINTER_SNOW}",
            ).normalized(),
            PlayerThemeDefinition(
                id = ThemeIds.THEME_SPARKLING_WATER,
                name = "气泡水 · 配套",
                description = "迷你播放器同款动态水下光斑、气泡与点击水波",
                categoryId = "interactive",
                badgeText = "互动",
                metaNote = "迷你同款",
                source = ThemeSource.BUILTIN.id,
                defaultPresetId = "default",
                config = PlayerThemeConfigSpec(
                    background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_UNDERWATER, scrimAlpha = 0.20f),
                    particles = ThemeParticleSpec(preset = ParticlePresetId.BUBBLES.id, density = 36, speed = 1.0f),
                    coverStage = ThemeCoverStageSpec(
                        type = CoverStageType.CLASSIC_DISC.id,
                    ),
                    progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WATER),
                    buttons = ThemeButtonsSpec(
                        shell = ButtonShellStyle.LIQUID.id,
                        scope = ButtonShellScope.LOWER.id,
                        iconPack = ButtonIconPackId.BUBBLE.id,
                        iconTint = "#E6F9FF",
                        shellTint = "#7DE0FF",
                    ),
                ),
                parameterSchema = defaultParticleSchema(defaultDensity = 36, defaultSpeed = 1.0f),
                assetRootPath = "$ASSETS_ROOT/${ThemeIds.THEME_SPARKLING_WATER}",
            ).normalized(),
            PlayerThemeDefinition(
                id = ThemeIds.THEME_PLANET,
                name = "暗夜星球",
                description = "星云深空 + 偶发流星 + 土星环星轨进度条",
                categoryId = "cosmic",
                badgeText = "内置",
                metaNote = "6 套预设",
                source = ThemeSource.BUILTIN.id,
                defaultPresetId = "saturn-stardust",
                config = PlayerThemeConfigSpec(
                    background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_COSMIC, scrimAlpha = 0.18f),
                    particles = ThemeParticleSpec(preset = ParticlePresetId.STARDUST.id, density = 36, speed = 1.0f),
                    coverStage = ThemeCoverStageSpec(
                        type = CoverStageType.CLASSIC_DISC.id,
                        vinylFrame = VinylFrameId.GOLD_RING.id,
                        frameAsset = "assets/frames/gold-ring.svg",
                    ),
                    progress = ThemeProgressSpec(
                        rendererId = ThemeIds.PROGRESS_PLANET,
                        planetShape = ThemeIds.SHAPE_SATURN,
                        particleColor = "#F6D38B",
                        particleSubColor = "#7C9CF5",
                        orbColor = "#FFD98A",
                    ),
                    buttons = ThemeButtonsSpec(
                        shell = ButtonShellStyle.NONE.id,
                        scope = ButtonShellScope.LOWER.id,
                        iconPack = ButtonIconPackId.PM.id,
                        iconTint = "#FFFFFF",
                        shellTint = "#FFFFFF",
                    ),
                ),
                parameterSchema = defaultParticleSchema(defaultDensity = 36, defaultSpeed = 1.0f),
                assetRootPath = "$ASSETS_ROOT/${ThemeIds.THEME_PLANET}",
            ).normalized(),
            PlayerThemeDefinition(
                id = ThemeIds.THEME_RAINY_SEA,
                name = "暗夜雨海",
                description = "雷云闪电 · 透视暗海 · 三层景深雨幕与波纹",
                categoryId = "season",
                badgeText = "内置",
                metaNote = "写实雨夜",
                source = ThemeSource.BUILTIN.id,
                defaultPresetId = "default",
                config = PlayerThemeConfigSpec(
                    background = ThemeBackgroundSpec(
                        rendererId = ThemeIds.BG_RAINY_SEA,
                        scrimAlpha = 0.08f,
                        rainySeaLightningEnabled = true,
                        rainySeaWindEnabled = true,
                        rainySeaWindAngleDeg = 10,
                        rainySeaDropScale = 1.0f,
                        rainySeaForegroundRain = true,
                    ),
                    particles = ThemeParticleSpec(preset = ParticlePresetId.RAIN.id, density = 50, speed = 1.0f),
                    coverStage = ThemeCoverStageSpec(
                        type = CoverStageType.CLASSIC_DISC.id,
                    ),
                    progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_WATER),
                    buttons = ThemeButtonsSpec(
                        shell = ButtonShellStyle.FROSTED.id,
                        scope = ButtonShellScope.LOWER.id,
                        iconPack = ButtonIconPackId.PM.id,
                        iconTint = "#E6F2FF",
                        shellTint = "#8EC5FF",
                    ),
                ),
                parameterSchema = rainySeaSchema(),
                assetRootPath = "$ASSETS_ROOT/${ThemeIds.THEME_RAINY_SEA}",
            ).normalized(),
        )

        private fun rainySeaSchema(): ThemeParameterSchema = ThemeParameterSchema(
            parameters = listOf(
                ThemeParameterDef(
                    key = "density",
                    label = "粒子密度",
                    type = ThemeParameterType.INT.id,
                    defaultValue = ThemeParamValue.IntValue(50),
                    min = 0f,
                    max = 75f,
                    step = 1f,
                ),
                ThemeParameterDef(
                    key = "speed",
                    label = "动效速率",
                    type = ThemeParameterType.FLOAT.id,
                    defaultValue = ThemeParamValue.FloatValue(1.0f),
                    min = 0.4f,
                    max = 2.0f,
                    step = 0.05f,
                ),
                ThemeParameterDef(
                    key = "lightningEnabled",
                    label = "云间闪电",
                    type = ThemeParameterType.BOOLEAN.id,
                    defaultValue = ThemeParamValue.BoolValue(true),
                ),
                ThemeParameterDef(
                    key = "windEnabled",
                    label = "自然风力",
                    type = ThemeParameterType.BOOLEAN.id,
                    defaultValue = ThemeParamValue.BoolValue(true),
                ),
                ThemeParameterDef(
                    key = "windAngle",
                    label = "风向与倾角",
                    type = ThemeParameterType.INT.id,
                    defaultValue = ThemeParamValue.IntValue(10),
                    min = -28f,
                    max = 28f,
                    step = 1f,
                ),
                ThemeParameterDef(
                    key = "dropScale",
                    label = "雨滴大小",
                    type = ThemeParameterType.FLOAT.id,
                    defaultValue = ThemeParamValue.FloatValue(1.0f),
                    min = 0.5f,
                    max = 2.0f,
                    step = 0.05f,
                ),
                ThemeParameterDef(
                    key = "foregroundRain",
                    label = "歌词前景雨丝",
                    type = ThemeParameterType.BOOLEAN.id,
                    defaultValue = ThemeParamValue.BoolValue(true),
                ),
            ),
        )

        private fun defaultParticleSchema(
            defaultDensity: Int,
            defaultSpeed: Float,
        ): ThemeParameterSchema = ThemeParameterSchema(
            parameters = listOf(
                ThemeParameterDef(
                    key = "density",
                    label = "粒子密度",
                    type = ThemeParameterType.INT.id,
                    defaultValue = ThemeParamValue.IntValue(defaultDensity),
                    min = 0f,
                    max = 75f,
                    step = 1f,
                ),
                ThemeParameterDef(
                    key = "speed",
                    label = "动效速率",
                    type = ThemeParameterType.FLOAT.id,
                    defaultValue = ThemeParamValue.FloatValue(defaultSpeed),
                    min = 0.4f,
                    max = 2.0f,
                    step = 0.05f,
                ),
            ),
        )
    }
}
