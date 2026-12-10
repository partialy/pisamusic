package cn.partialy.pm.download.quota

data class ExtraQuotaHistoryItem(
    val id: String = "",
    val delta: Long = 0L,
    val balanceBefore: Long = 0L,
    val balanceAfter: Long = 0L,
    val sourceType: String = "",
    val createdAt: Long = 0L,
) {
    fun sourceLabel(): String = when (sourceType) {
        "register_gift" -> "注册赠送"
        "redeem_code" -> "兑换码"
        "daily_checkin" -> "每日签到"
        "credential_contribution" -> "萤火计划奖励"
        "admin_adjust" -> "管理员调整"
        "download_charge" -> "下载扣减"
        "subject_closed" -> "账号注销"
        "correction" -> "余额修正"
        "benefit_grant" -> "权益发放"
        else -> "其他配额变动"
    }

    fun deltaLabel(): String = if (delta > 0) "+$delta 次" else "$delta 次"
}

data class ExtraQuotaHistoryPage(
    val list: List<ExtraQuotaHistoryItem> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
)

data class ExtraQuotaHistoryResponse(
    val code: Int = -1,
    val msg: String = "",
    val success: Boolean = false,
    val data: ExtraQuotaHistoryPage? = null,
)
