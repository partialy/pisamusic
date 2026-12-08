package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import androidx.viewpager2.widget.ViewPager2
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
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
    private val onBottomBarCtaClick: (PlayerThemeProfile) -> Unit,
) {
    enum class Tab {
        REFRESHED,
        CLASSIC,
        CUSTOM,
    }

    private val density = context.resources.displayMetrics.density


    private lateinit var animatedTabs: PmAnimatedTextTabs
    private val pager = ViewPager2(context)
    private var activeBarHidden = false
    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            animatedTabs.setProgress(position + positionOffset)
        }

    }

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
        val pages = listOf(binding.paneRefreshed, binding.paneClassic, binding.paneCustom)
        val host = pages.first().parent as ViewGroup
        pages.forEach { host.removeView(it); it.visibility = View.VISIBLE }
        host.addView(pager, ViewGroup.LayoutParams(-1, -1))
        pager.adapter = PmRetainedViewPagerAdapter(pages)
        pager.offscreenPageLimit = 2
        val items = listOf(binding.tabRefreshed, binding.tabClassic, binding.tabCustom)
        val labels = listOf(binding.tabRefreshedText, binding.tabClassicText, binding.tabCustomText)
        val indicators = listOf(binding.tabRefreshedIndicator, binding.tabClassicIndicator, binding.tabCustomIndicator)
        indicators.forEach { it.visibility = View.INVISIBLE }
        labels.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f) }
        animatedTabs = PmAnimatedTextTabs(
            strip = binding.primaryTabsContainer, items = items, labels = labels,
            selectedColor = ContextCompat.getColor(context, R.color.player_theme_text_primary),
            normalColor = ContextCompat.getColor(context, R.color.player_theme_text_secondary),
            normalScale = 16f / 17.5f,
            indicatorWidth = (20 * density).toInt(), indicatorHeight = (3 * density).toInt(),
            indicatorBottom = 0,
            indicator = GradientDrawable().apply { setColor(accent); cornerRadius = 2 * density },
            indicatorAnchor = indicators.first(), updateWeight = true,
        )
        pager.registerOnPageChangeCallback(pageCallback)
        animatedTabs.setProgress(0f)
    }

    fun selectTab(tab: Tab, smooth: Boolean = true) {
        pager.setCurrentItem(tab.ordinal, smooth && ValueAnimator.areAnimatorsEnabled())
        if (!smooth) animatedTabs.setProgress(tab.ordinal.toFloat())
    }

    fun setEditorOpen(open: Boolean) {
        if (activeBarHidden == open) return
        activeBarHidden = open
        val bar = binding.bottomActiveBar
        bar.animate().cancel()
        bar.alpha = 1f
        binding.activeBarCta.isEnabled = !open
        bar.importantForAccessibility = if (open) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (!open) bar.visibility = View.VISIBLE
        val height = bar.height.toFloat()
        if (height <= 0f || !ValueAnimator.areAnimatorsEnabled()) {
            bar.translationY = 0f
            bar.visibility = if (open) View.INVISIBLE else View.VISIBLE
            return
        }
        if (!open && bar.translationY == 0f) bar.translationY = height
        bar.animate().translationY(if (open) height else 0f)
            .setDuration(if (open) 220L else 260L)
            .setInterpolator(FastOutSlowInInterpolator())
            .withEndAction {
                if (activeBarHidden == open && open) bar.visibility = View.INVISIBLE
            }.start()
    }

    fun dispose() {
        binding.bottomActiveBar.animate().cancel()
        pager.unregisterOnPageChangeCallback(pageCallback)
        animatedTabs.dispose()
        pager.adapter = null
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

}
