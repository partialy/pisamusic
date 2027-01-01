package cn.partialy.pm.ui.widget

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.partialy.pm.R
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.network.config.MusicSourceRuntime

/**
 * Element UI `el-tag` 风格：细边框 + 浅色底 + 同色字，用于歌曲来源标识。
 */
object SongSourceTagBinder {

    private const val SINGLE_LETTER_TAG_SIZE_DP = 16f

    enum class Surface {
        /** 列表、Sheet 等普通表面 */
        LIST,
        /** 播放页顶栏等深色背景 */
        ON_DARK,
    }

    fun bind(
        tagView: TextView,
        type: SongType,
        surface: Surface = Surface.LIST,
        active: Boolean = true,
        showKuwoMusicServiceLabel: Boolean = false,
        personalCloud: Boolean = false,
        accountStatus: Boolean = false,
        linkedLocalSource: SongType? = null,
        suppressTrialLabel: Boolean = false,
        useFullLabel: Boolean = false,
    ) {
        val ctx = tagView.context
        val inactive = ContextCompat.getColor(ctx, R.color.text_secondary)
        val (border, fill, text) = if (active) colors(ctx, type, surface) else Triple(
            ColorUtils.setAlphaComponent(inactive, 120), ColorUtils.setAlphaComponent(inactive, 16), inactive,
        )
        tagView.visibility = View.VISIBLE
        val personalCloudLabel = when {
            !personalCloud -> null
            type == SongType.KG -> "KC"
            type == SongType.WY -> "YC"
            else -> null
        }
        val compactLocalLabel = if (type == SongType.LOCAL && linkedLocalSource != null && linkedLocalSource != SongType.LOCAL) {
            compactLocalLinkedLabel(ctx, linkedLocalSource)
        } else null
        val sourceLabel = when {
            compactLocalLabel != null -> compactLocalLabel
            personalCloudLabel != null -> personalCloudLabel
            useFullLabel -> fullLabel(type, showKuwoMusicServiceLabel)
            else -> shortLabel(ctx, type, showKuwoMusicServiceLabel)
        }
        val trialLabel = if (accountStatus || personalCloudLabel != null || compactLocalLabel != null || suppressTrialLabel) null
            else MusicSourceRuntime.trialLabel(type, ctx.getString(R.string.music_source_trial_default))
        tagView.text = if (trialLabel != null) ctx.getString(R.string.music_source_trial_tag, sourceLabel, trialLabel) else sourceLabel
        tagView.contentDescription = when (type) {
            SongType.KGL -> fullLabel(type)
            SongType.LOCAL -> linkedLocalSource?.takeUnless { it == SongType.LOCAL }
                ?.let { "${fullLabel(type)} · ${fullLabel(it)}" } ?: fullLabel(type)
            else -> null
        }
        tagView.setTextColor(text)
        tagView.includeFontPadding = false
        val strokePx = dp(ctx, 0.5f).toInt().coerceAtLeast(1)
        val radiusPx = dp(ctx, 1.5f)
        val padH = dp(ctx, 3f).toInt()
        val padV = dp(ctx, 0.5f).toInt().coerceAtLeast(1)
        tagView.minimumHeight = 0
        if (tagView.text.length > 1) {
            tagView.setPadding(padH, padV, padH, padV)
            tagView.gravity = Gravity.CENTER
            tagView.minimumHeight = dp(ctx, SINGLE_LETTER_TAG_SIZE_DP).toInt()
            tagView.updateSize(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        } else {
            val sizePx = dp(ctx, SINGLE_LETTER_TAG_SIZE_DP).toInt()
            tagView.setPadding(0, 0, 0, 0)
            tagView.gravity = Gravity.CENTER
            tagView.updateSize(sizePx, sizePx)
        }
        tagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        tagView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(strokePx, border)
            setColor(fill)
        }
    }

