package cn.partialy.pm.im

import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import cn.partialy.pm.network.storage.StorageUploadPart
import cn.partialy.pm.network.storage.StorageUploadPartRequest
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 封装 IM REST 接口调用、统一解析业务错误码并规范化相对头像与附件 URL。
 */
@Singleton
class ImRepository @Inject constructor(
    private val apiService: ImApiService,
    private val serviceDiscoveryManager: ServiceDiscoveryManager,
) {
    private val gson = Gson()

    fun resolveAssetUrl(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        return runCatching { serviceDiscoveryManager.resolveAssetUrl(trimmed) }.getOrDefault(trimmed)
    }

    fun normalizePeerProfile(profile: ImPeerProfile): ImPeerProfile = profile.copy(
        avatarUrl = resolveAssetUrl(profile.avatarUrl),
    )

    fun normalizeConversation(conv: ImConversationDto): ImConversationDto = conv.copy(
        peerProfile = normalizePeerProfile(conv.safePeerProfile),
        presence = conv.safePresence,
    )

    fun normalizeMessage(msg: ImMessageDto): ImMessageDto {
        val normalizedPayload = msg.payload?.let { p ->
            if (p.url.isNotBlank()) p.copy(url = resolveAssetUrl(p.url)) else p
        }
        return msg.copy(
            payload = normalizedPayload,
            localStatus = msg.localStatus ?: ImMessageSendStatus.SENT,
        )
    }

    suspend fun getConfig(): ImUserConfigDto {
        val raw = unwrap(apiService.getConfig(), "读取即时通讯配置失败")
        return raw.copy(
            author = raw.author?.let(::normalizePeerProfile),
            attachmentPolicy = raw.attachmentPolicy?.sanitized(),
        )
    }

    suspend fun ensureAuthorConversation(): ImEnsureAuthorConversationData {
        val raw = unwrap(apiService.ensureAuthorConversation(), "创建联系作者会话失败")
        return raw.copy(conversation = normalizeConversation(raw.conversation))
    }

    suspend fun listConversations(
        offset: Int = 0,
        limit: Int = 20,
        archived: Boolean = false,
        keyword: String? = null,
    ): ImPaginatedList<ImConversationDto> {
        val normalizedKeyword = keyword?.trim()?.takeIf { it.isNotEmpty() }
        val raw = unwrap(
            apiService.listConversations(
                offset = offset.coerceAtLeast(0),
                limit = limit.coerceIn(1, 100),
                archived = archived,
                keyword = normalizedKeyword,
            ),
            "获取会话列表失败",
        )
        return raw.copy(list = raw.list.orEmpty().map(::normalizeConversation))
    }

    suspend fun listMessages(
        conversationId: String,
        offset: Int = 0,
        limit: Int = 30,
        snapshotSeq: Long? = null,
        afterSeq: Long? = null,
    ): ImMessagesPageDto {
        val raw = unwrap(
            apiService.listMessages(
                conversationId = conversationId,
                offset = offset.coerceAtLeast(0),
                limit = limit.coerceIn(1, 100),
                snapshotSeq = snapshotSeq,
                afterSeq = afterSeq,
            ),
            "获取消息历史失败",
        )
        return raw.copy(list = raw.list.orEmpty().map { normalizeMessage(it.copy(localStatus = ImMessageSendStatus.SENT)) })
    }

    suspend fun createAttachmentToken(
        conversationId: String,
        kind: String,
        fileName: String,
        fileSize: Long,
        mimeType: String,
    ): ImAttachmentTokenDto {
        return unwrap(
            apiService.createAttachmentToken(
                conversationId = conversationId,
                body = ImAttachmentTokenRequest(
                    kind = kind,
                    fileName = fileName,
                    fileSize = fileSize,
                    mimeType = mimeType,
                ),
            ),
            "申请附件上传凭证失败",
        )
    }

    suspend fun completeAttachmentUpload(
        conversationId: String,
        kind: String,
        sessionId: String,
        fileName: String,
        width: Int? = null,
        height: Int? = null,
        isOriginal: Boolean? = null,
    ): ImAttachmentCompleteDto {
        val raw = unwrap(
            apiService.completeAttachmentUpload(
                conversationId = conversationId,
                body = ImAttachmentCompleteRequest(
                    kind = kind,
                    sessionId = sessionId,
                    fileName = fileName,
                    width = width,
                    height = height,
                    isOriginal = isOriginal,
                ),
            ),
            "确认附件上传失败",
        )
        return raw.copy(url = resolveAssetUrl(raw.url))
    }

    suspend fun storageUploadParts(sessionId: String, partNumbers: List<Int>): List<StorageUploadPart> {
        return unwrap(
            apiService.storageUploadParts(sessionId, StorageUploadPartRequest(partNumbers)),
            "获取分片上传凭证失败",
        )
    }

    suspend fun renewStorageUpload(sessionId: String): ImAttachmentTokenDto {
        return unwrap(
            apiService.renewStorageUpload(sessionId),
            "续签上传凭证失败",
        )
    }

    suspend fun abortStorageUpload(sessionId: String) {
        runCatching { apiService.abortStorageUpload(sessionId) }
    }

    suspend fun sendMessage(
        conversationId: String,
        clientMessageId: String,
        content: String? = null,
        messageType: String = ImMessageType.TEXT,
        fileId: String? = null,
        isOriginal: Boolean? = null,
    ): ImSendMessageResultDto {
        val raw = unwrap(
            apiService.sendMessage(
                conversationId = conversationId,
                body = ImSendMessageRequest(
                    clientMessageId = clientMessageId,
                    content = content,
                    messageType = messageType,
                    fileId = fileId,
                    isOriginal = isOriginal,
                ),
            ),
            "发送消息失败",
        )
        return raw.copy(message = normalizeMessage(raw.message.copy(localStatus = ImMessageSendStatus.SENT)))
    }

    suspend fun moderateMessage(
        conversationId: String,
        messageId: String,
        action: String,
    ): ImModerateMessageResultDto {
        return unwrap(
            apiService.moderateMessage(
                conversationId = conversationId,
                messageId = messageId,
                body = ImModerateMessageRequest(action = action),
            ),
            "操作消息失败",
        )
    }

    suspend fun markRead(
        conversationId: String,
        throughSeq: Long,
    ): ImMarkReadResultDto {
        return unwrap(
            apiService.markRead(
                conversationId = conversationId,
                body = ImMarkReadRequest(throughSeq = throughSeq.coerceAtLeast(0L)),
            ),
            "标记已读失败",
        )
    }

    suspend fun getUnread(): ImUnreadSummaryDto {
        return unwrap(apiService.getUnread(), "读取未读数失败")
    }

    suspend fun getUserMute(userId: String): ImMuteUserResultDto {
        return unwrap(apiService.getUserMute(userId), "读取用户禁言状态失败")
    }

    suspend fun muteUser(
        userId: String,
        mutedUntil: Long? = null,
        reason: String = "",
    ): ImMuteUserResultDto {
        return unwrap(
            apiService.muteUser(
                userId = userId,
                body = ImMuteUserRequest(mutedUntil = mutedUntil, reason = reason),
            ),
            "禁言用户失败",
        )
    }

    suspend fun unmuteUser(userId: String): ImUnmuteUserResultDto {
        return unwrap(apiService.unmuteUser(userId), "解除禁言失败")
    }

    suspend fun getUserDetail(userId: String): ImUserDetailDto {
        val raw = unwrap(apiService.getUserDetail(userId), "获取用户详情失败")
        return raw.copy(avatarUrl = resolveAssetUrl(raw.avatarUrl))
    }

    private fun <T> unwrap(response: Response<ImApiResponse<T>>, fallbackMessage: String): T {
        if (response.isSuccessful) {
            val body = response.body()
            if (body != null && body.success && body.code == 0 && body.data != null) {
                return body.data
            }
            throw ImApiException(
                httpStatus = response.code(),
                errorCode = null,
                message = body?.msg?.takeIf { it.isNotBlank() } ?: fallbackMessage,
            )
        }
        throw parseErrorResponse(response.code(), response.errorBody()?.string(), fallbackMessage)
    }

    internal fun parseErrorResponse(
        httpStatus: Int,
        rawErrorBody: String?,
        fallbackMessage: String,
    ): ImApiException {
        if (rawErrorBody.isNullOrBlank()) {
            return ImApiException(httpStatus = httpStatus, errorCode = null, message = fallbackMessage)
        }
        val root = runCatching { gson.fromJson(rawErrorBody, JsonObject::class.java) }.getOrNull()
            ?: return ImApiException(httpStatus = httpStatus, errorCode = null, message = fallbackMessage)

        val msg = root.get("msg")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
            ?: fallbackMessage
        val dataObj = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
        val errorCode = dataObj?.get("errorCode")?.takeIf { !it.isJsonNull }?.asString
            ?: root.get("errorCode")?.takeIf { !it.isJsonNull }?.asString
        val details = buildMap<String, Any?> {
            dataObj?.entrySet()?.forEach { (key, element) ->
                put(key, jsonElementToPrimitive(element))
            }
        }
        return ImApiException(
            httpStatus = httpStatus,
            errorCode = errorCode,
            message = msg,
            details = details,
        )
    }

    private fun jsonElementToPrimitive(element: JsonElement?): Any? {
        if (element == null || element.isJsonNull) return null
        if (element.isJsonPrimitive) {
            val prim = element.asJsonPrimitive
            return when {
                prim.isBoolean -> prim.asBoolean
                prim.isNumber -> prim.asLong
                else -> prim.asString
            }
        }
        return element.toString()
    }
}
