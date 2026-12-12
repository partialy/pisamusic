package cn.partialy.pm.ui.player.theme.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * 背景槽位声明配置。
 */
@Serializable
data class ThemeBackgroundSpec(
    val rendererId: String = ThemeIds.BG_WINTER,
    val colors: List<String> = emptyList(),
    val imageAsset: String? = null,
    val imageUri: String? = null,
    val scrimAlpha: Float = 0.24f,
    val cosmicColors: List<String> = emptyList(),
    val rainySeaLightningEnabled: Boolean = true,
    val rainySeaWindEnabled: Boolean = true,
    val rainySeaWindAngleDeg: Int = 10,
    val rainySeaDropScale: Float = 1.0f,
    val rainySeaForegroundRain: Boolean = true,
) {
    fun normalized(): ThemeBackgroundSpec = copy(
        rendererId = ThemeIds.normalizeBackgroundRendererId(rendererId),
        colors = colors.mapNotNull { normalizeHexColor(it) },
        cosmicColors = cosmicColors.mapNotNull { normalizeHexColor(it) }.takeIf { it.size == 3 }.orEmpty(),
        imageAsset = imageAsset?.trim()?.takeIf { it.isNotEmpty() },
        imageUri = imageUri?.trim()?.takeIf { it.isNotEmpty() },
        scrimAlpha = scrimAlpha.takeIf { it.isFinite() }?.coerceIn(0f, 0.85f) ?: 0.24f,
        rainySeaWindAngleDeg = rainySeaWindAngleDeg.coerceIn(-28, 28),
        rainySeaDropScale = roundToTwo(rainySeaDropScale.takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f) ?: 1.0f),
    )
}

/**
 * 粒子槽位声明配置。
 */
@Serializable
data class ThemeParticleSpec(
    val preset: String = ParticlePresetId.NONE.id,
    val density: Int = 36,
    val speed: Float = 1.0f,
    val wind: Float = 0f,
    val spriteAsset: String? = null,
) {
    val presetId: ParticlePresetId
        get() = ParticlePresetId.fromId(preset)

    fun normalized(): ThemeParticleSpec = copy(
        preset = ParticlePresetId.fromId(preset).id,
        density = density.coerceIn(0, 75),
        speed = roundToTwo(speed.takeIf { it.isFinite() }?.coerceIn(0.4f, 2.0f) ?: 1.0f),
        wind = roundToTwo(wind.takeIf { it.isFinite() }?.coerceIn(-2.0f, 2.0f) ?: 0f),
        spriteAsset = spriteAsset?.trim()?.takeIf { it.isNotEmpty() },
    )
}

/**
 * 封面舞台槽位声明配置。
 */
@Serializable
data class ThemeCoverStageSpec(
    val type: String = CoverStageType.CLASSIC_DISC.id,
    val vinylFrame: String = VinylFrameId.NONE.id,
    val frameAsset: String? = null,
) {
    val stageType: CoverStageType
        get() = CoverStageType.fromId(type)

    val vinylFrameId: VinylFrameId
        get() = VinylFrameId.fromId(vinylFrame)

    fun normalized(): ThemeCoverStageSpec {
        val resolvedType = CoverStageType.fromId(type)
        val resolvedFrame = if (resolvedType == CoverStageType.VINYL_PLAYER) {
            VinylFrameId.fromId(vinylFrame)
        } else {
            VinylFrameId.NONE
        }
        return copy(
            type = resolvedType.id,
            vinylFrame = resolvedFrame.id,
            frameAsset = if (resolvedType == CoverStageType.VINYL_PLAYER) {
                frameAsset?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            },
        )
    }
}

/**
 * 进度条槽位声明配置（支持 classic / water / planet / winter）。
 */
