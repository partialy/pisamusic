package cn.partialy.pm.im

object ImRole {
    const val USER = "user"
    const val AUTHOR = "author"
    const val GUEST = "guest"
}

object ImMessageType {
    const val TEXT = "text"
    const val IMAGE = "image"
    const val FILE = "file"
}

object ImMessageVisibility {
    const val VISIBLE = "visible"
    const val HIDDEN = "hidden"
    const val DELETED = "deleted"
}

object ImMessageModerationAction {
    const val HIDE = "hide"
    const val UNHIDE = "unhide"
    const val DELETE = "delete"
}

object ImAttachmentFilterMode {
    const val BLACKLIST = "blacklist"
    const val WHITELIST = "whitelist"

    fun normalize(raw: String?): String =
        if (raw == WHITELIST) WHITELIST else BLACKLIST
}

object ImErrorCodes {
    const val IM_DISABLED = "IM_DISABLED"
    const val IM_AUTHOR_UNAVAILABLE = "IM_AUTHOR_UNAVAILABLE"
    const val IM_ARCHIVED = "IM_ARCHIVED"
    const val IM_FORBIDDEN = "IM_FORBIDDEN"
    const val IM_MUTED = "IM_MUTED"
    const val IM_RATE_LIMITED = "IM_RATE_LIMITED"
    const val IM_MESSAGE_TOO_LONG = "IM_MESSAGE_TOO_LONG"
    const val IM_IDEMPOTENCY_CONFLICT = "IM_IDEMPOTENCY_CONFLICT"
    const val IM_CONFIG_CONFLICT = "IM_CONFIG_CONFLICT"
    const val IM_UNAUTHORIZED = "IM_UNAUTHORIZED"
    const val IM_INVALID_PARAM = "IM_INVALID_PARAM"
    const val IM_NOT_FOUND = "IM_NOT_FOUND"
    const val ACCOUNT_BANNED = "ACCOUNT_BANNED"
    const val SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE"
    const val SETUP_REQUIRED = "SETUP_REQUIRED"
    const val SOCKET_DISCONNECTED = "SOCKET_DISCONNECTED"
    const val SOCKET_TIMEOUT = "SOCKET_TIMEOUT"

    /** 握手阶段返回这些错误码时阻断自动重连，避免无效风暴。 */
    val FATAL_CONNECT_ERRORS: Set<String> = setOf(
        IM_UNAUTHORIZED,
        ACCOUNT_BANNED,
        IM_DISABLED,
        IM_AUTHOR_UNAVAILABLE,
        SETUP_REQUIRED,
    )
}

enum class ImConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
}

enum class ImMessageSendStatus {
    SENDING,
    SENT,
    READ,
    FAILED,
}

object ImSystemNotificationStyle {
    const val HEADS_UP = "heads_up"
    const val STATUS_BAR = "status_bar"

    fun normalize(raw: String?): String =
        if (raw == STATUS_BAR) STATUS_BAR else HEADS_UP
}

data class ImSystemNotificationConfig(
    val enabled: Boolean = true,
    val style: String = ImSystemNotificationStyle.HEADS_UP,
    val badgeEnabled: Boolean = true,
    val hideContent: Boolean = false,
)

data class ImAttachmentPolicyDto(
    val imageMaxSizeBytes: Long = ImAttachmentHelper.DEFAULT_IMAGE_MAX_SIZE_BYTES,
    val fileMaxSizeBytes: Long = ImAttachmentHelper.DEFAULT_FILE_MAX_SIZE_BYTES,
    val filterMode: String = ImAttachmentFilterMode.BLACKLIST,
    val filterTypes: List<String> = emptyList(),
) {
    fun sanitized(): ImAttachmentPolicyDto = ImAttachmentPolicyDto(
        imageMaxSizeBytes = imageMaxSizeBytes.takeIf { it > 0L } ?: ImAttachmentHelper.DEFAULT_IMAGE_MAX_SIZE_BYTES,
        fileMaxSizeBytes = fileMaxSizeBytes.takeIf { it > 0L } ?: ImAttachmentHelper.DEFAULT_FILE_MAX_SIZE_BYTES,
        filterMode = ImAttachmentFilterMode.normalize(filterMode),
        filterTypes = filterTypes.orEmpty().mapNotNull { ImAttachmentHelper.normalizeExtension(it).takeIf(String::isNotEmpty) }.distinct(),
    )
}

