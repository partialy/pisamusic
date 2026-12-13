package cn.partialy.pm.download.quota

const val DAILY_DOWNLOAD_LIMIT_EXCEEDED = "DAILY_DOWNLOAD_LIMIT_EXCEEDED"
const val DAILY_DOWNLOAD_LIMIT_MESSAGE = "今日下载次数已达上限，请明日再试"

data class SongDownloadItemDto(
    val source: String,
    val songId: String,
    val name: String,
    val singer: String,
    val album: String,
    val cover: String,
    val durationMs: Long?,
    val qualityKey: String,
    val taskId: String? = null,
    val extra: Map<String, String>? = null,
)

data class SongDownloadAcquireRequest(
    val clientBatchId: String,
    val platform: String = "android",
    val items: List<SongDownloadItemDto>,
    val supportsKgLiteFallback: Boolean = true,
)

data class SongDownloadQuotaDimension(
    val limit: Long? = null,
    val used: Long = 0L,
    val remaining: Long? = null,
)

data class DeviceDownloadQuota(
    val daily: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
    val weekly: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
    val monthly: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
    val total: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
    val dailyHardLimit: SongDownloadQuotaDimension? = null,
)

data class SongDownloadQuotaSnapshot(
    val subjectType: String = "device",
    val subjectKey: String = "",
    val isGuest: Boolean = false,
    val overrideEnabled: Boolean = false,
    val extraRemaining: Long = 0L,
    val dailyHardLimit: SongDownloadQuotaDimension? = null,
    val deviceQuota: DeviceDownloadQuota? = null,
    val reason: String? = null,
    val daily: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
    val weekly: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
    val monthly: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
    val total: SongDownloadQuotaDimension = SongDownloadQuotaDimension(),
)

data class SongDownloadAcquireData(
    val allowed: Boolean = false,
    val deduplicated: Boolean = false,
    val batchId: String? = null,
    val chargedCount: Int = 0,
    val requiredCount: Int = 0,
    val downloadProtocolVersion: Int = 2,
    val reason: String? = null,
    val quota: SongDownloadQuotaSnapshot = SongDownloadQuotaSnapshot(),
)

data class SongDownloadAcquireResponse(
    val msg: String = "",
    val code: Int = -1,
    val data: SongDownloadAcquireData? = null,
    val success: Boolean = false,
)

data class SongDownloadQuotaResponse(
    val msg: String = "",
    val code: Int = -1,
    val data: SongDownloadQuotaSnapshot? = null,
    val success: Boolean = false,
)