@Serializable
data class ThemeProgressSpec(
    val rendererId: String = ThemeIds.PROGRESS_CLASSIC,
    val planetShape: String = ThemeIds.SHAPE_SATURN,
    val bodyTint: String = BODY_TINT_REALISTIC,
    val particleColor: String = "#F6D38B",
    val particleSubColor: String = "#7C9CF5",
    val orbColor: String = "#FFD98A",
    val thumbAsset: String? = null,
    val sizeDp: Float = 11.5f,
    val glow: Float = 1.05f,
    val haloScale: Float = 1.0f,
    val shockwave: Float = 0.70f,
) {
    fun normalized(): ThemeProgressSpec = copy(
        rendererId = ThemeIds.normalizeProgressRendererId(rendererId),
        planetShape = ThemeIds.normalizePlanetShape(planetShape),
        bodyTint = if (bodyTint.trim().lowercase() == BODY_TINT_CUSTOM) BODY_TINT_CUSTOM else BODY_TINT_REALISTIC,
        particleColor = normalizeHexColor(particleColor) ?: "#F6D38B",
        particleSubColor = normalizeHexColor(particleSubColor) ?: "#7C9CF5",
        orbColor = normalizeHexColor(orbColor) ?: "#FFD98A",
        thumbAsset = thumbAsset?.trim()?.takeIf { it.isNotEmpty() },
        sizeDp = roundToTwo(sizeDp.takeIf { it.isFinite() }?.coerceIn(8.0f, 15.5f) ?: 11.5f),
        glow = roundToTwo(glow.takeIf { it.isFinite() }?.coerceIn(0.4f, 1.7f) ?: 1.05f),
        haloScale = roundToTwo(haloScale.takeIf { it.isFinite() }?.coerceIn(0.5f, 1.5f) ?: 1f),
        shockwave = roundToTwo(shockwave.takeIf { it.isFinite() }?.coerceIn(0f, 1.5f) ?: 0.70f),
    )

    companion object {
        const val BODY_TINT_REALISTIC = "realistic"
        const val BODY_TINT_CUSTOM = "custom"
    }
}

/**
 * 按钮样式槽位声明配置（底壳材质 + 作用范围 + 图标套系 + 着色）。
 */
@Serializable
data class ThemeButtonsSpec(
    val shell: String = ButtonShellStyle.NONE.id,
    val scope: String = ButtonShellScope.LOWER.id,
    val iconPack: String = ButtonIconPackId.PM.id,
    val iconTint: String = "#FFFFFF",
    val shellTint: String = "#BCE8FF",
    val iconAssets: Map<String, String> = emptyMap(),
) {
    val shellStyle: ButtonShellStyle
        get() = ButtonShellStyle.fromId(shell)

    val shellScope: ButtonShellScope
        get() = ButtonShellScope.fromId(scope)

    val iconPackId: ButtonIconPackId
        get() = ButtonIconPackId.fromId(iconPack)

    fun normalized(): ThemeButtonsSpec = copy(
        shell = ButtonShellStyle.fromId(shell).id,
        scope = ButtonShellScope.fromId(scope).id,
        iconPack = ButtonIconPackId.fromId(iconPack).id,
        iconTint = normalizeHexColor(iconTint) ?: "#FFFFFF",
        shellTint = normalizeHexColor(shellTint) ?: "#BCE8FF",
        iconAssets = iconAssets
            .mapNotNull { (k, v) ->
                val cleanKey = k.trim()
                val cleanVal = v.trim()
                if (cleanKey.isNotEmpty() && cleanVal.isNotEmpty()) cleanKey to cleanVal else null
            }
            .toMap(),
    )
}

/**
 * 完整 5 大槽位组合配置（内置主题、在线主题与用户自定义搭配共用同一数据结构）。
 */
