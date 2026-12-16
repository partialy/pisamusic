package cn.partialy.pm.im

import java.util.Locale

/**
 * 纯 Kotlin IM 附件校验与格式化工具（便于 JVM 单测）。
 */
object ImAttachmentHelper {
    const val DEFAULT_IMAGE_MAX_SIZE_BYTES = 10L * 1024L * 1024L
    const val DEFAULT_FILE_MAX_SIZE_BYTES = 1024L * 1024L * 1024L
    const val IMAGE_COMPRESS_SKIP_BYTES = 300L * 1024L
    const val IMAGE_COMPRESS_MAX_EDGE = 1920
    const val IMAGE_COMPRESS_QUALITY = 90

    private val EXT_REGEX = Regex("^[a-z0-9]{1,16}$")

    private val KNOWN_IMAGE_EXTS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif", "svg",
    )

    private val MIME_TO_EXT = mapOf(
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/bmp" to "bmp",
        "image/avif" to "avif",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "image/svg+xml" to "svg",
        "application/pdf" to "pdf",
        "application/zip" to "zip",
        "application/x-zip-compressed" to "zip",
        "application/x-rar-compressed" to "rar",
        "application/vnd.rar" to "rar",
        "application/x-7z-compressed" to "7z",
        "application/gzip" to "gz",
        "application/x-tar" to "tar",
        "text/plain" to "txt",
        "text/markdown" to "md",
        "text/csv" to "csv",
        "application/json" to "json",
        "application/msword" to "doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.ms-excel" to "xls",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.ms-powerpoint" to "ppt",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "audio/mpeg" to "mp3",
        "audio/flac" to "flac",
        "audio/wav" to "wav",
        "audio/mp4" to "m4a",
        "audio/ogg" to "ogg",
        "video/mp4" to "mp4",
        "video/quicktime" to "mov",
        "video/x-matroska" to "mkv",
        "application/vnd.android.package-archive" to "apk",
    )

    fun normalizeExtension(raw: String?): String {
        val cleaned = raw.orEmpty().trim().trimStart('.').lowercase(Locale.ROOT)
        if (cleaned.isEmpty() || !EXT_REGEX.matches(cleaned)) return ""
        return cleaned
    }

    fun extractExtension(fileName: String?, mimeType: String?): String {
        val base = fileName.orEmpty().trim().substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot > 0 && dot < base.length - 1) {
            val fromName = normalizeExtension(base.substring(dot + 1))
            if (fromName.isNotEmpty()) return fromName
        }
        val normMime = mimeType.orEmpty().trim().lowercase(Locale.ROOT).substringBefore(';').trim()
        return MIME_TO_EXT[normMime].orEmpty()
    }

    private fun aliases(ext: String): List<String> = when (ext) {
        "jpg", "jpeg" -> listOf("jpg", "jpeg")
        "tif", "tiff" -> listOf("tif", "tiff")
        "" -> emptyList()
        else -> listOf(ext)
    }

    fun isExtensionAllowed(ext: String, filterMode: String, filterTypes: List<String>): Boolean {
        val normalizedSet = LinkedHashSet<String>()
        for (item in filterTypes) {
            val n = normalizeExtension(item)
            if (n.isNotEmpty()) normalizedSet.addAll(aliases(n))
        }
        val candidate = normalizeExtension(ext)
        val matched = candidate.isNotEmpty() && aliases(candidate).any { it in normalizedSet }
        return if (ImAttachmentFilterMode.normalize(filterMode) == ImAttachmentFilterMode.WHITELIST) {
            if (normalizedSet.isEmpty()) false else matched
        } else {
            if (normalizedSet.isEmpty()) true else !matched
        }
    }

    fun isWebpAllowed(policy: ImAttachmentPolicyDto): Boolean =
        isExtensionAllowed("webp", policy.filterMode, policy.filterTypes)

    fun validateAttachment(
        kind: String,
        fileName: String?,
        mimeType: String?,
        fileSize: Long,
        policy: ImAttachmentPolicyDto,
    ): String? {
        val sanitized = policy.sanitized()
        if (fileSize <= 0L) return "文件为空，无法发送"
        val limit = if (kind == ImMessageType.IMAGE) sanitized.imageMaxSizeBytes else sanitized.fileMaxSizeBytes
        if (fileSize > limit) {
            val label = if (kind == ImMessageType.IMAGE) "图片" else "文件"
            return "${label}大小不能超过 ${formatFileSize(limit)}"
        }
        val ext = extractExtension(fileName, mimeType)
        if (kind == ImMessageType.IMAGE && (ext.isEmpty() || ext !in KNOWN_IMAGE_EXTS)) {
            return "仅支持发送常见图片格式（JPG/PNG/WebP/GIF 等）"
        }
        if (!isExtensionAllowed(ext, sanitized.filterMode, sanitized.filterTypes)) {
            if (sanitized.filterMode == ImAttachmentFilterMode.WHITELIST && sanitized.filterTypes.isEmpty()) {
                return "管理员当前启用了白名单且未配置允许的类型，暂不可发送"
            }
            val label = if (ext.isNotEmpty()) ".$ext" else "无扩展名"
            return "当前配置不允许发送 $label 类型"
        }
        return null
    }

    fun shouldSkipImageCompression(
        ext: String,
        mimeType: String?,
        fileSize: Long,
        sendOriginal: Boolean,
        policy: ImAttachmentPolicyDto,
    ): Boolean {
        if (sendOriginal) return true
        val normExt = normalizeExtension(ext)
        val normMime = mimeType.orEmpty().lowercase(Locale.ROOT)
        if (normExt == "gif" || normExt == "svg" || normMime == "image/gif" || normMime == "image/svg+xml") {
            return true
        }
        if (fileSize in 1 until IMAGE_COMPRESS_SKIP_BYTES) return true
        if (!isWebpAllowed(policy)) return true
        return false
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val gb = 1024.0 * 1024.0 * 1024.0
        val mb = 1024.0 * 1024.0
        val kb = 1024.0
        return when {
            bytes >= gb -> {
                val v = bytes / gb
                if (v >= 10.0) String.format(Locale.US, "%.1f GB", v) else String.format(Locale.US, "%.2f GB", v)
            }
            bytes >= mb -> {
                val v = bytes / mb
                if (v >= 10.0) String.format(Locale.US, "%.1f MB", v) else String.format(Locale.US, "%.2f MB", v)
            }
            bytes >= kb -> "${Math.round(bytes / kb)} KB"
            else -> "$bytes B"
        }
    }
}