data class ImReleasePolicy(
    val autoReleaseEnabled: Boolean = true,
    val releaseDelaySeconds: Int = 120,
    val persistentWsEnabled: Boolean = false,
) {
    val sanitizedDelaySeconds: Int
        get() = releaseDelaySeconds.coerceIn(0, 86_400)
}

data class StartupImAuthorDto(
    val id: String = "",
    val nickname: String = "",
    val avatar: String = "",
    val profileRevision: Long = 1L,
    val official: Boolean = true,
) {
    fun toPeerProfile(resolveUrl: (String) -> String = { it }): ImPeerProfile = ImPeerProfile(
        userId = id,
        displayName = nickname.ifBlank { "作者" },
        avatarUrl = avatar.takeIf { it.isNotBlank() }?.let(resolveUrl).orEmpty(),
        isOfficial = official,
        profileRevision = profileRevision,
    )
}

/**
 * `/api/config/android-startup` 返回的 `data.im` 摘要。
 * 注意：`available == false` 时表示服务端读取异常，客户端绝不可将本地未读清零。
 */
data class StartupImSummaryDto(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val role: String = ImRole.GUEST,
    val author: StartupImAuthorDto? = null,
    val authorEpoch: Int = 0,
    val configRevision: Int = 0,
    val autoReleaseEnabled: Boolean = true,
    val releaseDelaySeconds: Int = 120,
    val maxTextLength: Int = 2000,
    val persistentWsEnabled: Boolean = false,
    val systemNotificationEnabled: Boolean? = null,
    val systemNotificationStyle: String? = null,
    val systemNotificationBadgeEnabled: Boolean? = null,
    val systemNotificationHideContent: Boolean? = null,
    val attachmentPolicy: ImAttachmentPolicyDto? = null,
    val unreadCount: Int? = null,
    val activeUnreadCount: Int? = null,
    val archivedUnreadCount: Int? = null,
    val unreadVersion: Long? = null,
) {
    fun notificationConfig(): ImSystemNotificationConfig = ImSystemNotificationConfig(
        enabled = systemNotificationEnabled ?: true,
        style = ImSystemNotificationStyle.normalize(systemNotificationStyle),
        badgeEnabled = systemNotificationBadgeEnabled ?: true,
        hideContent = systemNotificationHideContent ?: false,
    )
}

data class ImApiResponse<T>(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = false,
    val data: T? = null,
)

data class ImPeerProfile(
    val userId: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val isOfficial: Boolean = false,
    val profileRevision: Long = 0L,
)

data class ImMuteInfo(
    val muted: Boolean = false,
    val mutedUntil: Long? = null,
    val forever: Boolean = false,
    val reason: String = "",
    val updatedBy: String? = null,
    val updatedAt: Long? = null,
) {
    fun isEffectivelyMuted(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!muted) return false
        if (forever) return true
        val until = mutedUntil ?: return true
        return until > nowMs
    }
}

data class ImLastMessageSummary(
    val seq: Long = 0L,
    val type: String = ImMessageType.TEXT,
    val preview: String = "",
    val createdAt: Long = 0L,
)

data class ImPresence(
    val online: Boolean = false,
)

data class ImConversationDto(
    val id: String? = null,
    val rowKey: String = "",
    val type: String = "author",
    val conversationKey: String = "",
    val authorEpoch: Int = 0,
    val isVirtual: Boolean = false,
    val isPinned: Boolean = false,
    val archived: Boolean = false,
    val peerProfile: ImPeerProfile = ImPeerProfile(),
    val lastSeq: Long = 0L,
    val lastReadSeq: Long = 0L,
    val peerLastReadSeq: Long = 0L,
    val unreadCount: Int = 0,
    val unreadVersion: Long = 1L,
    val presence: ImPresence = ImPresence(),
    val lastMessage: ImLastMessageSummary? = null,
    val muted: ImMuteInfo? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val stableKey: String
        get() = rowKey.ifBlank { id ?: conversationKey }

    val safePeerProfile: ImPeerProfile
        get() = (peerProfile as ImPeerProfile?) ?: ImPeerProfile()

    val safePresence: ImPresence
        get() = (presence as ImPresence?) ?: ImPresence()
}

