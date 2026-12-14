package cn.partialy.pm.ui.customsource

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

    fun platformLabel(source: String): String = when (source.lowercase(Locale.US)) {
        "kg" -> "KG"
        "wy" -> "WY"
        "tx", "qq" -> "QQ"
        "kw" -> "KW"
        "mg", "migu" -> "MG"
        else -> source.uppercase(Locale.US)
    }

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

    fun formatError(error: Throwable): String {
        val message = error.message.orEmpty().trim()
        val code = when {
            message.contains("ISOLATED_RUNTIME_PENDING") ->
                "隔离运行服务待接入，暂不执行第三方脚本校验"
            message.contains("TEST_RUNTIME_PENDING") ->
                "隔离运行服务待接入，暂不支持音源能力测试"
            message.contains("SCRIPT_TOO_LARGE") ->
                "脚本体积超过 5 MB 限制"
            message.contains("SCRIPT_LIMIT") ->
                "已达到自定义音源数量上限（50 个）"
            message.contains("DUPLICATE_SCRIPT") ->
                "已存在内容完全相同的脚本，无需重复导入"
            message.contains("SCRIPT_NOT_FOUND") ->
                "未找到该音源，可能已被删除"
            message.contains("SCRIPT_INTEGRITY") ->
                "脚本文件校验失败，本地文件可能已损坏"
            message.contains("INVALID_SCRIPT_IDENTITY") ->
                "脚本版本标识无效"
            message.contains("NO_UPDATE_URL") ->
                "该音源未记录 HTTPS 导入地址，无法在线检查更新"
            message.contains("NO_PREVIOUS_VERSION") ->
                "当前没有可回滚的上一版本"
            message.contains("IMPORT_BUSY") ->
                "已有导入或校验任务正在进行，请稍候"
            message.contains("IMPORT_EXPIRED") ->
                "预览已过期，请重新选择文件或拉取链接"
            message.contains("IMPORT_STALE") ->
                "音源列表已发生变化，请重新预览后再确认"
            message.contains("IMPORT_HTTP_ERROR") ->
                "无法下载远程脚本，请检查链接是否可访问"
            message.contains("PRIVATE_HOST_BLOCKED") || message.contains("LOOPBACK") ->
                "出于安全限制，已拦截本地或内网地址"
            message.contains("REDIRECT_BLOCKED") ->
                "目标链接包含不安全的重定向，已拦截"
            message.contains("INVALID_IMPORT_URL") || message.contains("INVALID_URL") || message.contains("HTTPS_REQUIRED") ->
                "仅支持有效的 HTTPS 链接地址"
            message.contains("INVALID_CAPABILITY") ->
                "脚本未声明受支持的音源平台（KG/WY/QQ/KW/MG）或音质"
            message.contains("INVALID_ORDER") ->
                "排序参数无效，请刷新列表后重试"
            message.contains("ONLY_JS_FILE") ->
                "仅支持选择 .js 脚本文件"
            error is java.nio.charset.CharacterCodingException ->
                "脚本文件编码无效，仅支持 UTF-8 编码的 JS 文件"
            error is java.net.SocketTimeoutException ->
                "请求超时，请检查网络后重试"
            error is java.net.UnknownHostException ->
                "无法解析目标域名，请检查网络连接"
            else -> "操作失败，请稍后重试"
        }
        return code
    }

    private fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)
            .toInt()
}
