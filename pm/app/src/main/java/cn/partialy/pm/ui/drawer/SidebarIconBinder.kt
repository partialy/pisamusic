package cn.partialy.pm.ui.drawer

import android.content.Context
import android.graphics.Color
import android.content.res.ColorStateList
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import cn.partialy.pm.R
import cn.partialy.pm.model.SidebarBuiltinItemDto
import cn.partialy.pm.model.SidebarMenuItemDto
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import java.nio.ByteBuffer
import java.util.Locale

/**
 * 统一绑定侧栏内置项、横栏及四宫格图标：支持 default、none、preset、svg（含 currentColor 主题替换）与远程 image。
 */
object SidebarIconBinder {

    @Volatile
    private var svgImageLoader: ImageLoader? = null

    private fun imageLoader(context: Context): ImageLoader {
        return svgImageLoader ?: synchronized(this) {
            svgImageLoader ?: ImageLoader.Builder(context.applicationContext)
                .okHttpClient(cn.partialy.pm.logging.network.imageDiagnosticClient)
                .components {
                    add(SvgDecoder.Factory())
                }
                .build()
                .also { svgImageLoader = it }
        }
    }

    fun bindListIcon(imageView: ImageView, item: SidebarMenuItemDto) {
        bindIconSpec(
            imageView = imageView,
            iconType = item.iconType,
            iconValue = item.iconValue,
            tint = resolveTint(imageView.context, item.iconColor, item.id),
            fallbackResId = R.drawable.ic_link_24,
            hideWhenMissing = true,
        )
    }

    fun bindGridIcon(imageView: ImageView, item: SidebarMenuItemDto) {
        bindIconSpec(
            imageView = imageView,
            iconType = item.iconType,
            iconValue = item.iconValue,
            tint = resolveTint(imageView.context, item.iconColor, item.id),
            fallbackResId = R.drawable.ic_link_24,
            hideWhenMissing = false,
        )
    }

    fun bindBuiltinIcon(
        imageView: ImageView,
        item: SidebarBuiltinItemDto,
        @DrawableRes defaultResId: Int,
    ) {
        if (item.iconType.isBlank() || item.iconType == "default") {
            applyTintedDrawable(imageView, defaultResId, resolveTint(imageView.context, item.iconColor, item.key))
            return
        }
        bindIconSpec(
            imageView = imageView,
            iconType = item.iconType,
            iconValue = item.iconValue,
            tint = resolveTint(imageView.context, item.iconColor, item.key),
            fallbackResId = defaultResId,
            hideWhenMissing = item.iconType == "none",
        )
    }

    private fun bindIconSpec(
        imageView: ImageView,
        iconType: String,
        iconValue: String,
        tint: Int,
        @DrawableRes fallbackResId: Int,
        hideWhenMissing: Boolean,
    ) {
        val context = imageView.context
        val applyMissing = {
            if (hideWhenMissing) {
                imageView.setImageDrawable(null)
                imageView.isVisible = false
            } else {
                applyTintedDrawable(imageView, fallbackResId, tint)
            }
        }

        when (iconType) {
            "none" -> applyMissing()

            "preset" -> {
                val resId = SidebarPresetIconRegistry.resolve(iconValue)
                if (resId != null) {
                    applyTintedDrawable(imageView, resId, tint)
                } else {
                    applyMissing()
                }
            }

            "svg" -> {
                val rawSvg = iconValue.trim()
                if (rawSvg.isEmpty()) {
                    applyMissing()
                    return
                }
                imageView.isVisible = true
                ImageViewCompat.setImageTintList(imageView, null)
                val themeHex = String.format(Locale.US, "#%06X", 0xFFFFFF and tint)
                val themedSvg = if (EXPLICIT_COLOR_REGEX.containsMatchIn(rawSvg)) rawSvg
                    else rawSvg.replace(CURRENT_COLOR_REGEX, themeHex)
                val buffer = ByteBuffer.wrap(themedSvg.toByteArray(Charsets.UTF_8))
                val request = ImageRequest.Builder(context)
                    .data(buffer)
                    .target(
                        onSuccess = { drawable -> imageView.setImageDrawable(drawable) },
                        onError = { applyMissing() },
                    )
                    .build()
                imageLoader(context).enqueue(request)
            }

            "image" -> {
                val url = iconValue.trim()
                if (url.isEmpty()) {
                    applyMissing()
                    return
                }
                imageView.isVisible = true
                ImageViewCompat.setImageTintList(imageView, null)
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .target(
                        onSuccess = { drawable -> imageView.setImageDrawable(drawable) },
                        onError = { applyMissing() },
                    )
                    .build()
                imageLoader(context).enqueue(request)
            }

            else -> applyMissing()
        }
    }

    private fun applyTintedDrawable(imageView: ImageView, @DrawableRes resId: Int, tint: Int) {
        imageView.isVisible = true
        ImageViewCompat.setImageTintList(imageView, ColorStateList.valueOf(tint))
        imageView.setImageResource(resId)
    }

    private val palette = intArrayOf(
        R.color.settings_home_icon_playback, R.color.settings_home_icon_lyrics,
        R.color.settings_home_icon_download, R.color.settings_home_icon_theme,
        R.color.settings_home_icon_appearance, R.color.settings_home_icon_data,
        R.color.settings_home_icon_feedback, R.color.settings_home_icon_announcement,
        R.color.settings_home_icon_update,
    )

    private fun resolveTint(context: Context, configured: String?, key: String): Int {
        val color = configured?.trim().orEmpty()
        if (HEX_COLOR_REGEX.matches(color)) return Color.parseColor(color)
        val resource = when (key) {
            SidebarBuiltinKeys.IMPORT_PLAYLISTS -> R.color.settings_home_icon_download
            SidebarBuiltinKeys.FIREFLY, SidebarBuiltinKeys.KL_AUTO -> R.color.settings_home_icon_theme
            SidebarBuiltinKeys.CONTACT_AUTHOR -> R.color.settings_home_icon_playback
            SidebarBuiltinKeys.LINK_IMPORT -> R.color.settings_home_icon_playback
            SidebarBuiltinKeys.SLEEP_TIMER -> R.color.settings_home_icon_lyrics
            SidebarBuiltinKeys.THEME -> R.color.settings_home_icon_appearance
            else -> palette[Math.floorMod(key.hashCode(), palette.size)]
        }
        return ContextCompat.getColor(context, resource)
    }

    private val HEX_COLOR_REGEX = Regex("#[0-9a-fA-F]{6}")
    private val EXPLICIT_COLOR_REGEX = Regex("""(?i)(?<![\w-])color\s*(?:=|:)""")

    private val CURRENT_COLOR_REGEX = Regex("currentColor", RegexOption.IGNORE_CASE)
}
