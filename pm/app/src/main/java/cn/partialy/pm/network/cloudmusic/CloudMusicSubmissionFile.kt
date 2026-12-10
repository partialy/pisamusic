package cn.partialy.pm.network.cloudmusic

import android.net.Uri

enum class CloudMusicSubmissionFileKind {
    AUDIO,
    COVER,
    LYRICS,
}

/** 页面状态仅保留选中 URI；Repository 的短生命周期上传副本可附带压缩后封面字节。 */
data class CloudMusicSubmissionFile(
    val uri: Uri,
    val displayName: String,
    val size: Long,
    val mimeType: String,
    val kind: CloudMusicSubmissionFileKind,
    internal val preparedBytes: ByteArray? = null,
)
