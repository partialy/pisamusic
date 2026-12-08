package cn.partialy.pm.ui.player.theme.model

/**
 * 经 ThemeResolver 最终解析后的不可变渲染方案，直接驱动引擎、播放页宿主视图与封面联动门控。
 */
data class ResolvedThemePlan(
    val mode: PlayerThemeMode,
    val classicBackground: ClassicBackgroundStyle,
    val activeThemeId: String,
    val displayName: String,
    val isCustomTheme: Boolean,
    val surfaceTone: SurfaceTone,
    val background: ThemeBackgroundSpec,
    val particles: ThemeParticleSpec,
    val coverStage: ThemeCoverStageSpec,
    val progress: ThemeProgressSpec,
    val buttons: ThemeButtonsSpec,
    val activePresetId: String? = null,
    val parameters: Map<String, ThemeParamValue> = emptyMap(),
    val performance: ThemePerformanceConfig = ThemePerformanceConfig(),
    val assetRootPath: String? = null,
    val isCoverLinkageAllowed: Boolean = true,
    val fallbackReason: String? = null,
) {
    /**
     * 当前封面舞台是否允许首页迷你播放器共享封面转场（仅经典方封+CD 允许）。
     */
    val supportsCoverLinkage: Boolean
        get() = mode == PlayerThemeMode.CLASSIC || coverStage.stageType.allowsCoverLinkage

    fun withUserCoverLinkageSetting(userLinkageEnabled: Boolean): ResolvedThemePlan =
        copy(isCoverLinkageAllowed = userLinkageEnabled && supportsCoverLinkage)

    companion object {
        fun classic(
            backgroundStyle: ClassicBackgroundStyle,
            performance: ThemePerformanceConfig = ThemePerformanceConfig(),
            userCoverLinkageEnabled: Boolean = true,
            fallbackReason: String? = null,
        ): ResolvedThemePlan {
            val bgRenderer = when (backgroundStyle) {
                ClassicBackgroundStyle.COVER_FLOW -> ThemeIds.BG_FLOWING
                ClassicBackgroundStyle.COVER_BLUR -> ThemeIds.BG_BLUR
                ClassicBackgroundStyle.BLACK -> ThemeIds.BG_BLACK
            }
            val label = when (backgroundStyle) {
                ClassicBackgroundStyle.COVER_FLOW -> "经典 · 动态流光"
                ClassicBackgroundStyle.COVER_BLUR -> "经典 · 动态封面"
                ClassicBackgroundStyle.BLACK -> "经典 · 纯黑背景"
            }
            return ResolvedThemePlan(
                mode = PlayerThemeMode.CLASSIC,
                classicBackground = backgroundStyle,
                activeThemeId = backgroundStyle.id,
                displayName = label,
                isCustomTheme = false,
                surfaceTone = SurfaceTone.DARK,
                background = ThemeBackgroundSpec(rendererId = bgRenderer),
                particles = ThemeParticleSpec(preset = ParticlePresetId.NONE.id, density = 0),
                coverStage = ThemeCoverStageSpec(type = CoverStageType.CLASSIC_DISC.id),
                progress = ThemeProgressSpec(rendererId = ThemeIds.PROGRESS_CLASSIC),
                buttons = ThemeButtonsSpec(
                    shell = ButtonShellStyle.NONE.id,
                    scope = ButtonShellScope.LOWER.id,
                    iconPack = ButtonIconPackId.PM.id,
                ),
                performance = performance.normalized(),
                isCoverLinkageAllowed = userCoverLinkageEnabled,
                fallbackReason = fallbackReason,
            )
        }
    }
}
