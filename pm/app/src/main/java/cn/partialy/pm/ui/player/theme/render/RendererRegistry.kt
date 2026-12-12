package cn.partialy.pm.ui.player.theme.render

import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.render.particle.IceShatterOverlayRenderer
import cn.partialy.pm.ui.player.theme.render.particle.ParticleFieldRenderer
import cn.partialy.pm.ui.player.theme.render.progress.ParticleTrailProgressRenderer
import cn.partialy.pm.ui.player.theme.themes.planet.CosmicBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaEffectRenderer
import cn.partialy.pm.ui.player.theme.themes.rainysea.RainySeaForegroundRenderer
import cn.partialy.pm.ui.player.theme.themes.water.UnderwaterBackgroundRenderer
import cn.partialy.pm.ui.player.theme.themes.winter.WinterBackgroundRenderer
import java.util.concurrent.ConcurrentHashMap

/**
 * 受信任 rendererId 工厂注册表：
 * - 严禁反射加载任何远端类名，只接受应用内显式注册的受信任工厂
 * - 阶段 B 默认对未挂载具体视觉实现的 rendererId 返回安全空渲染器，阶段 D 注入真实渲染器实现
 */
class RendererRegistry {
    private val backgroundFactories = ConcurrentHashMap<String, (ResolvedThemePlan) -> BackgroundRenderer>()
    private val effectFactories = ConcurrentHashMap<String, (ResolvedThemePlan) -> EffectRenderer>()
    private val progressFactories = ConcurrentHashMap<String, (ResolvedThemePlan) -> ProgressRenderer>()
    private val foregroundFactories = ConcurrentHashMap<String, (ResolvedThemePlan) -> ForegroundRenderer>()

    fun registerBackground(rendererId: String, factory: (ResolvedThemePlan) -> BackgroundRenderer) {
        backgroundFactories[rendererId.trim().lowercase()] = factory
    }

    fun registerEffect(presetId: String, factory: (ResolvedThemePlan) -> EffectRenderer) {
        effectFactories[presetId.trim().lowercase()] = factory
    }

    fun registerProgress(rendererId: String, factory: (ResolvedThemePlan) -> ProgressRenderer) {
        progressFactories[rendererId.trim().lowercase()] = factory
    }

    fun registerForeground(key: String, factory: (ResolvedThemePlan) -> ForegroundRenderer) {
        foregroundFactories[key.trim().lowercase()] = factory
    }

    fun hasBackground(rendererId: String): Boolean =
        backgroundFactories.containsKey(rendererId.trim().lowercase())

    fun hasProgress(rendererId: String): Boolean =
        progressFactories.containsKey(rendererId.trim().lowercase())

    fun createBackground(plan: ResolvedThemePlan): BackgroundRenderer? {
        val key = plan.background.rendererId.trim().lowercase()
        val factory = backgroundFactories[key] ?: return null
        return runCatching { factory(plan) }.getOrNull()
    }

    fun createEffect(plan: ResolvedThemePlan): EffectRenderer? {
        val preset = plan.particles.presetId
        if (plan.background.rendererId.equals(ThemeIds.BG_RAINY_SEA, ignoreCase = true) &&
            (preset == ParticlePresetId.RAIN || preset == ParticlePresetId.NONE)
        ) {
            val factory = effectFactories[ThemeIds.BG_RAINY_SEA]
            if (factory != null) return runCatching { factory(plan) }.getOrNull()
        }
        if (preset == ParticlePresetId.NONE || plan.particles.density <= 0) return null
        val factory = effectFactories[preset.id] ?: effectFactories[KEY_PARTICLE_FIELD] ?: return null
        return runCatching { factory(plan) }.getOrNull()
    }

    fun createProgress(plan: ResolvedThemePlan): ProgressRenderer? {
        val key = plan.progress.rendererId.trim().lowercase()
        if (key == ThemeIds.PROGRESS_CLASSIC) return null
        val factory = progressFactories[key] ?: progressFactories[ThemeIds.PROGRESS_STYLIZED] ?: return null
        return runCatching { factory(plan) }.getOrNull()
    }

    fun createForeground(plan: ResolvedThemePlan): ForegroundRenderer? {
        if (plan.background.rendererId.equals(ThemeIds.BG_RAINY_SEA, ignoreCase = true) &&
            plan.background.rainySeaForegroundRain
        ) {
            val factory = foregroundFactories[ThemeIds.BG_RAINY_SEA]
            if (factory != null) return runCatching { factory(plan) }.getOrNull()
        }
        if (plan.buttons.shellStyle != ButtonShellStyle.FROZEN &&
            plan.particles.presetId != ParticlePresetId.SNOW
        ) {
            return null
        }
        val factory = foregroundFactories[KEY_ICE_SHATTER] ?: return null
        return runCatching { factory(plan) }.getOrNull()
    }

    companion object {
        const val KEY_PARTICLE_FIELD = "particle-field"
        const val KEY_ICE_SHATTER = "ice-shatter"

        /**
         * 构建挂载全部内置受信任渲染器的注册表实例。
         */
        fun createDefault(): RendererRegistry = RendererRegistry().apply {
            // 背景渲染器
            registerBackground(ThemeIds.BG_GRADIENT) { GradientBackgroundRenderer(it.background.colors) }
            registerBackground(ThemeIds.BG_IMAGE) { ImageBackgroundRenderer() }
            registerBackground(ThemeIds.BG_CUSTOM_PHOTO) { ImageBackgroundRenderer() }
            registerBackground(ThemeIds.BG_UNDERWATER) { UnderwaterBackgroundRenderer() }
            registerBackground(ThemeIds.BG_COSMIC) { CosmicBackgroundRenderer() }
            registerBackground(ThemeIds.BG_WINTER) { WinterBackgroundRenderer() }
            registerBackground(ThemeIds.BG_RAINY_SEA) { RainySeaBackgroundRenderer() }

            // 通用粒子渲染器（气泡 / 雪花 / 落叶 / 细雨 / 星尘）与暗夜雨海专属雨幕波纹
            registerEffect(KEY_PARTICLE_FIELD) { ParticleFieldRenderer(it.particles.presetId) }
            registerEffect(ThemeIds.BG_RAINY_SEA) { RainySeaEffectRenderer() }

            // 风格化进度条渲染器（气泡水 / 星球 / 冬日）
            registerProgress(ThemeIds.PROGRESS_WATER) { ParticleTrailProgressRenderer(ThemeIds.PROGRESS_WATER) }
            registerProgress(ThemeIds.PROGRESS_PLANET) { ParticleTrailProgressRenderer(ThemeIds.PROGRESS_PLANET) }
            registerProgress(ThemeIds.PROGRESS_WINTER) { ParticleTrailProgressRenderer(ThemeIds.PROGRESS_WINTER) }
            registerProgress(ThemeIds.PROGRESS_STYLIZED) { ParticleTrailProgressRenderer(it.progress.rendererId) }

            // 前景轻特效渲染器（碎冰粒子 + 默认方封积雪脊 / 暗夜雨海近景雨丝）
            registerForeground(KEY_ICE_SHATTER) { IceShatterOverlayRenderer() }
            registerForeground(ThemeIds.BG_RAINY_SEA) { RainySeaForegroundRenderer() }
        }

        /**
         * 进程级默认注册表（内置全部 V1 受信任背景、粒子、进度条与前景渲染器）。
         */
        val default: RendererRegistry = createDefault()
    }
}
