package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import cn.partialy.pm.R
import cn.partialy.pm.statusbarlyric.StatusBarLyricPrefs
import cn.partialy.pm.ui.player.LyricAlignment
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfigRepository
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import cn.partialy.pm.utils.LyricDisplayPrefs
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LyricSettingsActivity : SubSettingsActivity() {
    override val settingsPageTitle: CharSequence by lazy { getString(R.string.settings_lyrics_title) }

    override fun createRefreshedHeaderView(parent: ViewGroup): View =
        layoutInflater.inflate(R.layout.include_settings_lyric_preview_header, parent, false)

    override fun bindRefreshedHeaderView(view: View) {
        val displayStyle = LyricDisplayPrefs.readStyle(this)
        val effectConfig = LyricEffectConfigRepository.read(this)
        val useWordLyric = LyricDisplayPrefs.isUseWordLyricEnabled(this)

        val styleName = lyricStyleDisplayName(effectConfig.styleId)
        val alignLabel = when (displayStyle.alignment) {
            LyricAlignment.START -> getString(R.string.settings_lyrics_align_left)
            LyricAlignment.CENTER -> getString(R.string.settings_lyrics_align_center)
            LyricAlignment.END -> getString(R.string.settings_lyrics_align_right)
        }
        val metaRes = if (useWordLyric) {
            R.string.settings_lyrics_preview_meta_word
        } else {
            R.string.settings_lyrics_preview_meta_line
        }
        view.findViewById<TextView>(R.id.lyricPreviewMeta).text = getString(metaRes, styleName, alignLabel)

        val gravity = when (displayStyle.alignment) {
            LyricAlignment.START -> Gravity.START
            LyricAlignment.CENTER -> Gravity.CENTER_HORIZONTAL
            LyricAlignment.END -> Gravity.END
        }
        val normalColor = displayStyle.resolvedNormalColor()
        val activeColor = resolvePreviewActiveColor(effectConfig.styleId, displayStyle.currentColorArgb, effectConfig)

        val prev = view.findViewById<TextView>(R.id.lyricPreviewPrevLine)
        val active = view.findViewById<TextView>(R.id.lyricPreviewActiveLine)
        val trans = view.findViewById<TextView>(R.id.lyricPreviewTransLine)
        val next = view.findViewById<TextView>(R.id.lyricPreviewNextLine)

        prev.gravity = gravity
        active.gravity = gravity
        trans.gravity = gravity
        next.gravity = gravity

        prev.setTextColor(normalColor)
        next.setTextColor(normalColor)
        active.setTextColor(activeColor)
        active.setTypeface(null, if (displayStyle.currentLineBold) Typeface.BOLD else Typeface.NORMAL)
    }

    override fun createSettingsSections(): List<SubSettingsSection> {
        val effectConfig = LyricEffectConfigRepository.read(this)
        val statusBarEnabled = StatusBarLyricPrefs.read(this).enabled
        val currentPresets = LyricDisplayPrefs.getCurrentColorArgbPresets(this)
        return listOf(
            SubSettingsSection(
                id = "lyric",
                title = if (isRefreshedLayout) getString(R.string.settings_group_lyrics_display) else null,
                tone = SettingsTone.VIOLET,
                footnote = getString(R.string.settings_lyrics_footnote),
                items = listOf(
                    SubSettingsItem.Navigation(
                        id = "lyric_style",
                        title = getString(R.string.lyric_settings_title),
                        value = lyricStyleDisplayName(effectConfig.styleId),
                        summary = getString(R.string.settings_lyrics_style_summary),
                        iconRes = R.drawable.ic_settings_row_lyrics_24,
                        iconTone = SettingsTone.VIOLET,
                        accentValue = true,
                    ),
                    SubSettingsItem.Navigation(
                        id = ITEM_STATUS_BAR_LYRIC,
                        title = getString(R.string.settings_status_bar_lyric_title),
                        value = getString(
                            if (statusBarEnabled) R.string.settings_lyrics_status_on
                            else R.string.settings_lyrics_status_off,
                        ),
                        summary = getString(R.string.settings_status_bar_lyric_summary),
                        iconRes = R.drawable.ic_status_bar_lyric_24,
                        iconTone = SettingsTone.SKY,
                        accentValue = statusBarEnabled,
                    ),
                    SubSettingsItem.Option(
                        id = ITEM_COLOR_PRESETS,
                        title = getString(R.string.settings_lyric_color_presets_title),
                        value = lyricColorPresetSummary(),
                        summary = getString(R.string.settings_lyrics_color_summary),
                        iconRes = R.drawable.ic_sider_theme_24,
                        iconTone = SettingsTone.ROSE,
                        valueSwatchColors = currentPresets.take(3),
                    ),
                ),
            ),
        )
    }

    override fun onSettingsItemClick(item: SubSettingsItem) {
        when (item.id) {
            "lyric_style" -> LyricStyleSettingsActivity.start(this)
            ITEM_STATUS_BAR_LYRIC -> StatusBarLyricSettingsActivity.start(this)
            ITEM_COLOR_PRESETS -> LyricColorPresetsActivity.start(this)
        }
    }

    private fun lyricStyleDisplayName(styleId: LyricEffectStyleId): String = when (styleId) {
        LyricEffectStyleId.DEFAULT -> getString(R.string.lyric_effect_style_default)
        LyricEffectStyleId.ACCOMPANIST -> getString(R.string.settings_lyrics_style_accompanist)
        LyricEffectStyleId.TYPEWRITER -> getString(R.string.lyric_effect_style_typewriter)
        LyricEffectStyleId.INK -> getString(R.string.lyric_effect_style_ink)
        LyricEffectStyleId.BOUNCE -> getString(R.string.lyric_effect_style_bounce)
        LyricEffectStyleId.SPOTLIGHT -> getString(R.string.lyric_effect_style_spotlight)
        LyricEffectStyleId.NEON -> getString(R.string.lyric_effect_style_neon)
        LyricEffectStyleId.OCEAN -> getString(R.string.lyric_effect_style_ocean)
    }

    private fun resolvePreviewActiveColor(
        styleId: LyricEffectStyleId,
        defaultCurrentColor: Int,
        config: cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfig,
    ): Int = when (styleId) {
        LyricEffectStyleId.DEFAULT,
        LyricEffectStyleId.ACCOMPANIST,
        -> defaultCurrentColor
        LyricEffectStyleId.TYPEWRITER -> config.typewriter.textColorArgb
        LyricEffectStyleId.INK -> config.ink.highlightStartColorArgb
        LyricEffectStyleId.BOUNCE -> config.bounce.activeColorArgb
        LyricEffectStyleId.SPOTLIGHT -> config.spotlight.activeColorArgb
        LyricEffectStyleId.NEON -> config.neon.colorMidArgb
        LyricEffectStyleId.OCEAN -> config.ocean.crestColorArgb
    }

    private fun lyricColorPresetSummary(): String {
        val normalCount = LyricDisplayPrefs.getNormalColorRgbPresets(this).size
        val currentCount = LyricDisplayPrefs.getCurrentColorArgbPresets(this).size
        return getString(R.string.settings_lyric_color_presets_summary, normalCount, currentCount)
    }

    companion object {
        private const val ITEM_STATUS_BAR_LYRIC = "status_bar_lyric"
        private const val ITEM_COLOR_PRESETS = "lyric_color_presets"

        fun start(context: Context) {
            context.startActivity(Intent(context, LyricSettingsActivity::class.java))
            AppActivityTransitions.applyForward(context)
        }
    }
}
