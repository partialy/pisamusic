package cn.partialy.pm.model

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.announcement.AnnouncementActionAdapter
import cn.partialy.pm.announcement.AnnouncementContent
import com.google.gson.annotations.JsonAdapter

/**
 * 启动配置下发响应（兼容 success 字段）。
 */
data class BootstrapConfigResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: BootstrapConfigData,
)

data class BootstrapConfigData(
    val version: String? = null,
    val updatedAt: Long? = null,
    val endpoints: BootstrapEndpoints,
    val gatewaySign: GatewaySignConfig = GatewaySignConfig(),
    val musicService: BootstrapMusicService? = null,
    val musicSources: BootstrapMusicSources? = null,
    val batchDownload: BootstrapBatchDownloadConfig? = null,
    val downloadProtocolVersion: Int? = null,
    val userPermissions: BootstrapUserPermissions? = null,
    val playbackQuality: BootstrapPlaybackQuality? = null,
    val playbackSourceFallback: BootstrapPlaybackSourceFallback? = null,
    val loggingPolicy: BootstrapLoggingPolicyDto? = null,
    val clientRequestCache: ClientRequestCachePolicy? = null,
)

data class ClientRequestCachePolicy(
    val enabled: Boolean = true,
    val pmEnabled: Boolean = true,
    val dailyEnabled: Boolean = true,
    val staleOnError: Boolean = true,
    val epoch: Int = 1,
    val pmDiskMb: Int = 50,
    val cleanupIntervalMin: Int = 120,
    val tierTtlSec: Map<String, Long>? = null,
    val ttlSec: Map<String, Long>? = null,
    val sourceTtlSec: Map<String, Long>? = null,
)

data class BootstrapLoggingPolicyDto(
    val schemaVersion: Int? = null,
    val revision: Long? = null,
    val issuedAt: Long? = null,
    val expiresAt: Long? = null,
    val enabled: Boolean? = null,
    val manualUploadEnabled: Boolean? = null,
    val autoUploadEnabled: Boolean? = null,
    val localStorage: BootstrapLoggingLocalStorageDto? = null,
    val upload: BootstrapLoggingUploadDto? = null,
    val modules: Map<String, BootstrapLoggingModuleDto>? = null,
)

data class BootstrapLoggingLocalStorageDto(
    val softLimitMiB: Int? = null,
    val errorRetentionDays: Int? = null,
)

data class BootstrapLoggingUploadDto(
    val mode: String? = null,
    val intervalMinutes: Int? = null,
    val network: String? = null,
    val requireBatteryNotLow: Boolean? = null,
    val batchMaxEvents: Int? = null,
    val batchMaxBytes: Int? = null,
    val dailyMaxEvents: Int? = null,
    val dailyMaxBytes: Int? = null,
)

data class BootstrapLoggingModuleDto(
    val enabled: Boolean? = null,
    val captureMinLevel: String? = null,
    val manualUploadEnabled: Boolean? = null,
    val autoUploadEnabled: Boolean? = null,
    val autoUploadMinLevel: String? = null,
    val trigger: String? = null,
    val localRetentionDays: Int? = null,
    val sampleRate: Double? = null,
    val includeRelatedContext: Boolean? = null,
    val detail: String? = null,
)

data class BootstrapPlaybackSourceFallback(
    val schemaVersion: Int? = null,
    val revision: Int? = null,
    val rules: Map<String, BootstrapPlaybackSourceFallbackRule>? = null,
)

data class BootstrapPlaybackSourceFallbackRule(
    val enabled: Boolean? = null,
    val mode: String? = null,
    val sources: List<String>? = null,
    val sourcesWithKgLite: List<String>? = null,
    val minMatchScore: Double? = null,
    val maxDurationDiffSec: Int? = null,
    val searchLimit: Int? = null,
    val matchCacheTtlSec: Int? = null,
    val negativeCacheTtlSec: Int? = null,
)


data class BootstrapVipPrivileges(
    val unrestrictedPlaybackQuality: Boolean = false,
    val bypassPlaybackFallback: Boolean = false,
    val bypassDownloadFallback: Boolean = false,
    val bypassDailyHardLimit: Boolean = false,
    val bypassDeviceQuota: Boolean = false,
)

data class BootstrapUserPermissions(
    val policyRevision: Int? = null,
    val playEnabled: Boolean? = null,
    val downloadEnabled: Boolean = true,
    val modules: Map<String, Boolean>? = null,
    val vipPrivileges: BootstrapVipPrivileges? = null,
) {
    fun isPlayEnabled(): Boolean = playEnabled != false
    fun isModuleEnabled(key: String): Boolean = modules?.get(key) != false
}

data class BootstrapPlaybackQuality(
    val nonVipQualityCount: Int? = null,
    val lowestQualityRouteEnabled: Boolean? = null,
    val wyRealIp: String? = null,
)

data class UserPermissionsRefreshData(
    val policyRevision: Int? = null,
    val playEnabled: Boolean? = null,
    val downloadEnabled: Boolean = true,
    val modules: Map<String, Boolean>? = null,
    val vipPrivileges: BootstrapVipPrivileges? = null,
    val musicSources: BootstrapMusicSources? = null,
    val playbackQuality: BootstrapPlaybackQuality? = null,
    val playbackSourceFallback: BootstrapPlaybackSourceFallback? = null,
)

