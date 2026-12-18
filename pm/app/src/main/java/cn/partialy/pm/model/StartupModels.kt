package cn.partialy.pm.model

import cn.partialy.pm.announcement.ANNOUNCEMENT_VERSION
import cn.partialy.pm.directmessage.DirectMessageUnreadPage
import cn.partialy.pm.feedback.UnreadFeedbackRepliesDto
import cn.partialy.pm.im.StartupImSummaryDto
import cn.partialy.pm.notification.StartupNotificationSummaryDto

data class AndroidStartupRequest(
    val device: DeviceReportRequest,
    val agreementVersion: Long? = null,
    val unreadMessageLimit: Int = 20,
    val unreadFeedbackReplyLimit: Int = 20,
    val sidebarMenuSchemaVersion: Int = 3,
    val announcementVersion: Int = ANNOUNCEMENT_VERSION,
)

data class AndroidStartupResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = true,
    val data: AndroidStartupData,
)

data class StartupAgreementPayload(
    val version: Long = 1L,
    val acceptedUpToDate: Boolean = false,
    val title: String = "",
    val content: String = "",
)

data class StartupAccountPayload(
    val status: String = "none",
    val session: AccountAuthResult? = null,
    val restriction: AccountRestriction? = null,
)

data class AccountRestriction(
    val reason: String,
    val banExpiresAt: Long? = null,
)

data class AndroidStartupData(
    val bootstrap: BootstrapConfigData,
    val update: UpdateInfo,
    val agreement: StartupAgreementPayload,
    val device: DeviceReportResult,
    val announcements: List<AnnouncementItem> = emptyList(),
    val account: StartupAccountPayload = StartupAccountPayload(),
    val unreadMessages: DirectMessageUnreadPage = DirectMessageUnreadPage(),
    // Gson 反射反序列化不会执行构造默认值，旧 Server 未下发该字段时为 null，使用处必须判空。
    val unreadFeedbackReplies: UnreadFeedbackRepliesDto? = null,
    val sidebarMenu: SidebarMenuConfigDto? = null,
    val userPermissions: BootstrapUserPermissions? = null,
    val im: StartupImSummaryDto? = null,
    val notifications: StartupNotificationSummaryDto? = null,
)
