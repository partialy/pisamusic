package cn.partialy.pm.customsource.model

import com.google.gson.annotations.SerializedName

data class CustomSourceProbeAttempt(
    @SerializedName("elapsedMs") val elapsedMs: Long,
    @SerializedName("failure") val failure: String?,
)

data class CustomSourcePlatformProbe(
    @SerializedName("source") val source: String,
    @SerializedName("attempts") val attempts: List<CustomSourceProbeAttempt>,
)

data class CustomSourceTestSummary(
    @SerializedName("platforms") val platforms: List<CustomSourcePlatformProbe> = emptyList(),
    @SerializedName("error") val error: String? = null,
)
