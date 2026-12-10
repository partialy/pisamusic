package cn.partialy.pm.network.checkin

import com.google.gson.annotations.SerializedName

data class CheckinRewardItemDto(
    val day: Int = 1,
    val rewardType: String = "extra_quota",
    val extraQuota: Int = 0,
    val vipDays: Int = 0,
    val vipLevel: Int = 1,
    val label: String = "",
) {
    fun hasExtraQuota(): Boolean =
        (rewardType == "extra_quota" || rewardType == "both") && extraQuota > 0

    fun hasVip(): Boolean =
        (rewardType == "vip" || rewardType == "both") && vipDays > 0

    fun shortLabel(): String = when {
        hasVip() -> "VIP+${vipDays}天"
        hasExtraQuota() -> "+${extraQuota}次"
        label.isNotBlank() -> label.take(6)
        else -> "奖励"
    }

    fun displayLabel(): String {
        if (label.isNotBlank()) return label
        val parts = ArrayList<String>(2)
        if (hasExtraQuota()) parts.add("额外下载 +${extraQuota} 次")
        if (hasVip()) parts.add("VIP ${vipDays} 天")
        return parts.joinToString(" + ").ifBlank { "签到奖励" }
    }
}

data class CheckinLogItemDto(
    val id: String = "",
    val checkinDay: String = "",
    val streakDays: Int = 0,
    val cycleDay: Int = 1,
    val rewardType: String = "extra_quota",
    @SerializedName(value = "extraQuotaGranted", alternate = ["extraQuota"])
    val extraQuotaGranted: Int = 0,
    @SerializedName(value = "vipDaysGranted", alternate = ["vipDays"])
    val vipDaysGranted: Int = 0,
    @SerializedName(value = "vipLevelGranted", alternate = ["vipLevel"])
    val vipLevelGranted: Int = 1,
    val rewardLabel: String = "",
    val createdAt: Long = 0L,
) {
    val extraQuota: Int get() = extraQuotaGranted
    val vipDays: Int get() = vipDaysGranted

    fun displayRewardLabel(): String {
        if (rewardLabel.isNotBlank()) return rewardLabel
        val parts = ArrayList<String>(2)
        if (extraQuotaGranted > 0) parts.add("额外下载 +${extraQuotaGranted} 次")
        if (vipDaysGranted > 0) parts.add("VIP +${vipDaysGranted} 天")
        return parts.joinToString(" + ").ifBlank { "签到奖励" }
    }
}

data class CheckinStatusDto(
    val enabled: Boolean = true,
    val serverDay: String = "",
    val monthKey: String = "",
    val rulesNote: String = "",
    val rewards: List<CheckinRewardItemDto> = emptyList(),
    val isLoggedIn: Boolean = false,
    val checkedInToday: Boolean = false,
    val currentStreak: Int = 0,
    val completedCycleDays: Int = 0,
    val nextCycleDay: Int = 1,
    val totalDays: Int = 0,
    val extraRemaining: Long = 0L,
    val todayReward: CheckinRewardItemDto? = null,
    val monthLogs: List<CheckinLogItemDto> = emptyList(),
    val recentLogs: List<CheckinLogItemDto> = emptyList(),
)

data class CheckinStatusResponse(
    val msg: String = "",
    val code: Int = -1,
    val success: Boolean = false,
    val data: CheckinStatusDto? = null,
)

data class CheckinSubmitData(
    val checkedInToday: Boolean = true,
    val currentStreak: Int = 1,
    val totalDays: Int = 1,
    val extraRemaining: Long = 0L,
    val reward: CheckinRewardItemDto? = null,
    val todayReward: CheckinRewardItemDto? = null,
)

data class CheckinSubmitResponse(
    val msg: String = "",
    val code: Int = -1,
    val success: Boolean = false,
    val data: CheckinSubmitData? = null,
)

data class CheckinHistoryPage(
    val list: List<CheckinLogItemDto> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
)

data class CheckinHistoryResponse(
    val msg: String = "",
    val code: Int = -1,
    val success: Boolean = false,
    val data: CheckinHistoryPage? = null,
)
