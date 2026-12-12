package cn.partialy.pm.ui.player.theme.data

import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemePreset
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeOverride
import cn.partialy.pm.ui.player.theme.model.ThemeParamValue

/**
 * 纯无状态解析器：将持久化 Profile + Registry 解析为最终 ResolvedThemePlan（含损坏回退与封面联动门控）。
 */
object ThemeResolver {

    fun resolve(
        profile: PlayerThemeProfile,
        registry: PlayerThemeRegistry,
        userCoverLinkageEnabled: Boolean = true,
    ): ResolvedThemePlan {
        val safeProfile = profile.normalized()

        if (safeProfile.themeMode == PlayerThemeMode.CLASSIC) {
            return ResolvedThemePlan.classic(
                backgroundStyle = safeProfile.classic.backgroundStyle,
                performance = safeProfile.performance,
                userCoverLinkageEnabled = userCoverLinkageEnabled,
            )
        }

        val selectedId = safeProfile.refreshed.selectedThemeId

        // 1. 优先解析用户自定义搭配（custom:<id>）
        if (ThemeIds.isCustomThemeId(selectedId)) {
            val custom = registry.findCustomTheme(safeProfile, selectedId)
            if (custom != null) {
                val cfg = custom.config.normalized()
                val supportsLinkage = cfg.coverStage.stageType.allowsCoverLinkage
                return ResolvedThemePlan(
                    mode = PlayerThemeMode.REFRESHED,
                    classicBackground = safeProfile.classic.backgroundStyle,
                    activeThemeId = custom.id,
                    displayName = custom.name,
                    isCustomTheme = true,
                    surfaceTone = cfg.tone,
                    background = cfg.background,
                    particles = cfg.particles,
                    coverStage = cfg.coverStage,
                    progress = cfg.progress,
                    buttons = cfg.buttons,
                    parameters = mapOf(
                        "density" to ThemeParamValue.IntValue(cfg.particles.density),
                        "speed" to ThemeParamValue.FloatValue(cfg.particles.speed),
                    ),
                    performance = safeProfile.performance,
                    assetRootPath = resolveAssetRootForCustomFrame(cfg.coverStage.vinylFrame, registry),
                    isCoverLinkageAllowed = userCoverLinkageEnabled && supportsLinkage,
                )
            }
            // 自定义搭配不存在时，安全回退到默认内置主题
            return resolveFallbackToBuiltin(
                profile = safeProfile,
                registry = registry,
                userCoverLinkageEnabled = userCoverLinkageEnabled,
                reason = "custom_theme_missing:$selectedId",
            )
        }

        // 2. 解析内置或已安装在线主题定义
        val definition = registry.findDefinition(selectedId)
        if (definition != null && definition.isEngineCompatible) {
            return resolveFromDefinition(
                definition = definition,
                profile = safeProfile,
                override = safeProfile.refreshed.themeOverrides[definition.id],
                userCoverLinkageEnabled = userCoverLinkageEnabled,
                fallbackReason = null,
            )
        }

        // 3. 目标主题缺失或引擎版本不兼容时安全回退
        val reason = if (definition == null) {
            "theme_not_found:$selectedId"
        } else {
            "engine_incompatible:${definition.id}:min=${definition.minEngineVersion}"
        }
        return resolveFallbackToBuiltin(
            profile = safeProfile,
            registry = registry,
            userCoverLinkageEnabled = userCoverLinkageEnabled,
            reason = reason,
        )
    }

    private fun resolveFallbackToBuiltin(
        profile: PlayerThemeProfile,
        registry: PlayerThemeRegistry,
        userCoverLinkageEnabled: Boolean,
        reason: String,
    ): ResolvedThemePlan {
        val fallbackDef = registry.defaultDefinition()
        if (fallbackDef != null && fallbackDef.isEngineCompatible) {
            return resolveFromDefinition(
                definition = fallbackDef,
                profile = profile,
                override = profile.refreshed.themeOverrides[fallbackDef.id],
                userCoverLinkageEnabled = userCoverLinkageEnabled,
                fallbackReason = reason,
            )
        }
        return ResolvedThemePlan.classic(
            backgroundStyle = ClassicBackgroundStyle.COVER_FLOW,
            performance = profile.performance,
            userCoverLinkageEnabled = userCoverLinkageEnabled,
            fallbackReason = reason,
        )
    }

