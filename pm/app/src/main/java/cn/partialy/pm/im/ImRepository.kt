package cn.partialy.pm.im

import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 封装 IM REST 接口调用、统一解析业务错误码并规范化相对头像 URL。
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

    suspend fun getConfig(): ImUserConfigDto {
        val raw = unwrap(apiService.getConfig(), "读取即时通讯配置失败")
        return raw.copy(author = raw.author?.let(::normalizePeerProfile))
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
        return raw.copy(list = raw.list.orEmpty().map { it.copy(localStatus = ImMessageSendStatus.SENT) })
    }

    suspend fun sendMessage(
        conversationId: String,
        clientMessageId: String,
        content: String,
    ): ImSendMessageResultDto {
        val raw = unwrap(
            apiService.sendMessage(
                conversationId = conversationId,
                body = ImSendMessageRequest(
                    clientMessageId = clientMessageId,
                    content = content,
                    messageType = "text",
                ),
            ),
            "发送消息失败",
        )
        return raw.copy(message = raw.message.copy(localStatus = ImMessageSendStatus.SENT))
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
