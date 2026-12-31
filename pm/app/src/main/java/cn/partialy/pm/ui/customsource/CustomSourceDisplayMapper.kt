package cn.partialy.pm.ui.customsource

import cn.partialy.pm.ui.widget.SongSourceTagBinder
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.customsource.model.SourceCapability
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object CustomSourceDisplayMapper {

    val platformOrder: List<String> = listOf("kg", "wy", "tx", "kw", "mg")
    val qualityOrder: List<String> = listOf("128k", "320k", "flac", "flac24bit")

    data class ModeDisplay(
        val mode: ProviderMode,
        val label: String,
        val summary: String,
    )

    val providerModes: List<ModeDisplay> = listOf(
        ModeDisplay(ProviderMode.builtin, "仅内置音源", "始终使用内置音源，不调用自定义脚本"),
        ModeDisplay(ProviderMode.custom_first, "自定义优先", "按优先级尝试自定义音源，失败后回退内置"),
        ModeDisplay(ProviderMode.builtin_first, "内置优先", "优先使用内置音源，失败后尝试自定义音源"),
        ModeDisplay(ProviderMode.custom_only, "仅自定义音源", "支持平台仅使用自定义音源，不回退内置"),
    )

    fun modeLabel(mode: ProviderMode): String =
        providerModes.firstOrNull { it.mode == mode }?.label ?: "自定义优先"

    fun platformLabel(source: String): String = SongSourceTagBinder.fullLabel(source.uppercase(Locale.US))

    fun qualityLabel(quality: String, detailed: Boolean = false): String = when (quality) {
        "128k" -> if (detailed) "标准 128k" else "128k"
        "320k" -> if (detailed) "高品 320k" else "320k"
        "flac" -> if (detailed) "无损 FLAC" else "FLAC"
        "flac24bit" -> "Hi-Res"
        else -> quality
    }

    fun sortCapabilities(capabilities: List<SourceCapability>): List<SourceCapability> =
        capabilities.sortedBy { cap ->
            val idx = platformOrder.indexOf(cap.source.lowercase(Locale.US))
            if (idx == -1) 99 else idx
        }

    fun distinctQualities(capabilities: List<SourceCapability>): List<String> {
        val set = capabilities.flatMap { it.qualities }.toSet()
        return qualityOrder.filter { it in set }
    }

    fun bindPlatformBadge(tagView: TextView, source: String) {
        val ctx = tagView.context
        val (borderRes, fillRes, textRes) = when (source.lowercase(Locale.US)) {
            "kg" -> Triple(R.color.song_tag_kg_border, R.color.song_tag_kg_fill, R.color.song_tag_kg_text)
            "wy" -> Triple(R.color.song_tag_wy_border, R.color.song_tag_wy_fill, R.color.song_tag_wy_text)
            "tx", "qq" -> Triple(R.color.song_tag_qq_border, R.color.song_tag_qq_fill, R.color.song_tag_qq_text)
            "kw" -> Triple(R.color.song_tag_kw_border, R.color.song_tag_kw_fill, R.color.song_tag_kw_text)
            "mg", "migu" -> Triple(R.color.song_tag_migu_border, R.color.song_tag_migu_fill, R.color.song_tag_migu_text)
            else -> Triple(R.color.settings_card_inset_divider, R.color.settings_tone_neutral_bg, R.color.search_text_secondary)
        }
        tagView.text = platformLabel(source)
        tagView.setTextColor(ContextCompat.getColor(ctx, textRes))
        tagView.includeFontPadding = false
        tagView.gravity = Gravity.CENTER
        tagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        val padH = dp(ctx, 6f)
        val padV = dp(ctx, 2f)
        tagView.setPadding(padH, padV, padH, padV)
        tagView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, 4f).toFloat()
            setStroke(dp(ctx, 0.75f).coerceAtLeast(1), ContextCompat.getColor(ctx, borderRes))
            setColor(ContextCompat.getColor(ctx, fillRes))
        }
    }

    fun createQualityPill(context: Context, quality: String, detailed: Boolean = false): TextView =
        TextView(context).apply {
            text = qualityLabel(quality, detailed)
            setTextColor(ContextCompat.getColor(context, R.color.search_text_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            val padH = dp(context, 6f)
            val padV = dp(context, 2f)
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 4f).toFloat()
                setColor(ContextCompat.getColor(context, R.color.settings_tone_neutral_bg))
            }
        }

    fun validateHttpsUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "请输入 HTTPS 链接地址"
        if (trimmed.length > 8192) return "链接地址过长"
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return "链接格式无效，请输入完整的 HTTPS 地址"
        if (!uri.scheme.equals("https", ignoreCase = true)) return "仅支持 HTTPS 链接导入"
        if (uri.userInfo != null) return "链接不允许包含账号凭据"
        if (uri.host.isNullOrBlank()) return "请输入有效的 HTTPS 链接地址"
        return null
    }

    fun formatBytes(bytes: Int): String {
        if (bytes < 0) return "-"
        if (bytes < 1024) return "$bytes B"
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    fun formatTimestamp(timestampMs: Long): String {
        if (timestampMs <= 0L) return "-"
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatProbeSeconds(elapsedMs: Long): String =
        String.format(Locale.ROOT, "%.3f", elapsedMs / 1000.0).trimEnd('0').trimEnd('.')

    fun formatError(error: Throwable): String = cn.partialy.pm.customsource.CustomSourceErrors.describe(error)

    private fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)
            .toInt()
}