    private fun resolveFromDefinition(
        definition: PlayerThemeDefinition,
        profile: PlayerThemeProfile,
        override: ThemeOverride?,
        userCoverLinkageEnabled: Boolean,
        fallbackReason: String?,
    ): ResolvedThemePlan {
        val safeDef = definition.normalized()
        val preset = resolvePreset(safeDef, override?.presetId)

        // 合并参数：schema 默认值 -> preset 参数 -> 用户覆盖参数，最后统一通过 schema 校验钳制
        val mergedRawParams = linkedMapOf<String, ThemeParamValue>()
        mergedRawParams.putAll(safeDef.parameterSchema.defaults())
        preset?.parameters?.let { mergedRawParams.putAll(it) }
        override?.parameters?.let { mergedRawParams.putAll(it) }
        val normalizedParams = safeDef.parameterSchema.normalize(mergedRawParams)

        var background = safeDef.config.background
        var particles = preset?.particlesOverride ?: safeDef.config.particles
        val coverStage = preset?.coverStageOverride ?: safeDef.config.coverStage
        var progress = preset?.progressOverride ?: safeDef.config.progress
        val buttons = preset?.buttonsOverride ?: safeDef.config.buttons

        // 将参数表中的常用视觉参数回写至对应槽位，保证渲染器读取统一出口
        normalizedParams["density"]?.asIntOrNull()?.let { density ->
            particles = particles.copy(density = density).normalized()
        }
        normalizedParams["speed"]?.asFloatOrNull()?.let { speed ->
            particles = particles.copy(speed = speed).normalized()
        }
        normalizedParams["planetShape"]?.asStringOrNull()?.let { shape ->
            progress = progress.copy(planetShape = shape).normalized()
        }
        normalizedParams["bodyTint"]?.asStringOrNull()?.let { bodyTint ->
            progress = progress.copy(bodyTint = bodyTint).normalized()
        }
        normalizedParams["particleColor"]?.asStringOrNull()?.let { color ->
            progress = progress.copy(particleColor = color).normalized()
        }
        normalizedParams["particleSubColor"]?.asStringOrNull()?.let { color ->
            progress = progress.copy(particleSubColor = color).normalized()
        }
        normalizedParams["orbColor"]?.asStringOrNull()?.let { color ->
            progress = progress.copy(orbColor = color).normalized()
        }
        normalizedParams["sizeDp"]?.asFloatOrNull()?.let { sizeDp ->
            progress = progress.copy(sizeDp = sizeDp).normalized()
        }
        normalizedParams["glow"]?.asFloatOrNull()?.let { glow ->
            progress = progress.copy(glow = glow).normalized()
        }
        normalizedParams["haloScale"]?.asFloatOrNull()?.let { halo ->
            progress = progress.copy(haloScale = halo).normalized()
        }
        normalizedParams["shockwave"]?.asFloatOrNull()?.let { shockwave ->
            progress = progress.copy(shockwave = shockwave).normalized()
        }
        normalizedParams["scrimAlpha"]?.asFloatOrNull()?.let { scrimAlpha ->
            background = background.copy(scrimAlpha = scrimAlpha).normalized()
        }
        normalizedParams["lightningEnabled"]?.asBoolOrNull()?.let { enabled ->
            background = background.copy(rainySeaLightningEnabled = enabled).normalized()
        }
        normalizedParams["windEnabled"]?.asBoolOrNull()?.let { enabled ->
            background = background.copy(rainySeaWindEnabled = enabled).normalized()
        }
        normalizedParams["windAngle"]?.asIntOrNull()?.let { deg ->
            background = background.copy(rainySeaWindAngleDeg = deg).normalized()
        }
        normalizedParams["dropScale"]?.asFloatOrNull()?.let { scale ->
            background = background.copy(rainySeaDropScale = scale).normalized()
        }
        normalizedParams["foregroundRain"]?.asBoolOrNull()?.let { enabled ->
            background = background.copy(rainySeaForegroundRain = enabled).normalized()
        }

        val supportsLinkage = coverStage.stageType.allowsCoverLinkage
        return ResolvedThemePlan(
            mode = PlayerThemeMode.REFRESHED,
            classicBackground = profile.classic.backgroundStyle,
            activeThemeId = safeDef.id,
            displayName = safeDef.name,
            isCustomTheme = false,
            surfaceTone = safeDef.config.tone,
            background = background.normalized(),
            particles = particles.normalized(),
            coverStage = coverStage.normalized(),
            progress = progress.normalized(),
            buttons = buttons.normalized(),
            activePresetId = preset?.id,
            parameters = normalizedParams,
            performance = profile.performance,
            assetRootPath = safeDef.assetRootPath,
            isCoverLinkageAllowed = userCoverLinkageEnabled && supportsLinkage,
            fallbackReason = fallbackReason,
        )
    }

    private fun resolvePreset(
        definition: PlayerThemeDefinition,
        requestedPresetId: String?,
    ): PlayerThemePreset? {
        if (definition.presets.isEmpty()) return null
        val targetId = requestedPresetId?.trim()?.takeIf { it.isNotEmpty() } ?: definition.defaultPresetId
        return definition.presets.firstOrNull { it.id == targetId } ?: definition.presets.firstOrNull()
    }

    private fun resolveAssetRootForCustomFrame(
        vinylFrame: String,
        registry: PlayerThemeRegistry,
    ): String? {
        val targetThemeId = when (vinylFrame) {
            "water-ring" -> ThemeIds.THEME_SPARKLING_WATER
            "ice-crystal" -> ThemeIds.THEME_WINTER_SNOW
            "gold-ring" -> ThemeIds.THEME_PLANET
            else -> return null
        }
        return registry.findDefinition(targetThemeId)?.assetRootPath
    }
}