data class ImMessagePayloadDto(
    val kind: String = "",
    val fileId: String = "",
    val url: String = "",
    val fileName: String = "",
    val ext: String = "",
    val mimeType: String = "",
    val fileSize: Long = 0L,
    val width: Int? = null,
    val height: Int? = null,
    val isOriginal: Boolean? = null,
)

data class ImMessageDto(
    val id: String = "",
    val conversationId: String = "",
    val seq: Long = 0L,
    val senderUserId: String = "",
    val clientMessageId: String = "",
    val messageType: String = ImMessageType.TEXT,
    val content: String = "",
    val payload: ImMessagePayloadDto? = null,
    val visibility: String? = null,
    val moderatedBy: String? = null,
    val moderatedAt: Long? = null,
    val createdAt: Long = 0L,
    /** 仅客户端本地发送状态（Gson 反序列化服务端消息时为 null，走 [effectiveSendStatus] 兜底 SENT）。 */
    @Transient val localStatus: ImMessageSendStatus? = null,
    @Transient val failureReason: String? = null,
    @Transient val localUploadPercent: Int? = null,
    @Transient val localFileId: String? = null,
    @Transient val localIsOriginal: Boolean? = null,
    @Transient val localPreviewUri: String? = null,
) {
    val effectiveSendStatus: ImMessageSendStatus
        get() = localStatus ?: ImMessageSendStatus.SENT

    val isHidden: Boolean
        get() = visibility == ImMessageVisibility.HIDDEN

    val isImage: Boolean
        get() = messageType == ImMessageType.IMAGE

    val isFile: Boolean
        get() = messageType == ImMessageType.FILE

    fun displayPreview(): String = when (messageType) {
        ImMessageType.IMAGE -> "[图片]"
        ImMessageType.FILE -> {
            val name = payload?.fileName?.trim().orEmpty()
            if (name.isNotEmpty()) "[文件] $name".take(120) else content.ifBlank { "[文件]" }.take(120)
        }
        else -> content.replace(Regex("\\s*\\n+\\s*"), " ").trim().take(120)
    }
}

data class ImUnreadSummaryDto(
    val unreadCount: Int = 0,
    val activeUnreadCount: Int = 0,
    val archivedUnreadCount: Int = 0,
    val unreadVersion: Long = 0L,
)

data class ImUserConfigDto(
    val enabled: Boolean = false,
    val role: String = ImRole.USER,
    val author: ImPeerProfile? = null,
    val configRevision: Int = 0,
    val authorEpoch: Int = 0,
    val autoReleaseEnabled: Boolean = true,
    val releaseDelaySeconds: Int = 120,
    val maxTextLength: Int = 2000,
    val persistentWsEnabled: Boolean = false,
    val systemNotificationEnabled: Boolean? = null,
    val systemNotificationStyle: String? = null,
    val systemNotificationBadgeEnabled: Boolean? = null,
    val systemNotificationHideContent: Boolean? = null,
    val attachmentPolicy: ImAttachmentPolicyDto? = null,
    val mute: ImMuteInfo? = null,
) {
    fun releasePolicy(): ImReleasePolicy = ImReleasePolicy(
        autoReleaseEnabled = autoReleaseEnabled,
        releaseDelaySeconds = releaseDelaySeconds,
        persistentWsEnabled = enabled && author != null && authorEpoch > 0 && persistentWsEnabled,
    )

    fun notificationConfig(): ImSystemNotificationConfig = ImSystemNotificationConfig(
        enabled = systemNotificationEnabled ?: true,
        style = ImSystemNotificationStyle.normalize(systemNotificationStyle),
        badgeEnabled = systemNotificationBadgeEnabled ?: true,
        hideContent = systemNotificationHideContent ?: false,
    )
}

data class ImEnsureAuthorConversationRequest(
    val type: String = "author",
)

data class ImEnsureAuthorConversationData(
    val conversation: ImConversationDto,
    val created: Boolean = false,
)

data class ImPaginatedList<T>(
    val list: List<T> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
)

