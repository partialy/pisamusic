package cn.partialy.pm.im

import cn.partialy.pm.network.discovery.CachedDiscoveryDocument
import cn.partialy.pm.network.discovery.ServiceDiscoveryCache
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.Response

class ImSessionCoordinatorTest {

    private class NoOpDiscoveryCache : ServiceDiscoveryCache {
        override fun read(): CachedDiscoveryDocument? = null
        override fun saveIfNotOlder(rawJson: String, configVersion: Int): Boolean = true
    }

    private class FakeImApiService : ImApiService {
        var sendRequests = mutableListOf<Pair<String, ImSendMessageRequest>>()
        var conversationsToReturn: List<ImConversationDto> = emptyList()
        var nextSendResponse: Response<ImApiResponse<ImSendMessageResultDto>>? = null
        var nextReadResponse: Response<ImApiResponse<ImMarkReadResultDto>>? = null

        override suspend fun getConfig(): Response<ImApiResponse<ImUserConfigDto>> =
            Response.success(ImApiResponse(success = true, code = 0, data = ImUserConfigDto(enabled = true)))

        override suspend fun getUserDetail(userId: String): Response<ImApiResponse<ImUserDetailDto>> =
            error("unused")

        override suspend fun ensureAuthorConversation(body: ImEnsureAuthorConversationRequest): Response<ImApiResponse<ImEnsureAuthorConversationData>> =
            error("unused")

        override suspend fun listConversations(
            offset: Int,
            limit: Int,
            archived: Boolean,
            keyword: String?,
        ): Response<ImApiResponse<ImPaginatedList<ImConversationDto>>> =
            Response.success(
                ImApiResponse(
                    success = true,
                    code = 0,
                    data = ImPaginatedList(list = conversationsToReturn, total = conversationsToReturn.size),
                ),
            )

        override suspend fun listMessages(
            conversationId: String,
            offset: Int,
            limit: Int,
            snapshotSeq: Long?,
            afterSeq: Long?,
        ): Response<ImApiResponse<ImMessagesPageDto>> = error("unused")

        override suspend fun createAttachmentToken(
            conversationId: String,
            body: ImAttachmentTokenRequest,
        ): Response<ImApiResponse<ImAttachmentTokenDto>> = error("unused")

        override suspend fun completeAttachmentUpload(
            conversationId: String,
            body: ImAttachmentCompleteRequest,
        ): Response<ImApiResponse<ImAttachmentCompleteDto>> = error("unused")

        override suspend fun storageUploadParts(
            sessionId: String,
            body: cn.partialy.pm.network.storage.StorageUploadPartRequest,
        ): Response<ImApiResponse<List<cn.partialy.pm.network.storage.StorageUploadPart>>> = error("unused")

        override suspend fun renewStorageUpload(
            sessionId: String,
        ): Response<ImApiResponse<ImAttachmentTokenDto>> = error("unused")

        override suspend fun abortStorageUpload(
            sessionId: String,
        ): Response<ImApiResponse<Unit>> = Response.success(ImApiResponse(success = true, code = 0, data = Unit))

        override suspend fun sendMessage(
            conversationId: String,
            body: ImSendMessageRequest,
        ): Response<ImApiResponse<ImSendMessageResultDto>> {
            sendRequests += conversationId to body
            return nextSendResponse ?: Response.success(
                ImApiResponse(
                    success = true,
                    code = 0,
                    data = ImSendMessageResultDto(
                        message = ImMessageDto(
                            id = "rest-msg-1",
                            conversationId = conversationId,
                            seq = 5L,
                            senderUserId = "u1",
                            clientMessageId = body.clientMessageId,
                            messageType = body.messageType,
                            content = body.content.orEmpty(),
                            createdAt = 1_000L,
                        ),
                    ),
                ),
            )
        }

        override suspend fun moderateMessage(
            conversationId: String,
            messageId: String,
            body: ImModerateMessageRequest,
        ): Response<ImApiResponse<ImModerateMessageResultDto>> =
            Response.success(
                ImApiResponse(
                    success = true,
                    code = 0,
                    data = ImModerateMessageResultDto(
                        conversationId = conversationId,
                        messageId = messageId,
                        seq = 5L,
                        action = body.action,
                        visibility = if (body.action == ImMessageModerationAction.HIDE) ImMessageVisibility.HIDDEN else ImMessageVisibility.VISIBLE,
                        changed = true,
                    ),
                ),
            )

