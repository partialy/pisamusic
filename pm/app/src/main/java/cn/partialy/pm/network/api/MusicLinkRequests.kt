package cn.partialy.pm.network.api

import androidx.annotation.Keep

@Keep
data class MusicLinkPlayRequest(val id: String, val quality: String? = null, val extra: Map<String, String>? = null)

@Keep
data class MusicLinkDownloadRequest(val clientBatchId: String, val taskId: String)
