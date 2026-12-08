package cn.partialy.pm.ui.settings

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import cn.partialy.pm.R

/**
 * PM 设置二级页统一语义色映射（对齐 UI_DESIGN_SPEC.md §2.3 五大秩序语义色）。
 * 直接复用全站既有分组竖标 Drawable，新增 32dp 柔雾图标底块与前景色 Token。
 */
enum class SettingsTone(
    @DrawableRes val sectionBarDrawableRes: Int,
    @DrawableRes val iconPillBgRes: Int,
    @ColorRes val iconTintColorRes: Int,
) {
    SKY(
        sectionBarDrawableRes = R.drawable.bg_search_section_bar_sky,
        iconPillBgRes = R.drawable.bg_settings_icon_pill_sky,
        iconTintColorRes = R.color.settings_tone_sky_fg,
    ),
    ROSE(
        sectionBarDrawableRes = R.drawable.bg_search_section_bar_rose,
        iconPillBgRes = R.drawable.bg_settings_icon_pill_rose,
        iconTintColorRes = R.color.settings_tone_rose_fg,
    ),
    VIOLET(
        sectionBarDrawableRes = R.drawable.bg_search_section_bar_violet,
        iconPillBgRes = R.drawable.bg_settings_icon_pill_violet,
        iconTintColorRes = R.color.settings_tone_violet_fg,
    ),
    EMERALD(
        sectionBarDrawableRes = R.drawable.bg_section_bar_emerald,
        iconPillBgRes = R.drawable.bg_settings_icon_pill_emerald,
        iconTintColorRes = R.color.settings_tone_emerald_fg,
    ),
    AMBER(
        sectionBarDrawableRes = R.drawable.bg_playlist_cat_bar_amber,
        iconPillBgRes = R.drawable.bg_settings_icon_pill_amber,
        iconTintColorRes = R.color.settings_tone_amber_fg,
    ),
    NEUTRAL(
        sectionBarDrawableRes = R.drawable.bg_search_section_bar_sky,
        iconPillBgRes = R.drawable.bg_settings_icon_pill_neutral,
        iconTintColorRes = R.color.settings_tone_neutral_fg,
    ),
}