data class ImMessagesPageDto(
    val list: List<ImMessageDto> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 30,
    val hasMore: Boolean = false,
    val mode: String = "history",
    val snapshotSeq: Long = 0L,
    val lastSeq: Long = 0L,
    val selfLastReadSeq: Long = 0L,
    val peerLastReadSeq: Long = 0L,
)

data class ImSendMessageRequest(
    val clientMessageId: String,
    val content: String? = null,
    val messageType: String = ImMessageType.TEXT,
    val fileId: String? = null,
    val isOriginal: Boolean? = null,
)

data class ImSendMessageResultDto(
    val message: ImMessageDto,
    val deduplicated: Boolean = false,
)

data class ImAttachmentTokenRequest(
    val kind: String,
    val fileName: String,
    val fileSize: Long,
    val mimeType: String,
)

data class ImAttachmentTokenDto(
    val provider: String = "",
    val method: String? = null,
    val sessionId: String? = null,
    val key: String = "",
    val bucket: String? = null,
    val uploadUrl: String = "",
    val uploadToken: String = "",
    val headers: Map<String, String>? = null,
    val partSize: Long? = null,
    val partCount: Int? = null,
    val expiresAt: Long? = null,
)

data class ImAttachmentCompleteRequest(
    val kind: String,
    val sessionId: String,
    val fileName: String,
    val width: Int? = null,
    val height: Int? = null,
    val isOriginal: Boolean? = null,
)

data class ImAttachmentCompleteDto(
    val fileId: String = "",
    val kind: String = "",
    val url: String = "",
    val fileName: String = "",
    val ext: String = "",
    val mimeType: String = "",
    val fileSize: Long = 0L,
    val width: Int? = null,
    val height: Int? = null,
    val isOriginal: Boolean? = null,
)

data class ImModerateMessageRequest(
    val action: String,
)

data class ImModerateMessageResultDto(
    val conversationId: String = "",
    val messageId: String = "",
    val seq: Long = 0L,
    val action: String = "",
    val visibility: String = ImMessageVisibility.VISIBLE,
    val lastMessage: ImLastMessageSummary? = null,
    val changed: Boolean = false,
)

data class ImMarkReadRequest(
    val throughSeq: Long,
)

data class ImMarkReadResultDto(
    val conversationId: String = "",
    val readSeq: Long = 0L,
    val unreadCount: Int = 0,
    val version: Long = 0L,
    val totalUnread: ImUnreadSummaryDto? = null,
)

data class ImMuteUserRequest(
    val mutedUntil: Long? = null,
    val reason: String = "",
)

data class ImMuteUserResultDto(
    val userId: String = "",
    val muted: Boolean = false,
    val mutedUntil: Long? = null,
    val forever: Boolean = false,
    val reason: String = "",
    val updatedBy: String? = null,
    val updatedAt: Long? = null,
) {
    fun toMuteInfo(): ImMuteInfo = ImMuteInfo(
        muted = muted,
        mutedUntil = mutedUntil,
        forever = forever,
        reason = reason,
        updatedBy = updatedBy,
        updatedAt = updatedAt,
    )
}

data class ImUnmuteUserResultDto(
    val userId: String = "",
    val removed: Boolean = false,
)

// ==================== Socket.IO /im 事件模型 ====================

data class ImSyncAckData(
    val config: ImUserConfigDto? = null,
    val unread: ImUnreadSummaryDto? = null,
    val conversations: List<ImConversationDto> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
)

data class ImMessageEvent(
    val conversationId: String = "",
    val authorEpoch: Int = 0,
    val message: ImMessageDto? = null,
)

data class ImMessageUpdatedEvent(
    val conversationId: String = "",
    val authorEpoch: Int = 0,
    val messageId: String = "",
    val seq: Long = 0L,
    val action: String = "",
    val visibility: String = ImMessageVisibility.VISIBLE,
    val removeForViewer: Boolean = false,
    val message: ImMessageDto? = null,
    val lastMessage: ImLastMessageSummary? = null,
)

data class ImConversationUpdatedEvent(
    val conversationId: String = "",
    val authorEpoch: Int = 0,
    val lastSeq: Long = 0L,
    val lastMessage: ImLastMessageSummary? = null,
    val updatedAt: Long = 0L,
)