data class UserPermissionsResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: UserPermissionsRefreshData? = null,
)

data class BootstrapBatchDownloadConfig(
    val standardMax: Int? = null,
    val vipLevelMax: Map<String, Int>? = null,
)

data class BootstrapEndpoints(
    val kgBaseUrl: String,
    val wyBaseUrl: String,
    val proxyBaseUrl: String,
    val kwBaseUrl: String,
    val kgSongUrl: String,
    val wySongUrl: String,
    val wySongUrlV1: String,
    val msBaseUrl: String? = null,
)

data class BootstrapMusicService(val enabledSources: List<String>? = null)

data class BootstrapMusicSources(
    val sources: Map<String, BootstrapMusicSource>?,
    val kuwo: BootstrapKuwoRoutes?,
    val qualities: Map<String, List<BootstrapMusicQuality>>? = null,
    val apiRouteMode: String? = null,
    val apiRouteRevision: Long? = null,
)

data class BootstrapMusicQuality(
    val key: String?,
    val value: String?,
    val label: String?,
    val rank: Int?,
    val downloadable: Boolean?,
)

data class BootstrapMusicSource(
    val enabled: Boolean,
    val trial: Boolean,
    val capabilities: List<String>?,
    val serviceBaseUrl: String?,
    val trialLabel: String? = null,
)

data class BootstrapKuwoRoutes(
    val legacySearch: Boolean,
    val musicServiceSearch: Boolean,
    val playbackRoute: String?,
)

data class GatewaySignConfig(
    val secret: String = "",
    val `as`: String = "",
)

data class CheckUpdateResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: UpdateInfo,
)

data class DiscoverResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: DiscoverInfo,
)

data class DiscoverInfo(
    val url: String,
    val updatedAt: Long,
    val businessH5: Boolean = false,
    val nativeLayout: DiscoverNativeLayoutDto? = null,
)

data class UpdateInfo(
    val latestVersion: String? = null,
    val updateTime: String? = null,
    val forceUpdate: Boolean = false,
    val downloadUrl: String? = null,
    val officialUrl: String? = null,
    val updateContent: String? = null,
    val appName: String? = null,
    val appIconUrl: String? = null,
    val previewImages: List<String>? = null,
    val skipButtonText: String? = null,
    val skipButtonColor: String? = null,
    val updateButtonText: String? = null,
    val updateButtonColor: String? = null,
    val backupButtonText: String? = null,
    val backupButtonColor: String? = null,
    val backupDownloadAvailable: Boolean = false,
    val backupDownloadUrl: String? = null,
    val backupDownloadResolveUrl: String? = null,
) {
    fun hasBackupDownload(): Boolean =
        backupDownloadAvailable &&
            (!backupDownloadResolveUrl.isNullOrBlank() || !backupDownloadUrl.isNullOrBlank())

    fun safePreviewImages(): List<String> =
        previewImages.orEmpty().mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct()
}

data class BackupDownloadUrlResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: BackupDownloadUrlData? = null,
)

data class BackupDownloadUrlData(
    val url: String = "",
    val proxied: Boolean = false,
    val expiresAt: Long? = null,
)

data class AgreementResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AgreementInfo,
)

data class AgreementInfo(
    val title: String,
    val content: String,
    val version: Long = 1L,
)

data class AboutResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: AboutInfo,
)

data class AboutInfo(
    val appName: String,
    val websiteLabel: String,
    val websiteUrl: String,
    val description: String,
    val team: String,
    val copyright: String,
    val contact: cn.partialy.pm.announcement.AnnouncementContent? = null,
    val agreement: AgreementInfo? = null,
    val privacy: AgreementInfo? = null,
)

data class AnnouncementResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: List<AnnouncementItem>,
)

data class AnnouncementReadRequest(
    val platform: String,
)

data class AnnouncementReadResult(
    val announcementId: String = "",
    val readAt: Long = 0L,
    val recorded: Boolean = false,
)

data class AnnouncementReadResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: AnnouncementReadResult? = null,
)

data class DynamicConfigResponse(
    val msg: String,
    val code: Int,
    val success: Boolean = true,
    val data: DynamicConfigInfo,
)

data class DynamicConfigInfo(
    val id: String,
    val type: String,
    val content: String,
)

/** 反馈表单配置：类型列表与三项限制由后端下发 */
data class FeedbackFormConfigResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: FeedbackFormConfigDto? = null,
)

data class FeedbackFormTypeOptionDto(
    val value: String = "",
    val label: String = "",
    val hint: String = "",
)

data class FeedbackFormConfigDto(
    val types: List<FeedbackFormTypeOptionDto>? = null,
    val maxDescriptionLength: Int = 500,
    val maxImageBytes: Int = 5 * 1024 * 1024,
    val maxImages: Int = 3,
)

data class FeedbackMarkReadResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: FeedbackMarkReadResult? = null,
)

data class FeedbackMarkReadResult(
    val marked: Int = 0,
)

data class AnnouncementItem(
    val id: String,
    val content: AnnouncementContent,
    val time: String,
    val publisher: String,
    val confirmText: String = "我知道了",
    val showEveryTime: Boolean = false,
    val showGotoButton: Boolean = false,
    val enabled: Boolean = true,
    val waitSeconds: Int = 0,
    @JsonAdapter(AnnouncementActionAdapter::class)
    val gotoAction: PmActionBinding? = null,
)
