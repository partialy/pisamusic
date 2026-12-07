package cn.partialy.pm.player.source

import cn.partialy.pm.fault.FaultReportEnvironment
import java.net.URI

data class PlaybackSourceTraceRecord(
    val traceId: String,
    val occurredAt: Long,
    val triggerReason: String,
    val policyRevision: Int,
    val policyMode: String,
    val enteredFallback: Boolean,
    val skipReason: String? = null,
    val tryOrder: String = "",
    val originSource: String,
    val originSongId: String,
    val originTitle: String,
    val originArtist: String,
    val originDurationSec: Int? = null,
    val originInfoJson: String,
    val kwInfoJson: String? = null,
    val wyInfoJson: String? = null,
    val qqInfoJson: String? = null,
    val kgInfoJson: String? = null,
    val extraSourcesJson: String? = null,
    val finalOutcome: String,
    val actualSource: String? = null,
    val actualSongId: String? = null,
    val actualQualityKey: String? = null,
    val isSwitched: Boolean = false,
    val fromMatchCache: Boolean = false,
    val fromPhysicalCache: Boolean = false,
    val failedStage: String? = null,
    val errorSummary: String? = null,
    val totalDurationMs: Long = 0L,
    val timelineJson: String = "[]",
    val isUploaded: Boolean = false,
    val uploadedAt: Long? = null,
)

data class PlaybackSourceTraceUploadEnvironment(
    val platform: String = "android",
    val deviceId: String? = null,
    val appVersion: String,
    val appVersionCode: Long,
    val osVersion: String,
    val deviceModel: String,
    val networkType: String,
) {
    companion object {
        fun fromFaultEnvironment(
            env: FaultReportEnvironment,
            deviceId: String?,
        ): PlaybackSourceTraceUploadEnvironment {
            val combinedModel = listOf(env.brand.trim(), env.model.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" ")
                .ifBlank { env.model.trim() }
            return PlaybackSourceTraceUploadEnvironment(
                platform = "android",
                deviceId = deviceId?.trim()?.takeIf { it.isNotEmpty() },
                appVersion = env.appVersion,
                appVersionCode = env.appVersionCode,
                osVersion = env.osVersion,
                deviceModel = combinedModel.take(128),
                networkType = env.networkType,
            )
        }
    }
}

data class PlaybackSourceTraceUploadItem(
    val traceId: String,
    val occurredAt: Long,
    val triggerReason: String,
    val policyRevision: Int,
    val policyMode: String,
    val enteredFallback: Boolean,
    val skipReason: String?,
    val tryOrder: String,
    val originSource: String,
    val originSongId: String,
    val originTitle: String,
    val originArtist: String,
    val originDurationSec: Int?,
    val originInfoJson: String,
    val kwInfoJson: String?,
    val wyInfoJson: String?,
    val qqInfoJson: String?,
    val kgInfoJson: String?,
    val extraSourcesJson: String?,
    val finalOutcome: String,
    val actualSource: String?,
    val actualSongId: String?,
    val actualQualityKey: String?,
    val isSwitched: Boolean,
    val fromMatchCache: Boolean,
    val fromPhysicalCache: Boolean,
    val failedStage: String?,
    val errorSummary: String?,
    val totalDurationMs: Long,
    val timelineJson: String,
)

data class PlaybackSourceTraceUploadRequest(
    val environment: PlaybackSourceTraceUploadEnvironment,
    val traces: List<PlaybackSourceTraceUploadItem>,
)

data class PlaybackSourceTraceUploadData(
    val receivedCount: Int = 0,
    val acceptedCount: Int = 0,
    val duplicateCount: Int = 0,
    val acceptedTraceIds: List<String> = emptyList(),
)

data class PlaybackSourceTraceUploadResponse(
    val success: Boolean = false,
    val msg: String? = null,
    val data: PlaybackSourceTraceUploadData? = null,
)

fun PlaybackSourceTraceRecord.toUploadItem(): PlaybackSourceTraceUploadItem =
    PlaybackSourceTraceUploadItem(
        traceId = traceId,
        occurredAt = occurredAt,
        triggerReason = triggerReason,
        policyRevision = policyRevision,
        policyMode = policyMode,
        enteredFallback = enteredFallback,
        skipReason = skipReason,
        tryOrder = tryOrder,
        originSource = originSource,
        originSongId = originSongId,
        originTitle = originTitle,
        originArtist = originArtist,
        originDurationSec = originDurationSec,
        originInfoJson = originInfoJson,
        kwInfoJson = kwInfoJson,
        wyInfoJson = wyInfoJson,
        qqInfoJson = qqInfoJson,
        kgInfoJson = kgInfoJson,
        extraSourcesJson = extraSourcesJson,
        finalOutcome = finalOutcome,
        actualSource = actualSource,
        actualSongId = actualSongId,
        actualQualityKey = actualQualityKey,
        isSwitched = isSwitched,
        fromMatchCache = fromMatchCache,
        fromPhysicalCache = fromPhysicalCache,
        failedStage = failedStage,
        errorSummary = errorSummary,
        totalDurationMs = totalDurationMs,
        timelineJson = timelineJson,
    )

internal object PlaybackSourceTraceSanitizer {
    fun stripUrlQuery(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            val authority = uri.authority
            if (!scheme.isNullOrBlank() && !authority.isNullOrBlank()) {
                "$scheme://$authority${uri.path.orEmpty()}"
            } else {
                trimmed.substringBefore('?').substringBefore('#')
            }
        }.getOrElse {
            trimmed.substringBefore('?').substringBefore('#')
        }.take(512)
    }

    fun sanitizeErrorText(raw: String?, maxLen: Int = 320): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cleaned = trimmed.replace(Regex("https?://[^\\s\"']+")) { match ->
            stripUrlQuery(match.value) ?: match.value
        }
        return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen) + "…"
    }
}
