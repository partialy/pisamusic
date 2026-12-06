package cn.partialy.pm.network.checkin

data class CheckinRewardItemDto(
    val day: Int = 1,
    val rewardType: String = "extra_quota",
    val extraQuota: Int = 0,
    val vipDays: Int = 0,
    val vipLevel: Int = 1,
    val label: String = "",
)

data class CheckinLogItemDto(
    val id: String = "",
    val checkinDay: String = "",
    val streakDays: Int = 0,
    val cycleDay: Int = 1,
    val rewardType: String = "extra_quota",
    val extraQuota: Int = 0,
    val vipDays: Int = 0,
    val vipLevel: Int = 1,
    val rewardLabel: String = "",
    val createdAt: Long = 0L,
)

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
