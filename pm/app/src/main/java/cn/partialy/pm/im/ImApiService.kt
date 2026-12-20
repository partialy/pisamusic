package cn.partialy.pm.im

import cn.partialy.pm.network.storage.StorageUploadPart
import cn.partialy.pm.network.storage.StorageUploadPartRequest
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 联系作者 / 通用 IM REST 接口（走系统加密 client，自动附带当前登录账号 Bearer JWT）。
 */
interface ImApiService {
    @GET("api/im/config")
    suspend fun getConfig(): Response<ImApiResponse<ImUserConfigDto>>

    @POST("api/im/conversations/author")
    suspend fun ensureAuthorConversation(
        @Body body: ImEnsureAuthorConversationRequest = ImEnsureAuthorConversationRequest(),
    ): Response<ImApiResponse<ImEnsureAuthorConversationData>>

    @GET("api/im/conversations")
    suspend fun listConversations(
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 20,
        @Query("archived") archived: Boolean = false,
        @Query("keyword") keyword: String? = null,
    ): Response<ImApiResponse<ImPaginatedList<ImConversationDto>>>

    @GET("api/im/conversations/{id}/messages")
    suspend fun listMessages(
        @Path("id") conversationId: String,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 30,
        @Query("snapshotSeq") snapshotSeq: Long? = null,
        @Query("afterSeq") afterSeq: Long? = null,
    ): Response<ImApiResponse<ImMessagesPageDto>>

    @POST("api/im/conversations/{id}/attachments/token")
    suspend fun createAttachmentToken(
        @Path("id") conversationId: String,
        @Body body: ImAttachmentTokenRequest,
    ): Response<ImApiResponse<ImAttachmentTokenDto>>

    @POST("api/im/conversations/{id}/attachments/complete")
    suspend fun completeAttachmentUpload(
        @Path("id") conversationId: String,
        @Body body: ImAttachmentCompleteRequest,
    ): Response<ImApiResponse<ImAttachmentCompleteDto>>

    @POST("api/im/uploads/{id}/parts")
    suspend fun storageUploadParts(
        @Path("id") sessionId: String,
        @Body body: StorageUploadPartRequest,
    ): Response<ImApiResponse<List<StorageUploadPart>>>

    @POST("api/im/uploads/{id}/renew")
    suspend fun renewStorageUpload(
        @Path("id") sessionId: String,
    ): Response<ImApiResponse<ImAttachmentTokenDto>>

    @POST("api/im/uploads/{id}/abort")
    suspend fun abortStorageUpload(
        @Path("id") sessionId: String,
    ): Response<ImApiResponse<Unit>>

    @POST("api/im/conversations/{id}/messages")
    suspend fun sendMessage(
        @Path("id") conversationId: String,
        @Body body: ImSendMessageRequest,
    ): Response<ImApiResponse<ImSendMessageResultDto>>

    @POST("api/im/conversations/{id}/messages/{messageId}/moderation")
    suspend fun moderateMessage(
        @Path("id") conversationId: String,
        @Path("messageId") messageId: String,
        @Body body: ImModerateMessageRequest,
    ): Response<ImApiResponse<ImModerateMessageResultDto>>

    @POST("api/im/conversations/{id}/read")
    suspend fun markRead(
        @Path("id") conversationId: String,
        @Body body: ImMarkReadRequest,
    ): Response<ImApiResponse<ImMarkReadResultDto>>

    @GET("api/im/unread")
    suspend fun getUnread(): Response<ImApiResponse<ImUnreadSummaryDto>>

    @GET("api/im/mutes/{userId}")
    suspend fun getUserMute(
        @Path("userId") userId: String,
    ): Response<ImApiResponse<ImMuteUserResultDto>>

    @PUT("api/im/mutes/{userId}")
    suspend fun muteUser(
        @Path("userId") userId: String,
        @Body body: ImMuteUserRequest,
    ): Response<ImApiResponse<ImMuteUserResultDto>>

    @DELETE("api/im/mutes/{userId}")
    suspend fun unmuteUser(
        @Path("userId") userId: String,
    ): Response<ImApiResponse<ImUnmuteUserResultDto>>

    @GET("api/im/users/{userId}/detail")
    suspend fun getUserDetail(
        @Path("userId") userId: String,
    ): Response<ImApiResponse<ImUserDetailDto>>
}
