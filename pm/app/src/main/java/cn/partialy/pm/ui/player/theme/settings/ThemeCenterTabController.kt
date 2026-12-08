package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerThemeBinding
import cn.partialy.pm.ui.player.theme.data.PlayerThemeRegistry
import cn.partialy.pm.ui.player.theme.data.ThemeResolver
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile

/**
 * 顶部 3 一级 Tab（焕新 / 经典 / 自定义）与底部常驻当前使用条协调器。
 */
internal class ThemeCenterTabController(
    private val context: Context,
    private val binding: ActivityPlayerThemeBinding,
    private val onTabSelected: (Tab) -> Unit,
    private val onBottomBarCtaClick: (PlayerThemeProfile) -> Unit,
) {
    enum class Tab {
        REFRESHED,
        CLASSIC,
        CUSTOM,
    }

    private val density = context.resources.displayMetrics.density
    var activeTab: Tab = Tab.REFRESHED
        private set

    private var lastProfile: PlayerThemeProfile = PlayerThemeProfile.DEFAULT

    init {
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val warnSoft = ContextCompat.getColor(context, R.color.player_theme_warn_soft)
        binding.pkgUpdateDot.background = ThemeSettingsUiKit.circleDrawable(accent)
        binding.offlineTipBar.background = ThemeSettingsUiKit.roundedDrawable(warnSoft, 12f, density)
        binding.activeMiniThumb.background = ThemeSettingsUiKit.roundedDrawable(0xFF0D1322.toInt(), 8f, density)
        binding.activeMiniThumb.clipToOutline = true
        binding.activeBarCta.background = ThemeSettingsUiKit.roundedDrawable(accent, 12f, density)

        binding.tabRefreshed.setOnClickListener { selectTab(Tab.REFRESHED) }
        binding.tabClassic.setOnClickListener { selectTab(Tab.CLASSIC) }
        binding.tabCustom.setOnClickListener { selectTab(Tab.CUSTOM) }
        binding.activeBarCta.setOnClickListener { onBottomBarCtaClick(lastProfile) }
        applyTabVisuals()
    }

    fun selectTab(tab: Tab) {
        if (activeTab == tab) return
        activeTab = tab
        applyTabVisuals()
        onTabSelected(tab)
    }

    fun setHasPackageUpdate(hasUpdate: Boolean) {
        binding.pkgUpdateDot.isVisible = hasUpdate
    }

    fun setOfflineVisible(offline: Boolean) {
        binding.offlineTipBar.isVisible = offline
    }

    fun renderBottomActiveBar(profile: PlayerThemeProfile, registry: PlayerThemeRegistry) {
        lastProfile = profile
        if (profile.themeMode == PlayerThemeMode.CLASSIC) {
            val style = profile.classic.backgroundStyle
            val name = when (style) {
                ClassicBackgroundStyle.COVER_FLOW -> context.getString(R.string.player_theme_classic_flow_title)
                ClassicBackgroundStyle.COVER_BLUR -> context.getString(R.string.player_theme_classic_blur_title)
                ClassicBackgroundStyle.BLACK -> context.getString(R.string.player_theme_classic_black_title)
            }
            ThemeThumbnailBinder.bind(binding.activeMiniThumb, ThemeThumbnailResolver.classic(context, style), ClassicThumbDrawable(style))
            binding.activeBarTitle.text = context.getString(
                R.string.player_theme_active_prefix,
                "经典 · $name",
            )
            binding.activeBarSub.text = context.getString(R.string.player_theme_active_classic_sub)
            binding.activeBarCta.text = context.getString(R.string.player_theme_cta_browse_refreshed)
        } else {
            val plan = ThemeResolver.resolve(profile, registry)
            val posterConfig = profile.customThemes
                .firstOrNull { it.id == plan.activeThemeId }
                ?.config
                ?: registry.findDefinition(plan.activeThemeId)?.config
                ?: registry.defaultDefinition()?.config
            if (posterConfig != null) {
                ThemeThumbnailBinder.bind(binding.activeMiniThumb, ThemeThumbnailResolver.candidates(context, registry.findDefinition(plan.activeThemeId)), ThemePosterDrawable(posterConfig))
            }
            val shellLabel = ThemeSettingsUiKit.shellDisplayName(context, plan.buttons.shellStyle)
            binding.activeBarTitle.text = context.getString(R.string.player_theme_active_prefix, plan.displayName)
            binding.activeBarSub.text = context.getString(
                if (plan.isCustomTheme) R.string.player_theme_active_custom_sub else R.string.player_theme_active_refreshed_sub,
                shellLabel,
            )
            binding.activeBarCta.text = context.getString(
                if (plan.isCustomTheme) R.string.player_theme_cta_edit_custom else R.string.player_theme_cta_view_now,
            )
        }
    }

    private fun applyTabVisuals() {
        val primary = ContextCompat.getColor(context, R.color.player_theme_text_primary)
        val secondary = ContextCompat.getColor(context, R.color.player_theme_text_secondary)

        fun styleTab(text: android.widget.TextView, indicator: View, selected: Boolean) {
            text.setTextColor(if (selected) primary else secondary)
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (selected) 17.5f else 16f)
            text.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            indicator.visibility = if (selected) View.VISIBLE else View.INVISIBLE
        }

        styleTab(binding.tabRefreshedText, binding.tabRefreshedIndicator, activeTab == Tab.REFRESHED)
        styleTab(binding.tabClassicText, binding.tabClassicIndicator, activeTab == Tab.CLASSIC)
        styleTab(binding.tabCustomText, binding.tabCustomIndicator, activeTab == Tab.CUSTOM)

        binding.paneRefreshed.isVisible = activeTab == Tab.REFRESHED
        binding.paneClassic.isVisible = activeTab == Tab.CLASSIC
        binding.paneCustom.isVisible = activeTab == Tab.CUSTOM
    }
}