        override suspend fun markRead(
            conversationId: String,
            body: ImMarkReadRequest,
        ): Response<ImApiResponse<ImMarkReadResultDto>> {
            return nextReadResponse ?: Response.success(
                ImApiResponse(
                    success = true,
                    code = 0,
                    data = ImMarkReadResultDto(
                        conversationId = conversationId,
                        readSeq = body.throughSeq,
                        unreadCount = 0,
                        version = 9L,
                        totalUnread = ImUnreadSummaryDto(unreadCount = 0, activeUnreadCount = 0, archivedUnreadCount = 0, unreadVersion = 9L),
                    ),
                ),
            )
        }

        override suspend fun getUnread(): Response<ImApiResponse<ImUnreadSummaryDto>> =
            Response.success(ImApiResponse(success = true, code = 0, data = ImUnreadSummaryDto()))

        override suspend fun getUserMute(userId: String): Response<ImApiResponse<ImMuteUserResultDto>> = error("unused")

        override suspend fun muteUser(
            userId: String,
            body: ImMuteUserRequest,
        ): Response<ImApiResponse<ImMuteUserResultDto>> = error("unused")

        override suspend fun unmuteUser(userId: String): Response<ImApiResponse<ImUnmuteUserResultDto>> = error("unused")
    }

    private class FakeTransport : ImSocketTransport {
        var listener: ImSocketTransport.Listener? = null
        override var isConnected: Boolean = false
        var sendAckResult: ImSocketAck<ImSendMessageResultDto>? = null
        var syncAckResult: ImSocketAck<ImSyncAckData>? = null
        var lastSendClientMessageId: String? = null

        override fun connect(token: String, listener: ImSocketTransport.Listener) {
            this.listener = listener
            this.isConnected = true
        }

        override fun disconnect() {
            this.isConnected = false
            this.listener = null
        }

        override fun emitSync(offset: Int, limit: Int, timeoutMs: Long, callback: (ImSocketAck<ImSyncAckData>) -> Unit) {
            callback(syncAckResult ?: ImSocketAck(success = true, code = 0, msg = "ok", data = ImSyncAckData()))
        }

        override fun emitSend(
            conversationId: String,
            clientMessageId: String,
            content: String,
            timeoutMs: Long,
            callback: (ImSocketAck<ImSendMessageResultDto>) -> Unit,
        ) {
            lastSendClientMessageId = clientMessageId
            callback(
                sendAckResult ?: ImSocketAck(
                    success = false,
                    code = -1,
                    msg = "disconnected",
                    errorCode = ImErrorCodes.SOCKET_DISCONNECTED,
                ),
            )
        }

        override fun emitRead(
            conversationId: String,
            throughSeq: Long,
            timeoutMs: Long,
            callback: (ImSocketAck<ImMarkReadResultDto>) -> Unit,
        ) {
            callback(ImSocketAck(success = false, code = -1, msg = "disconnected", errorCode = ImErrorCodes.SOCKET_DISCONNECTED))
        }
    }