    fun bindSwitchTag(
        tagView: TextView,
        surface: Surface = Surface.ON_DARK,
    ) {
        val ctx = tagView.context
        val primary = com.google.android.material.color.MaterialColors.getColor(
            tagView,
            com.google.android.material.R.attr.colorPrimary,
            ContextCompat.getColor(ctx, R.color.song_tag_kg_text_dark),
        )
        val textColor = if (surface == Surface.ON_DARK) {
            ColorUtils.blendARGB(primary, android.graphics.Color.WHITE, 0.35f)
        } else {
            primary
        }
        val borderColor = ColorUtils.setAlphaComponent(textColor, 190)
        val fillColor = ColorUtils.setAlphaComponent(textColor, 46)

        tagView.visibility = View.VISIBLE
        tagView.text = ctx.getString(R.string.source_tag_switched)
        tagView.setTextColor(textColor)
        tagView.includeFontPadding = false
        val sizePx = dp(ctx, SINGLE_LETTER_TAG_SIZE_DP).toInt()
        tagView.setPadding(0, 0, 0, 0)
        tagView.gravity = Gravity.CENTER
        tagView.minimumHeight = 0
        tagView.updateSize(sizePx, sizePx)
        tagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        tagView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, 1.5f)
            setStroke(dp(ctx, 0.5f).toInt().coerceAtLeast(1), borderColor)
            setColor(fillColor)
        }
    }

    fun hide(tagView: TextView) {
        tagView.visibility = View.GONE
    }

    /** 返回音源在浅/深色普通表面下的标识色，供胶囊圆点等复用。 */
    fun dotColor(context: android.content.Context, type: SongType): Int =
        colors(context, type, Surface.LIST).third

    /** 宽松空间使用完整标签，协议及歌曲身份仍由 SongType 表示。 */
    fun fullLabel(type: SongType, showKuwoMusicServiceLabel: Boolean = false): String = when (type) {
        SongType.KG -> "KG"
        SongType.KGL -> "KL"
        SongType.WY -> "WY"
        SongType.KW -> if (showKuwoMusicServiceLabel) "WN" else "KW"
        SongType.QQ -> "QQ"
        SongType.SODA -> "SD"
        SongType.MIGU -> "MG"
        SongType.QIANQIAN -> "QI"
        SongType.FIVESING -> "5S"
        SongType.BILIBILI -> "BL"
        SongType.APPLE -> "AP"
        SongType.JAMENDO -> "JM"
        SongType.JOOX -> "JX"
        SongType.CLOUD -> "云盘"
        SongType.LOCAL -> "本地"
    }

    fun fullLabel(source: String): String = when (val key = source.trim().lowercase()) {
        "wn", "kw:ms" -> fullLabel(SongType.KW, showKuwoMusicServiceLabel = true)
        "kl", "kgl" -> fullLabel(SongType.KGL)
        "tx" -> fullLabel(SongType.QQ)
        "mg" -> fullLabel(SongType.MIGU)
        else -> SongType.fromCanonicalSourceOrNull(key)?.let { fullLabel(it) } ?: source
    }

    /** 返回音源短标（如 K / Y / W / WN / Q / S / M 等），供音源胶囊等复用。 */
    fun shortLabel(
        context: android.content.Context,
        type: SongType,
        showKuwoMusicServiceLabel: Boolean = false,
    ): String = if (type == SongType.KW && showKuwoMusicServiceLabel) {
        context.getString(R.string.source_tag_kw_music_service)
    } else {
        label(context, type)
    }

    private fun label(context: android.content.Context, type: SongType): String = context.getString(
        when (type) {
            SongType.KG -> R.string.source_tag_kg
            SongType.KGL -> R.string.source_tag_kgl
            SongType.KW -> R.string.source_tag_kw
            SongType.QQ -> R.string.source_tag_qq
            SongType.SODA -> R.string.source_tag_soda
            SongType.MIGU -> R.string.source_tag_migu
            SongType.QIANQIAN -> R.string.source_tag_qianqian
            SongType.FIVESING -> R.string.source_tag_fivesing
            SongType.BILIBILI -> R.string.source_tag_bilibili
            SongType.APPLE -> R.string.source_tag_apple
            SongType.JAMENDO -> R.string.source_tag_jamendo
            SongType.JOOX -> R.string.source_tag_joox
            SongType.WY -> R.string.source_tag_wy
            SongType.CLOUD -> R.string.source_tag_cloud
            SongType.LOCAL -> R.string.source_tag_local
        },
    )

    private fun compactLocalLinkedLabel(context: android.content.Context, linked: SongType): String =
        label(context, SongType.LOCAL) + label(context, linked)

    private fun TextView.updateSize(width: Int, height: Int) {
        layoutParams = layoutParams.apply {
            this.width = width
            this.height = height
        }
    }

    private fun colors(ctx: android.content.Context, type: SongType, surface: Surface): Triple<Int, Int, Int> {
        return when (surface) {
            Surface.LIST -> when (type) {
                SongType.KG -> triple(ctx, R.color.song_tag_kg_border, R.color.song_tag_kg_fill, R.color.song_tag_kg_text)
                SongType.KGL -> triple(ctx, R.color.song_tag_kgl_border, R.color.song_tag_kgl_fill, R.color.song_tag_kgl_text)
                SongType.KW -> triple(ctx, R.color.song_tag_kw_border, R.color.song_tag_kw_fill, R.color.song_tag_kw_text)
                SongType.QQ -> triple(ctx, R.color.song_tag_qq_border, R.color.song_tag_qq_fill, R.color.song_tag_qq_text)
                SongType.SODA -> triple(ctx, R.color.song_tag_soda_border, R.color.song_tag_soda_fill, R.color.song_tag_soda_text)
                SongType.MIGU -> triple(ctx, R.color.song_tag_migu_border, R.color.song_tag_migu_fill, R.color.song_tag_migu_text)
                SongType.QIANQIAN -> triple(ctx, R.color.song_tag_qianqian_border, R.color.song_tag_qianqian_fill, R.color.song_tag_qianqian_text)
                SongType.FIVESING -> triple(ctx, R.color.song_tag_fivesing_border, R.color.song_tag_fivesing_fill, R.color.song_tag_fivesing_text)
                SongType.BILIBILI -> triple(ctx, R.color.song_tag_bilibili_border, R.color.song_tag_bilibili_fill, R.color.song_tag_bilibili_text)
                SongType.APPLE -> triple(ctx, R.color.song_tag_apple_border, R.color.song_tag_apple_fill, R.color.song_tag_apple_text)
                SongType.JAMENDO -> triple(ctx, R.color.song_tag_jamendo_border, R.color.song_tag_jamendo_fill, R.color.song_tag_jamendo_text)
                SongType.JOOX -> triple(ctx, R.color.song_tag_joox_border, R.color.song_tag_joox_fill, R.color.song_tag_joox_text)
                SongType.WY -> triple(ctx, R.color.song_tag_wy_border, R.color.song_tag_wy_fill, R.color.song_tag_wy_text)
                SongType.CLOUD -> triple(ctx, R.color.song_tag_cloud_border, R.color.song_tag_cloud_fill, R.color.song_tag_cloud_text)
                SongType.LOCAL -> triple(ctx, R.color.song_tag_local_border, R.color.song_tag_local_fill, R.color.song_tag_local_text)
            }
            Surface.ON_DARK -> when (type) {
                SongType.KG -> triple(ctx, R.color.song_tag_kg_border_dark, R.color.song_tag_kg_fill_dark, R.color.song_tag_kg_text_dark)
                SongType.KGL -> triple(ctx, R.color.song_tag_kgl_border_dark, R.color.song_tag_kgl_fill_dark, R.color.song_tag_kgl_text_dark)
                SongType.KW -> triple(ctx, R.color.song_tag_kw_border_dark, R.color.song_tag_kw_fill_dark, R.color.song_tag_kw_text_dark)
                SongType.QQ -> triple(ctx, R.color.song_tag_qq_border_dark, R.color.song_tag_qq_fill_dark, R.color.song_tag_qq_text_dark)
                SongType.SODA -> triple(ctx, R.color.song_tag_soda_border_dark, R.color.song_tag_soda_fill_dark, R.color.song_tag_soda_text_dark)
                SongType.MIGU -> triple(ctx, R.color.song_tag_migu_border_dark, R.color.song_tag_migu_fill_dark, R.color.song_tag_migu_text_dark)
                SongType.QIANQIAN -> triple(ctx, R.color.song_tag_qianqian_border_dark, R.color.song_tag_qianqian_fill_dark, R.color.song_tag_qianqian_text_dark)
                SongType.FIVESING -> triple(ctx, R.color.song_tag_fivesing_border_dark, R.color.song_tag_fivesing_fill_dark, R.color.song_tag_fivesing_text_dark)
                SongType.BILIBILI -> triple(ctx, R.color.song_tag_bilibili_border_dark, R.color.song_tag_bilibili_fill_dark, R.color.song_tag_bilibili_text_dark)
                SongType.APPLE -> triple(ctx, R.color.song_tag_apple_border_dark, R.color.song_tag_apple_fill_dark, R.color.song_tag_apple_text_dark)
                SongType.JAMENDO -> triple(ctx, R.color.song_tag_jamendo_border_dark, R.color.song_tag_jamendo_fill_dark, R.color.song_tag_jamendo_text_dark)
                SongType.JOOX -> triple(ctx, R.color.song_tag_joox_border_dark, R.color.song_tag_joox_fill_dark, R.color.song_tag_joox_text_dark)
                SongType.WY -> triple(ctx, R.color.song_tag_wy_border_dark, R.color.song_tag_wy_fill_dark, R.color.song_tag_wy_text_dark)
                SongType.CLOUD -> triple(ctx, R.color.song_tag_cloud_border_dark, R.color.song_tag_cloud_fill_dark, R.color.song_tag_cloud_text_dark)
                SongType.LOCAL -> triple(ctx, R.color.song_tag_local_border_dark, R.color.song_tag_local_fill_dark, R.color.song_tag_local_text_dark)
            }
        }
    }

    private fun triple(ctx: android.content.Context, border: Int, fill: Int, text: Int): Triple<Int, Int, Int> =
        Triple(
            ContextCompat.getColor(ctx, border),
            ContextCompat.getColor(ctx, fill),
            ContextCompat.getColor(ctx, text),
        )

    private fun dp(ctx: android.content.Context, v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)
}
