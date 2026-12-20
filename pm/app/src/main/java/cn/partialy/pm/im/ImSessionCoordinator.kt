package cn.partialy.pm.im

import android.content.Context
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.auth.TokenManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

sealed class ImRealtimeUiEvent {
    data class MessageReceived(
        val conversationId: String,
        val authorEpoch: Int,
        val message: ImMessageDto,
        val isFromSelf: Boolean,
        val peerDisplayName: String,
        val peerAvatarUrl: String,
        val isOfficialPeer: Boolean,
    ) : ImRealtimeUiEvent()

    data class MessageUpdated(val event: ImMessageUpdatedEvent) : ImRealtimeUiEvent()

    data class ReadUpdated(val event: ImReadUpdatedEvent) : ImRealtimeUiEvent()
    data class PresenceUpdated(val event: ImPresenceEvent) : ImRealtimeUiEvent()
    data class ConfigChanged(val event: ImConfigChangedEvent, val epochChanged: Boolean) : ImRealtimeUiEvent()
    data class ProfileUpdated(val event: ImProfileUpdatedEvent) : ImRealtimeUiEvent()
    data class MuteUpdated(val event: ImMuteUpdatedEvent) : ImRealtimeUiEvent()
    data class ConnectionError(val errorCode: String?, val message: String, val fatal: Boolean) : ImRealtimeUiEvent()
    data class Synced(val isReconnect: Boolean) : ImRealtimeUiEvent()
}

/**
 * PM 客户端 IM 统一运行时协调器：
 * 整合 [ImRepository]、[ImSocketTransport]、[ImConnectionManager] 与 [ImUnreadStore]，
 * 负责启动摘要入库、惰性建连与延迟释放、实时事件分发、单向在线态守门与断线重连补偿。
 */
