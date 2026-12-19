package cn.partialy.pm.notification

import cn.partialy.pm.pmdoc.PmDoc

data class NotificationApiResponse<T>(
    val code: Int = -1,
    val msg: String = "",
    val success: Boolean = false,
    val data: T? = null,
)

data class StartupNotificationSummaryDto(
    val unreadCount: Int = 0,
    val latestAt: Long? = null,
)

data class NotificationListItemDto(
    val id: String = "",
    val category: String = "system",
    val title: String = "",
    val summary: String = "",
    val tone: String = "brand",
    val read: Boolean = false,
    val readAt: Long? = null,
    val createdAt: Long = 0L,
)

data class NotificationListPageDto(
    val list: List<NotificationListItemDto> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
    val unreadCount: Int = 0,
)

data class NotificationDetailDto(
    val id: String = "",
    val category: String = "system",
    val templateCode: String? = null,
    val actionStatus: String? = null,
    val actionLabel: String? = null,
    val title: String = "",
    val summary: String = "",
    val body: PmDoc? = null,
    val tone: String = "brand",
    val read: Boolean = false,
    val readAt: Long? = null,
    val createdAt: Long = 0L,
)

data class Appeal20028ResultDto(
    val passed: Boolean = false,
    val enabled: Boolean = false,
    val status: String = "",
    val message: String = "",
    val checkedAt: Long = 0L,
)

data class NotificationMarkReadResultDto(
    val id: String? = null,
    val markedCount: Int = 0,
    val unreadCount: Int = 0,
    val latestAt: Long? = null,
)

data class NotificationMarkAllReadRequest(
    val category: String? = null,
)

class NotificationApiException(
    val code: Int,
    override val message: String,
) : Exception(message) {
    val isNotFound: Boolean get() = code == 404
    val isUnauthorized: Boolean get() = code == 401
}