    private fun createCoordinator(
        userId: String = "u1",
        api: FakeImApiService = FakeImApiService(),
        transport: FakeTransport = FakeTransport(),
    ): ImSessionCoordinator {
        val discovery = ServiceDiscoveryManager(
            embeddedBaseUrl = "https://example.test/",
            cache = NoOpDiscoveryCache(),
            fetchDocument = { null },
            healthCheck = { true },
            isDevMode = true,
        )
        val repo = ImRepository(api, discovery)
        val store = ImUnreadStore(InMemoryImUnreadPersistence())
        return ImSessionCoordinator(
            repository = repo,
            transport = transport,
            unreadStore = store,
            currentUserIdProvider = { userId },
            currentTokenProvider = { "jwt-token" },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
    }

    @Test
    fun oneWayPresence_ignoredForNormalUser_appliedForAuthorOnly() = runBlocking {
        val api = FakeImApiService()
        val transport = FakeTransport()

        // 1. 普通用户角色：收到 im:presence 不得改变当前官方作者恒在线状态
        val userConv = ImConversationDto(
            id = "conv-author",
            rowKey = "conv-author",
            authorEpoch = 1,
            isPinned = true,
            archived = false,
            peerProfile = ImPeerProfile(userId = "author-1", displayName = "作者", isOfficial = true),
            presence = ImPresence(online = true),
        )
        api.conversationsToReturn = listOf(userConv)
        val userCoordinator = createCoordinator(userId = "u1", api = api, transport = transport)
        userCoordinator.onStartupSummary(
            "u1",
            StartupImSummaryDto(
                available = true,
                enabled = true,
                role = ImRole.USER,
                author = StartupImAuthorDto(id = "author-1", nickname = "作者"),
                authorEpoch = 1,
            ),
        )
        userCoordinator.refreshConversations()
        userCoordinator.enterImModule()
        transport.listener?.onPresence(ImPresenceEvent(userId = "author-1", online = false))
        assertTrue(userCoordinator.conversations.value.first().presence.online)

        // 2. 作者角色：收到普通用户的 im:presence 实时更新在线/离线态
        val authorApi = FakeImApiService().apply {
            conversationsToReturn = listOf(
                ImConversationDto(
                    id = "conv-u1",
                    rowKey = "conv-u1",
                    authorEpoch = 1,
                    isPinned = false,
                    archived = false,
                    peerProfile = ImPeerProfile(userId = "u1", displayName = "普通用户", isOfficial = false),
                    presence = ImPresence(online = false),
                ),
            )
        }
        val authorTransport = FakeTransport()
        val authorCoordinator = createCoordinator(userId = "author-1", api = authorApi, transport = authorTransport)
        authorCoordinator.onStartupSummary(
            "author-1",
            StartupImSummaryDto(
                available = true,
                enabled = true,
                role = ImRole.AUTHOR,
                author = StartupImAuthorDto(id = "author-1", nickname = "作者"),
                authorEpoch = 1,
            ),
        )
        authorCoordinator.refreshConversations()
        authorCoordinator.enterImModule()
        authorTransport.listener?.onPresence(ImPresenceEvent(userId = "u1", online = true))
        assertTrue(authorCoordinator.conversations.value.first().presence.online)
        authorTransport.listener?.onPresence(ImPresenceEvent(userId = "u1", online = false))
        assertFalse(authorCoordinator.conversations.value.first().presence.online)
    }

    @Test
    fun sendTextMessage_fallsBackToRestWithSameClientMessageId_andPropagatesMutedError() = runBlocking {
        val api = FakeImApiService()
        val transport = FakeTransport()
        val coordinator = createCoordinator(userId = "u1", api = api, transport = transport)

        // Socket 超时时复用同一 clientMessageId 走 REST 兜底
        transport.isConnected = true
        transport.sendAckResult = ImSocketAck(
            success = false,
            code = -1,
            msg = "timeout",
            errorCode = ImErrorCodes.SOCKET_TIMEOUT,
        )
        val cid = "11111111-1111-4111-8111-111111111111"
        val res = coordinator.sendTextMessage(conversationId = "conv-1", content = "hello", clientMessageId = cid)
        assertEquals(cid, transport.lastSendClientMessageId)
        assertEquals(1, api.sendRequests.size)
        assertEquals(cid, api.sendRequests.first().second.clientMessageId)
        assertEquals("rest-msg-1", res.message.id)

        // Socket 返回业务错误 IM_MUTED 时直接抛出，不再重复调用 REST
        transport.sendAckResult = ImSocketAck(
            success = false,
            code = 403,
            msg = "您当前已被限制发送消息",
            errorCode = ImErrorCodes.IM_MUTED,
            errorDetails = mapOf("forever" to true, "reason" to "刷屏"),
        )
        try {
            coordinator.sendTextMessage(conversationId = "conv-1", content = "blocked", clientMessageId = "22222222-2222-4222-8222-222222222222")
            fail("Expected ImApiException for IM_MUTED")
        } catch (ex: ImApiException) {
            assertTrue(ex.isMuted)
            assertTrue(ex.muteForever)
            assertEquals("刷屏", ex.muteReason)
            assertEquals(1, api.sendRequests.size)
        }
    }
}