@Serializable
data class PlayerThemeConfigSpec(
    val background: ThemeBackgroundSpec = ThemeBackgroundSpec(),
    val particles: ThemeParticleSpec = ThemeParticleSpec(),
    val coverStage: ThemeCoverStageSpec = ThemeCoverStageSpec(),
    val progress: ThemeProgressSpec = ThemeProgressSpec(),
    val buttons: ThemeButtonsSpec = ThemeButtonsSpec(),
    val surfaceTone: String = SurfaceTone.DARK.id,
) {
    val tone: SurfaceTone
        get() = SurfaceTone.fromId(surfaceTone)

    fun normalized(): PlayerThemeConfigSpec = copy(
        background = background.normalized(),
        particles = particles.normalized(),
        coverStage = coverStage.normalized(),
        progress = progress.normalized(),
        buttons = buttons.normalized(),
        surfaceTone = SurfaceTone.fromId(surfaceTone).id,
    )

    companion object {
        val CLASSIC_DEFAULT = PlayerThemeConfigSpec(
            background = ThemeBackgroundSpec(rendererId = ThemeIds.BG_FLOWING),
            particles = ThemeParticleSpec(preset = ParticlePresetId.NONE.id, density = 0),
            coverStage = ThemeCoverStageSpec(type = CoverStageType.CLASSIC_DISC.id),
            progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_CLASSIC),
            buttons = ThemeButtonsSpec(shell = ButtonShellStyle.NONE.id, iconPack = ButtonIconPackId.PM.id),
            surfaceTone = SurfaceTone.DARK.id,
        )
    }
}

/**
 * 主题内部预设（例如星球主题的 6 套预设）。
 */
@Serializable
data class PlayerThemePreset(
    val id: String,
    val name: String,
    val tag: String = "",
    val parameters: Map<String, ThemeParamValue> = emptyMap(),
    val progressOverride: ThemeProgressSpec? = null,
    val particlesOverride: ThemeParticleSpec? = null,
    val coverStageOverride: ThemeCoverStageSpec? = null,
    val buttonsOverride: ThemeButtonsSpec? = null,
) {
    fun normalized(): PlayerThemePreset = copy(
        id = id.trim(),
        name = name.trim().ifEmpty { id.trim() },
        tag = tag.trim(),
        progressOverride = progressOverride?.normalized(),
        particlesOverride = particlesOverride?.normalized(),
        coverStageOverride = coverStageOverride?.normalized(),
        buttonsOverride = buttonsOverride?.normalized(),
    )
}

/**
 * 不可变主题定义（来源于内置 assets/player-themes 或已安装在线主题包）。
 */
@Serializable
data class PlayerThemeDefinition(
    val schemaVersion: Int = ThemeIds.THEME_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val description: String = "",
    val categoryId: String = "all",
    val badgeText: String = "内置",
    val metaNote: String = "",
    val source: String = ThemeSource.BUILTIN.id,
    val version: Int = 1,
    val minEngineVersion: Int = ThemeIds.ENGINE_VERSION,
    val minAppVersionCode: Int = 1,
    val defaultPresetId: String? = null,
    val surfaceTone: String = SurfaceTone.DARK.id,
    val config: PlayerThemeConfigSpec = PlayerThemeConfigSpec(),
    val presets: List<PlayerThemePreset> = emptyList(),
    val parameterSchema: ThemeParameterSchema = ThemeParameterSchema.EMPTY,
    val assetRootPath: String? = null,
    val thumbnailAsset: String? = null,
) {
    val themeSource: ThemeSource
        get() = ThemeSource.fromId(source)

    val isEngineCompatible: Boolean
        get() = minEngineVersion <= ThemeIds.ENGINE_VERSION

    fun normalized(): PlayerThemeDefinition = copy(
        schemaVersion = schemaVersion.coerceAtLeast(1),
        id = id.trim(),
        name = name.trim().ifEmpty { id.trim() },
        description = description.trim(),
        categoryId = categoryId.trim().ifEmpty { "all" },
        badgeText = badgeText.trim().ifEmpty { if (themeSource == ThemeSource.BUILTIN) "内置" else "在线" },
        metaNote = metaNote.trim(),
        source = ThemeSource.fromId(source).id,
        version = version.coerceAtLeast(1),
        minEngineVersion = minEngineVersion.coerceAtLeast(1),
        minAppVersionCode = minAppVersionCode.coerceAtLeast(1),
        defaultPresetId = defaultPresetId?.trim()?.takeIf { it.isNotEmpty() },
        thumbnailAsset = thumbnailAsset?.trim()?.takeIf { it.isNotEmpty() },
        surfaceTone = SurfaceTone.fromId(surfaceTone).id,
        config = config.normalized(),
        presets = presets.map { it.normalized() }.filter { it.id.isNotEmpty() },
    )
}

private fun roundToTwo(value: Float): Float = (value * 100f).roundToInt() / 100f
