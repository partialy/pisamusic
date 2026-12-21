package cn.partialy.pm.ui.player.font

import android.graphics.Typeface
import android.text.TextPaint
import android.widget.TextView
import androidx.compose.ui.text.font.FontFamily

enum class LyricFontSource {
    SYSTEM,
    REMOTE,
    LOCAL_IMPORT,
}

data class RemoteLyricFontFile(
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val format: String,
)

data class RemoteLyricFontDto(
    val id: String,
    val name: String,
    val author: String,
    val license: String,
    val description: String,
    val previewText: String,
    val sortOrder: Int,
    val updatedAt: Long,
    val regular: RemoteLyricFontFile,
    val bold: RemoteLyricFontFile?,
)

data class InstalledLyricFontRecord(
    val id: String,
    val name: String,
    val author: String,
    val license: String,
    val description: String,
    val previewText: String,
    val source: LyricFontSource,
    val regularFileName: String,
    val regularSha256: String,
    val regularSizeBytes: Long,
    val boldFileName: String?,
    val boldSha256: String?,
    val boldSizeBytes: Long,
    val installedAt: Long,
)

data class LyricFontCatalogState(
    val remoteItems: List<RemoteLyricFontDto> = emptyList(),
    val installedRecords: Map<String, InstalledLyricFontRecord> = emptyMap(),
    val activeFontId: String = "",
    val downloadProgress: Map<String, Int> = emptyMap(),
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

data class ActiveLyricTypeface(
    val fontId: String,
    val displayName: String,
    val regular: Typeface?,
    val bold: Typeface?,
    val hasDedicatedBold: Boolean,
    val composeFontFamily: FontFamily?,
    val version: Long,
) {
    fun resolveTypeface(wantBold: Boolean): Pair<Typeface, Boolean> {
        val reg = regular ?: return Typeface.DEFAULT to wantBold
        if (!wantBold) return reg to false
        if (hasDedicatedBold && bold != null) return bold to false
        val target = bold ?: reg
        val fakeBold = bold == null || bold === reg
        return target to fakeBold
    }

    fun applyToPaint(paint: TextPaint, wantBold: Boolean) {
        val (tf, fakeBold) = resolveTypeface(wantBold)
        paint.typeface = tf
        paint.isFakeBoldText = fakeBold
    }

    fun applyToTextView(tv: TextView, wantBold: Boolean) {
        val (tf, fakeBold) = resolveTypeface(wantBold)
        tv.typeface = tf
        tv.paint.isFakeBoldText = fakeBold
    }

    companion object {
        val SYSTEM = ActiveLyricTypeface(
            fontId = "",
            displayName = "系统默认",
            regular = null,
            bold = null,
            hasDedicatedBold = false,
            composeFontFamily = null,
            version = 0L,
        )
    }
}