@Singleton
class ImSessionCoordinator(
    private val repository: ImRepository,
    private val transport: ImSocketTransport,
    val unreadStore: ImUnreadStore,
    private val currentUserIdProvider: () -> String,
    private val currentTokenProvider: () -> String?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    clockMs: () -> Long = System::currentTimeMillis,
    releaseScheduler: ImReleaseScheduler = CoroutineImReleaseScheduler(scope),
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        repository: ImRepository,
        transport: ImSocketTransport,
        unreadStore: ImUnreadStore,
    ) : this(
        repository = repository,
        transport = transport,
        unreadStore = unreadStore,
        currentUserIdProvider = {
            AccountSessionStore.read(context).let { if (it.loggedIn) it.user.id else "" }
        },
        currentTokenProvider = { TokenManager.getToken() },
    )

    val connectionManager = ImConnectionManager(
        transport = transport,
        scope = scope,
        clockMs = clockMs,
        releaseScheduler = releaseScheduler,
    )

    val unreadState: StateFlow<ImUnreadSnapshot> = unreadStore.state
    val connectionState: StateFlow<ImConnectionState> = connectionManager.connectionState

    private val _conversations = MutableStateFlow<List<ImConversationDto>>(emptyList())
    val conversations: StateFlow<List<ImConversationDto>> = _conversations.asStateFlow()

    private val _events = MutableSharedFlow<ImRealtimeUiEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<ImRealtimeUiEvent> = _events.asSharedFlow()

    private val convLock = Any()

    init {
        connectionManager.attach(
            callbacks = object : ImConnectionManager.Callbacks {
                override fun onConnectedForSync(isReconnect: Boolean) {
                    scope.launch {
                        syncAfterConnect(isReconnect)
                    }
                }

                override fun onConnectError(errorCode: String?, message: String, fatal: Boolean) {
                    if (errorCode == ImErrorCodes.IM_DISABLED || errorCode == ImErrorCodes.IM_AUTHOR_UNAVAILABLE) {
                        val current = unreadStore.current
                        if (current.userId.isNotBlank()) {
                            val notifyCfg = current.notificationConfig
                            unreadStore.applyConfigChanged(
                                ImConfigChangedEvent(
                                    enabled = false,
                                    authorEpoch = current.authorEpoch,
                                    configRevision = current.configRevision,
                                    autoReleaseEnabled = current.autoReleaseEnabled,
                                    releaseDelaySeconds = current.releaseDelaySeconds,
                                    maxTextLength = current.maxTextLength,
                                    persistentWsEnabled = false,
                                    systemNotificationEnabled = notifyCfg.enabled,
                                    systemNotificationStyle = notifyCfg.style,
                                    systemNotificationBadgeEnabled = notifyCfg.badgeEnabled,
                                    systemNotificationHideContent = notifyCfg.hideContent,
                                    author = null,
                                ),
                            )
                        }
                    }
                    _events.tryEmit(ImRealtimeUiEvent.ConnectionError(errorCode, message, fatal))
                }

                override fun onMessage(event: ImMessageEvent) {
                    handleIncomingMessage(event)
                }

                override fun onMessageUpdated(event: ImMessageUpdatedEvent) {
                    handleMessageUpdated(event)
                }

                override fun onConversationUpdated(event: ImConversationUpdatedEvent) {
                    handleConversationUpdated(event)
                }

                override fun onReadUpdated(event: ImReadUpdatedEvent) {
                    handleReadUpdated(event)
                }

                override fun onUnreadUpdated(event: ImUnreadUpdatedEvent) {
                    val uid = currentUserIdProvider()
                    if (uid.isBlank() || (event.userId.isNotBlank() && event.userId != uid)) return
                    unreadStore.applyUnreadSummary(uid, event.toSummary())
                }

                override fun onPresence(event: ImPresenceEvent) {
                    handlePresenceUpdated(event)
                }

                override fun onConfigChanged(event: ImConfigChangedEvent) {
                    handleConfigChanged(event)
                }

                override fun onProfileUpdated(event: ImProfileUpdatedEvent) {
                    handleProfileUpdated(event)
                }

                override fun onMuteUpdated(event: ImMuteUpdatedEvent) {
                    val mute = event.mute ?: return
                    val uid = currentUserIdProvider()
                    if (uid.isNotBlank() && event.userId == uid) {
                        unreadStore.applyMuteUpdated(uid, mute)
                    }
                    if (event.userId.isNotBlank()) {
                        updateConversationMuteLocally(event.userId, mute)
                    }
                    _events.tryEmit(ImRealtimeUiEvent.MuteUpdated(event))
                }
            },
            tokenProvider = currentTokenProvider,
        )
    }

    /** 应用启动或账号恢复时初始化当前账号缓存（冷启动绝不触发建连）。 */
    fun initializeForCurrentAccount() {
        val uid = currentUserIdProvider()
        unreadStore.switchAccount(uid.ifBlank { null })
        val snap = unreadStore.current
        connectionManager.updateConfig(
            enabled = uid.isNotBlank() && snap.enabled && snap.hasValidAuthor,
            newPolicy = snap.releasePolicy,
        )
    }

    /** 账号切换、登录或退出时触发：强制断连、清理会话内存并切换未读缓存。 */
    fun onAccountChanged(newUserId: String?) {
        connectionManager.forceDisconnect(resetSessionState = true)
        synchronized(convLock) {
            _conversations.value = emptyList()
        }
        val uid = newUserId?.trim().orEmpty()
        unreadStore.switchAccount(uid.ifBlank { null })
        if (uid.isNotEmpty()) {
            val snap = unreadStore.current
            connectionManager.updateConfig(
                enabled = snap.enabled && snap.hasValidAuthor,
                newPolicy = snap.releasePolicy,
            )
        }
    }

    /** 进入本地模式时关闭实时连接并清空活跃未读展示。 */
    fun onLocalModeEntered() {
        connectionManager.forceDisconnect(resetSessionState = true)
        synchronized(convLock) {
            _conversations.value = emptyList()
        }
        unreadStore.clearActiveSession()
    }

    /** 消费启动聚合接口 `data.im` 摘要（仅落盘和同步释放策略，绝不主动建连）。 */
    fun onStartupSummary(userId: String?, summary: StartupImSummaryDto?) {
        val uid = userId?.trim().orEmpty()
        if (uid.isEmpty()) {
            onAccountChanged(null)
            return
        }
        unreadStore.switchAccount(uid)
        if (summary == null) return
        unreadStore.applyStartupSummary(uid, summary, repository::resolveAssetUrl)
        val snap = unreadStore.current
        connectionManager.updateConfig(
            enabled = snap.enabled && snap.hasValidAuthor,
            newPolicy = snap.releasePolicy,
        )
    }

    fun enterImModule() {
        val uid = currentUserIdProvider()
        if (uid.isNotBlank()) {
            unreadStore.switchAccount(uid)
            val snap = unreadStore.current
            connectionManager.updateConfig(
                enabled = snap.enabled && snap.hasValidAuthor,
                newPolicy = snap.releasePolicy,
            )
        }
        connectionManager.enterImModule()
    }

    fun leaveImModule() {
        connectionManager.leaveImModule()
    }

    fun markEntryBadgeDismissed() {
        unreadStore.markEntryBadgeDismissed()
    }

    /** 主动拉取一次 REST 配置并更新释放策略（常用于进入消息列表兜底）。 */
    suspend fun refreshConfig(): ImUserConfigDto {
        val uid = currentUserIdProvider()
        val cfg = repository.getConfig()
        if (uid.isNotBlank()) {
            unreadStore.applyUserConfig(uid, cfg)
            connectionManager.updateConfig(
                enabled = cfg.enabled && cfg.author != null && cfg.authorEpoch > 0,
                newPolicy = cfg.releasePolicy(),
            )
        }
        return cfg
    }

    suspend fun refreshUnread(): ImUnreadSummaryDto {
        val uid = currentUserIdProvider()
        val summary = repository.getUnread()
        if (uid.isNotBlank()) {
            unreadStore.applyUnreadSummary(uid, summary)
        }
        return summary
    }

    suspend fun ensureAuthorConversation(): ImEnsureAuthorConversationData {
        val result = repository.ensureAuthorConversation()
        upsertConversation(result.conversation)
        return result
    }

    suspend fun refreshConversations(
        offset: Int = 0,
        limit: Int = 50,
        archived: Boolean = false,
        keyword: String? = null,
    ): ImPaginatedList<ImConversationDto> {
        val page = repository.listConversations(
            offset = offset,
            limit = limit,
            archived = archived,
            keyword = keyword,
        )
        if (!archived && keyword.isNullOrBlank() && offset == 0) {
            replaceConversations(page.list)
        }
        return page
    }

    suspend fun fetchMessagesHistory(
        conversationId: String,
        offset: Int = 0,
        limit: Int = 30,
        snapshotSeq: Long? = null,
    ): ImMessagesPageDto = repository.listMessages(
        conversationId = conversationId,
        offset = offset,
        limit = limit,
        snapshotSeq = snapshotSeq,
        afterSeq = null,
    )

    suspend fun fetchMessagesAfterSeq(
        conversationId: String,
        afterSeq: Long,
        limit: Int = 100,
    ): ImMessagesPageDto = repository.listMessages(
        conversationId = conversationId,
        offset = 0,
        limit = limit,
        snapshotSeq = null,
        afterSeq = afterSeq,
    )

    /**
     * 发送纯文本消息（优先 Socket `im:send`，未连或断连自动回退 REST，严格复用同一 [clientMessageId] 幂等）。
     */
    suspend fun sendTextMessage(
        conversationId: String,
        content: String,
        clientMessageId: String = UUID.randomUUID().toString(),
    ): ImSendMessageResultDto {
        if (transport.isConnected) {
            val ack = emitSendSuspend(conversationId, clientMessageId, content)
            if (ack.success && ack.data != null) {
                val msg = ack.data.message.copy(localStatus = ImMessageSendStatus.SENT)
                applySentMessageLocally(conversationId, msg)
                return ack.data.copy(message = msg)
            }
            // 业务拒绝类错误（禁言/限流/归档/过长/冲突等）直接抛出，不做重复 REST 回退
            if (ack.errorCode != ImErrorCodes.SOCKET_DISCONNECTED && ack.errorCode != ImErrorCodes.SOCKET_TIMEOUT) {
                throw ImApiException(
                    httpStatus = ack.code,
                    errorCode = ack.errorCode,
                    message = ack.msg.ifBlank { "发送消息失败" },
                    details = ack.errorDetails,
                )
            }
        }
        // 通道未连或超时：以相同 clientMessageId 走 REST 幂等兜底
        val restResult = repository.sendMessage(
            conversationId = conversationId,
            clientMessageId = clientMessageId,
            content = content,
            messageType = ImMessageType.TEXT,
        )
        applySentMessageLocally(conversationId, restResult.message)
        return restResult
    }

    /**
     * 发送已上传确认的图片/文件消息（使用相同 [clientMessageId] 幂等发送）。
     */
    suspend fun sendAttachmentMessage(
        conversationId: String,
        messageType: String,
        fileId: String,
        isOriginal: Boolean? = null,
        clientMessageId: String = UUID.randomUUID().toString(),
    ): ImSendMessageResultDto {
        val restResult = repository.sendMessage(
            conversationId = conversationId,
            clientMessageId = clientMessageId,
            content = null,
            messageType = messageType,
            fileId = fileId,
            isOriginal = isOriginal,
        )
        applySentMessageLocally(conversationId, restResult.message)
        return restResult
    }

    /**
     * 隐藏 / 取消隐藏 / 逻辑删除消息（仅作者角色有效），同步回退本地会话列表摘要。
     */
    suspend fun moderateMessage(
        conversationId: String,
        messageId: String,
        action: String,
    ): ImModerateMessageResultDto {
        val result = repository.moderateMessage(
            conversationId = conversationId,
            messageId = messageId,
            action = action,
        )
        updateConversationLastMessageLocally(conversationId, result.lastMessage)
        return result
    }

    suspend fun getUserMute(userId: String): ImMuteInfo {
        val info = repository.getUserMute(userId).toMuteInfo()
        updateConversationMuteLocally(userId, info)
        return info
    }

    suspend fun muteUser(
        userId: String,
        mutedUntil: Long? = null,
        reason: String = "",
    ): ImMuteInfo {
        val info = repository.muteUser(
            userId = userId,
            mutedUntil = mutedUntil,
            reason = reason,
        ).toMuteInfo()
        updateConversationMuteLocally(userId, info)
        return info
    }

    suspend fun unmuteUser(userId: String): ImMuteInfo {
        repository.unmuteUser(userId)
        val cleared = ImMuteInfo(muted = false, mutedUntil = null, forever = false, reason = "")
        updateConversationMuteLocally(userId, cleared)
        return cleared
    }

    suspend fun getUserDetail(userId: String): ImUserDetailDto {
        return repository.getUserDetail(userId)
    }

    private fun updateConversationMuteLocally(userId: String, mute: ImMuteInfo) {
        synchronized(convLock) {
            val current = _conversations.value
            var changed = false
            val updated = current.map { conv ->
                if (conv.safePeerProfile.userId == userId) {
                    changed = true
                    conv.copy(muted = mute)
                } else {
                    conv
                }
            }
            if (changed) {
                _conversations.value = updated
            }
        }
    }

    /**
     * 标记会话已读（优先 Socket `im:read`，断连回退 REST），同步更新本地会话未读与全局未读。
     */
    suspend fun markConversationRead(
        conversationId: String,
        throughSeq: Long,
    ): ImMarkReadResultDto {
        val result = if (transport.isConnected) {
            val ack = emitReadSuspend(conversationId, throughSeq)
            if (ack.success && ack.data != null) {
                ack.data
            } else if (ack.errorCode == ImErrorCodes.SOCKET_DISCONNECTED || ack.errorCode == ImErrorCodes.SOCKET_TIMEOUT) {
                repository.markRead(conversationId, throughSeq)
            } else {
                throw ImApiException(
                    httpStatus = ack.code,
                    errorCode = ack.errorCode,
                    message = ack.msg.ifBlank { "标记已读失败" },
                    details = ack.errorDetails,
                )
            }
        } else {
            repository.markRead(conversationId, throughSeq)
        }

        val uid = currentUserIdProvider()
        if (uid.isNotBlank()) {
            result.totalUnread?.let { unreadStore.applyUnreadSummary(uid, it) }
        }
        updateConversationReadLocally(
            conversationId = result.conversationId.ifBlank { conversationId },
            selfReadSeq = result.readSeq,
            unreadCount = result.unreadCount,
            unreadVersion = result.version,
        )
        return result
    }

    /**
     * 建立连接或断线重连后执行 `im:sync` 对齐配置、未读和会话列表；若 ACK 失败则回退 REST。
     */
    suspend fun syncAfterConnect(isReconnect: Boolean) {
        val uid = currentUserIdProvider()
        if (uid.isBlank()) return

        val ack = emitSyncSuspend(offset = 0, limit = 50)
        if (ack.success && ack.data != null) {
            val data = ack.data
            data.config?.let { cfg ->
                val normalized = cfg.copy(author = cfg.author?.let(repository::normalizePeerProfile))
                unreadStore.applyUserConfig(uid, normalized)
                connectionManager.updateConfig(
                    enabled = normalized.enabled && normalized.author != null && normalized.authorEpoch > 0,
                    newPolicy = normalized.releasePolicy(),
                )
            }
            data.unread?.let { unreadStore.applyUnreadSummary(uid, it) }
            replaceConversations(data.conversations.orEmpty().map(repository::normalizeConversation))
            _events.tryEmit(ImRealtimeUiEvent.Synced(isReconnect))
            return
        }

        // Socket sync 失败时回退 REST 对账
        runCatching {
            refreshConfig()
            refreshUnread()
            refreshConversations(offset = 0, limit = 50, archived = false)
            _events.tryEmit(ImRealtimeUiEvent.Synced(isReconnect))
        }
    }

    private fun handleIncomingMessage(event: ImMessageEvent) {
        val rawMsg = event.message ?: return
        val msg = repository.normalizeMessage(rawMsg.copy(localStatus = ImMessageSendStatus.SENT))
        val uid = currentUserIdProvider()
        val isFromSelf = uid.isNotBlank() && msg.senderUserId == uid

        var peerName = unreadStore.current.author?.displayName.orEmpty().ifBlank { "作者" }
        var peerAvatar = unreadStore.current.author?.avatarUrl.orEmpty()
        var isOfficial = !unreadStore.current.isAuthorRole

        synchronized(convLock) {
            val list = _conversations.value.toMutableList()
            val idx = list.indexOfFirst { it.id == event.conversationId }
            if (idx >= 0) {
                val cur = list[idx]
                peerName = cur.safePeerProfile.displayName.ifBlank { peerName }
                peerAvatar = cur.safePeerProfile.avatarUrl.ifBlank { peerAvatar }
                isOfficial = cur.safePeerProfile.isOfficial
                val updated = cur.copy(
                    lastSeq = maxOf(cur.lastSeq, msg.seq),
                    lastMessage = ImLastMessageSummary(
                        seq = msg.seq,
                        type = msg.messageType,
                        preview = msg.displayPreview(),
                        createdAt = msg.createdAt,
                    ),
                    updatedAt = maxOf(cur.updatedAt, msg.createdAt),
                )
                list[idx] = updated
                _conversations.value = sortConversations(list)
            }
        }

        _events.tryEmit(
            ImRealtimeUiEvent.MessageReceived(
                conversationId = event.conversationId,
                authorEpoch = event.authorEpoch,
                message = msg,
                isFromSelf = isFromSelf,
                peerDisplayName = peerName,
                peerAvatarUrl = peerAvatar,
                isOfficialPeer = isOfficial,
            ),
        )
    }

    private fun handleMessageUpdated(event: ImMessageUpdatedEvent) {
        val normalized = event.copy(
            message = event.message?.let { repository.normalizeMessage(it.copy(localStatus = ImMessageSendStatus.SENT)) },
        )
        updateConversationLastMessageLocally(normalized.conversationId, normalized.lastMessage)
        _events.tryEmit(ImRealtimeUiEvent.MessageUpdated(normalized))
    }

    private fun updateConversationLastMessageLocally(
        conversationId: String,
        lastMessage: ImLastMessageSummary?,
    ) {
        synchronized(convLock) {
            val list = _conversations.value.toMutableList()
            val idx = list.indexOfFirst { it.id == conversationId }
            if (idx >= 0) {
                val cur = list[idx]
                list[idx] = cur.copy(
                    lastMessage = lastMessage,
                )
                _conversations.value = list
            }
        }
    }

    private fun handleConversationUpdated(event: ImConversationUpdatedEvent) {
        var found = false
        synchronized(convLock) {
            val list = _conversations.value.toMutableList()
            val idx = list.indexOfFirst { it.id == event.conversationId }
            if (idx >= 0) {
                found = true
                val cur = list[idx]
                list[idx] = cur.copy(
                    lastSeq = maxOf(cur.lastSeq, event.lastSeq),
                    lastMessage = event.lastMessage ?: cur.lastMessage,
                    updatedAt = maxOf(cur.updatedAt, event.updatedAt),
                )
                _conversations.value = sortConversations(list)
            }
        }
        // 新建会话（如作者端收到首次私信的用户）未在本地列表里，异步拉一次会话列表补齐
        if (!found && currentUserIdProvider().isNotBlank()) {
            scope.launch {
                runCatching { refreshConversations(offset = 0, limit = 50, archived = false) }
            }
        }
    }

    private fun handleReadUpdated(event: ImReadUpdatedEvent) {
        val uid = currentUserIdProvider()
        synchronized(convLock) {
            val list = _conversations.value.toMutableList()
            val idx = list.indexOfFirst { it.id == event.conversationId }
            if (idx >= 0) {
                val cur = list[idx]
                list[idx] = if (event.userId == uid) {
                    cur.copy(
                        lastReadSeq = maxOf(cur.lastReadSeq, event.readSeq),
                        unreadCount = if (event.unreadVersion >= cur.unreadVersion) event.unreadCount.coerceAtLeast(0) else cur.unreadCount,
                        unreadVersion = maxOf(cur.unreadVersion, event.unreadVersion),
                    )
                } else {
                    cur.copy(peerLastReadSeq = maxOf(cur.peerLastReadSeq, event.readSeq))
                }
                _conversations.value = list
            }
        }
        _events.tryEmit(ImRealtimeUiEvent.ReadUpdated(event))
    }

    /**
     * 单向在线态守门：仅作者角色消费普通用户的 `im:presence`，普通用户端直接忽略。
     */
    private fun handlePresenceUpdated(event: ImPresenceEvent) {
        if (!unreadStore.current.isAuthorRole) return
        synchronized(convLock) {
            val list = _conversations.value.map { conv ->
                if (!conv.archived && conv.safePeerProfile.userId == event.userId) {
                    conv.copy(presence = ImPresence(online = event.online))
                } else {
                    conv
                }
            }
            _conversations.value = list
        }
        _events.tryEmit(ImRealtimeUiEvent.PresenceUpdated(event))
    }

    private fun handleConfigChanged(event: ImConfigChangedEvent) {
        val prevEpoch = unreadStore.current.authorEpoch
        val epochChanged = event.authorEpoch > 0 && prevEpoch > 0 && event.authorEpoch != prevEpoch
        unreadStore.applyConfigChanged(event, repository::resolveAssetUrl)
        val snap = unreadStore.current
        connectionManager.updateConfig(
            enabled = snap.enabled && snap.hasValidAuthor,
            newPolicy = snap.releasePolicy,
        )
        if (!snap.enabled || epochChanged) {
            synchronized(convLock) {
                _conversations.value = emptyList()
            }
            if (snap.enabled && epochChanged) {
                scope.launch {
                    runCatching {
                        refreshUnread()
                        refreshConversations(offset = 0, limit = 50, archived = false)
                    }
                }
            }
        }
        _events.tryEmit(ImRealtimeUiEvent.ConfigChanged(event, epochChanged))
    }

    private fun handleProfileUpdated(event: ImProfileUpdatedEvent) {
        unreadStore.applyProfileUpdated(event, repository::resolveAssetUrl)
        val updatedAuthor = unreadStore.current.author
        if (updatedAuthor != null && !unreadStore.current.isAuthorRole) {
            synchronized(convLock) {
                _conversations.value = _conversations.value.map { conv ->
                    if (!conv.archived && conv.authorEpoch == event.authorEpoch) {
                        conv.copy(peerProfile = updatedAuthor)
                    } else {
                        conv
                    }
                }
            }
        }
        _events.tryEmit(ImRealtimeUiEvent.ProfileUpdated(event))
    }

    private fun applySentMessageLocally(conversationId: String, msg: ImMessageDto) {
        synchronized(convLock) {
            val list = _conversations.value.toMutableList()
            val idx = list.indexOfFirst { it.id == conversationId }
            if (idx >= 0) {
                val cur = list[idx]
                list[idx] = cur.copy(
                    lastSeq = maxOf(cur.lastSeq, msg.seq),
                    lastReadSeq = maxOf(cur.lastReadSeq, msg.seq),
                    lastMessage = ImLastMessageSummary(
                        seq = msg.seq,
                        type = msg.messageType,
                        preview = msg.displayPreview(),
                        createdAt = msg.createdAt,
                    ),
                    updatedAt = maxOf(cur.updatedAt, msg.createdAt),
                )
                _conversations.value = sortConversations(list)
            }
        }
    }

    private fun updateConversationReadLocally(
        conversationId: String,
        selfReadSeq: Long,
        unreadCount: Int,
        unreadVersion: Long,
    ) {
        synchronized(convLock) {
            val list = _conversations.value.map { conv ->
                if (conv.id == conversationId) {
                    conv.copy(
                        lastReadSeq = maxOf(conv.lastReadSeq, selfReadSeq),
                        unreadCount = if (unreadVersion >= conv.unreadVersion) unreadCount.coerceAtLeast(0) else conv.unreadCount,
                        unreadVersion = maxOf(conv.unreadVersion, unreadVersion),
                    )
                } else {
                    conv
                }
            }
            _conversations.value = list
        }
    }

    private fun upsertConversation(conv: ImConversationDto) {
        synchronized(convLock) {
            val list = _conversations.value.toMutableList()
            val idx = list.indexOfFirst {
                (conv.id != null && it.id == conv.id) ||
                    (it.conversationKey.isNotBlank() && it.conversationKey == conv.conversationKey)
            }
            if (idx >= 0) {
                list[idx] = conv
            } else {
                list.add(0, conv)
            }
            _conversations.value = sortConversations(list)
        }
    }

    private fun replaceConversations(next: List<ImConversationDto>) {
        synchronized(convLock) {
            _conversations.value = sortConversations(next)
        }
    }

    private fun sortConversations(list: List<ImConversationDto>): List<ImConversationDto> {
        return list.sortedWith(
            compareByDescending<ImConversationDto> { it.isPinned }
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.lastSeq },
        )
    }

    private fun buildPreview(content: String): String {
        val singleLine = content.replace(Regex("\\s*\\n+\\s*"), " ").trim()
        return if (singleLine.length <= 120) singleLine else singleLine.take(120)
    }

    private suspend fun emitSyncSuspend(offset: Int, limit: Int): ImSocketAck<ImSyncAckData> =
        suspendCancellableCoroutine { cont ->
            transport.emitSync(offset = offset, limit = limit) { ack ->
                if (cont.isActive) cont.resume(ack)
            }
        }

    private suspend fun emitSendSuspend(
        conversationId: String,
        clientMessageId: String,
        content: String,
    ): ImSocketAck<ImSendMessageResultDto> =
        suspendCancellableCoroutine { cont ->
            transport.emitSend(
                conversationId = conversationId,
                clientMessageId = clientMessageId,
                content = content,
            ) { ack ->
                if (cont.isActive) cont.resume(ack)
            }
        }

    private suspend fun emitReadSuspend(
        conversationId: String,
        throughSeq: Long,
    ): ImSocketAck<ImMarkReadResultDto> =
        suspendCancellableCoroutine { cont ->
            transport.emitRead(
                conversationId = conversationId,
                throughSeq = throughSeq,
            ) { ack ->
                if (cont.isActive) cont.resume(ack)
            }
        }
}