data class ImReadUpdatedEvent(
    val conversationId: String = "",
    val userId: String = "",
    val readSeq: Long = 0L,
    val unreadCount: Int = 0,
    val unreadVersion: Long = 0L,
)

data class ImUnreadUpdatedEvent(
    val userId: String = "",
    val unreadCount: Int = 0,
    val activeUnreadCount: Int = 0,
    val archivedUnreadCount: Int = 0,
    val unreadVersion: Long = 0L,
) {
    fun toSummary(): ImUnreadSummaryDto = ImUnreadSummaryDto(
        unreadCount = unreadCount,
        activeUnreadCount = activeUnreadCount,
        archivedUnreadCount = archivedUnreadCount,
        unreadVersion = unreadVersion,
    )
}

/** 单向在线态事件：仅作者端消费普通用户的真实在线/离线变化。 */
data class ImPresenceEvent(
    val userId: String = "",
    val online: Boolean = false,
)

data class ImConfigChangedEvent(
    val enabled: Boolean = false,
    val authorEpoch: Int = 0,
    val configRevision: Int = 0,
    val profileRevision: Long = 0L,
    val autoReleaseEnabled: Boolean = true,
    val releaseDelaySeconds: Int = 120,
    val maxTextLength: Int = 2000,
    val persistentWsEnabled: Boolean = false,
    val systemNotificationEnabled: Boolean? = null,
    val systemNotificationStyle: String? = null,
    val systemNotificationBadgeEnabled: Boolean? = null,
    val systemNotificationHideContent: Boolean? = null,
    val attachmentPolicy: ImAttachmentPolicyDto? = null,
    val author: ImPeerProfile? = null,
) {
    fun releasePolicy(): ImReleasePolicy = ImReleasePolicy(
        autoReleaseEnabled = autoReleaseEnabled,
        releaseDelaySeconds = releaseDelaySeconds,
        persistentWsEnabled = enabled && author != null && authorEpoch > 0 && persistentWsEnabled,
    )

    fun notificationConfig(): ImSystemNotificationConfig = ImSystemNotificationConfig(
        enabled = systemNotificationEnabled ?: true,
        style = ImSystemNotificationStyle.normalize(systemNotificationStyle),
        badgeEnabled = systemNotificationBadgeEnabled ?: true,
        hideContent = systemNotificationHideContent ?: false,
    )
}

data class ImProfileUpdatedEvent(
    val authorEpoch: Int = 0,
    val profileRevision: Long = 0L,
    val author: ImPeerProfile? = null,
)

data class ImMuteUpdatedEvent(
    val userId: String = "",
    val mute: ImMuteInfo? = null,
)

data class ImUserDetailDto(
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val phone: String? = null,
    val email: String = "",
    val avatarUrl: String = "",
)

data class ImSocketAck<T>(
    val success: Boolean,
    val code: Int,
    val msg: String,
    val data: T? = null,
    val errorCode: String? = null,
    val errorDetails: Map<String, Any?> = emptyMap(),
)

class ImApiException(
    val httpStatus: Int,
    val errorCode: String?,
    override val message: String,
    val details: Map<String, Any?> = emptyMap(),
) : RuntimeException(message) {
    val isMuted: Boolean get() = errorCode == ImErrorCodes.IM_MUTED
    val isRateLimited: Boolean get() = errorCode == ImErrorCodes.IM_RATE_LIMITED
    val isArchived: Boolean get() = errorCode == ImErrorCodes.IM_ARCHIVED
    val isDisabled: Boolean get() = errorCode == ImErrorCodes.IM_DISABLED || errorCode == ImErrorCodes.IM_AUTHOR_UNAVAILABLE
    val isUnauthorized: Boolean get() = httpStatus == 401 || errorCode == ImErrorCodes.IM_UNAUTHORIZED
    val isIdempotencyConflict: Boolean get() = errorCode == ImErrorCodes.IM_IDEMPOTENCY_CONFLICT

    val mutedUntil: Long?
        get() = (details["mutedUntil"] as? Number)?.toLong()

    val muteForever: Boolean
        get() = details["forever"] == true

    val muteReason: String
        get() = details["reason"]?.toString().orEmpty()
}
