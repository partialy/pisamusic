package cn.partialy.pm.ui.discover.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import cn.partialy.pm.R

internal data class DiscoverToneColors(
    @ColorInt val cardStart: Int,
    @ColorInt val cardCenter: Int,
    @ColorInt val cardEnd: Int,
    @ColorInt val stroke: Int,
    @ColorInt val iconStart: Int,
    @ColorInt val iconEnd: Int,
    @ColorInt val accent: Int,
)

internal object DiscoverSemanticPalette {

    fun tone(context: Context, key: String): DiscoverToneColors = when (key) {
        "rose" -> DiscoverToneColors(
            cardStart = c(context, R.color.mine_card_rose_start),
            cardCenter = c(context, R.color.mine_card_rose_center),
            cardEnd = c(context, R.color.mine_card_rose_end),
            stroke = c(context, R.color.mine_card_rose_stroke),
            iconStart = c(context, R.color.mine_card_rose_icon_start),
            iconEnd = c(context, R.color.mine_card_rose_icon_end),
            accent = c(context, R.color.mine_card_rose_accent),
        )
        "violet" -> DiscoverToneColors(
            cardStart = c(context, R.color.home_card_violet_start),
            cardCenter = c(context, R.color.home_card_violet_center),
            cardEnd = c(context, R.color.home_card_violet_end),
            stroke = c(context, R.color.home_card_violet_stroke),
            iconStart = c(context, R.color.home_card_violet_icon_start),
            iconEnd = c(context, R.color.home_card_violet_icon_end),
            accent = c(context, R.color.discover_violet_accent),
        )
        "emerald" -> DiscoverToneColors(
            cardStart = c(context, R.color.mine_card_emerald_start),
            cardCenter = c(context, R.color.mine_card_emerald_center),
            cardEnd = c(context, R.color.mine_card_emerald_end),
            stroke = c(context, R.color.mine_card_emerald_stroke),
            iconStart = c(context, R.color.mine_card_emerald_icon_start),
            iconEnd = c(context, R.color.mine_card_emerald_icon_end),
            accent = c(context, R.color.discover_emerald_accent),
        )
        "amber" -> DiscoverToneColors(
            cardStart = c(context, R.color.mine_card_amber_start),
            cardCenter = c(context, R.color.mine_card_amber_center),
            cardEnd = c(context, R.color.mine_card_amber_end),
            stroke = c(context, R.color.mine_card_amber_stroke),
            iconStart = c(context, R.color.mine_card_amber_icon_start),
            iconEnd = c(context, R.color.mine_card_amber_icon_end),
            accent = c(context, R.color.discover_amber_accent),
        )
        else -> DiscoverToneColors(
            cardStart = c(context, R.color.mine_card_sky_start),
            cardCenter = c(context, R.color.mine_card_sky_center),
            cardEnd = c(context, R.color.mine_card_sky_end),
            stroke = c(context, R.color.mine_card_sky_stroke),
            iconStart = c(context, R.color.mine_card_sky_icon_start),
            iconEnd = c(context, R.color.mine_card_sky_icon_end),
            accent = c(context, R.color.discover_sky_accent),
        )
    }

    fun cardBackground(context: Context, toneKey: String, radiusDp: Float = 16f): GradientDrawable {
        val t = tone(context, toneKey)
        val density = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(t.cardStart, t.cardCenter, t.cardEnd),
        ).apply {
            cornerRadius = radiusDp * density
            setStroke((1f * density).toInt().coerceAtLeast(1), t.stroke)
        }
    }

    fun iconBackground(context: Context, toneKey: String, radiusDp: Float = 10f): GradientDrawable {
        val t = tone(context, toneKey)
        val density = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(t.iconStart, t.iconEnd),
        ).apply {
            cornerRadius = radiusDp * density
        }
    }

    fun ctaPillBackground(context: Context, toneKey: String): GradientDrawable {
        val t = tone(context, toneKey)
        val density = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(t.iconStart, t.iconEnd),
        ).apply {
            cornerRadius = 999f * density
        }
    }

    fun pillBackground(@ColorInt fill: Int, @ColorInt stroke: Int = Color.TRANSPARENT, strokePx: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * 3f
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, stroke)
        }

    fun noticeBadgeColors(context: Context, toneKey: String): Pair<Int, Int> = when (toneKey) {
        "amber" -> withAlpha(c(context, R.color.discover_amber_accent), 38) to c(context, R.color.discover_amber_accent)
        "rose" -> withAlpha(c(context, R.color.mine_card_rose_accent), 38) to c(context, R.color.mine_card_rose_accent)
        "emerald" -> withAlpha(c(context, R.color.discover_emerald_accent), 38) to c(context, R.color.discover_emerald_accent)
        "violet" -> withAlpha(c(context, R.color.discover_violet_accent), 38) to c(context, R.color.discover_violet_accent)
        "sky" -> withAlpha(c(context, R.color.discover_sky_accent), 38) to c(context, R.color.discover_sky_accent)
        else -> c(context, R.color.mine_refreshed_brand_soft) to c(context, R.color.mine_refreshed_brand)
    }

    @DrawableRes
    fun serviceIconRes(iconKey: String): Int = when (iconKey) {
        "download" -> R.drawable.ic_download_24
        "upload" -> R.drawable.ic_cloud_upload_24
        "chat" -> R.drawable.ic_sider_feedback_24
        "star" -> R.drawable.ic_mine_card_playlist_star_24
        "headphones", "compass" -> R.drawable.ic_music_note_24
        "ticket", "gift" -> R.drawable.ic_mine_card_playlist_star_24
        else -> R.drawable.ic_music_note_24
    }

    fun withAlpha(@ColorInt color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    @ColorInt
    private fun c(context: Context, resId: Int): Int = ContextCompat.getColor(context, resId)
}
