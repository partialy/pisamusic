package cn.partialy.pm.notification

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SystemApiService,
) {
    private val gson = Gson()

    suspend fun refreshSummary(): StartupNotificationSummaryDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val data = unwrap(api.getNotificationSummary(auth), "获取未读通知数失败")
        ensureGenerationUnchanged(generation)
        NotificationUnreadStore.update(data.unreadCount, data.latestAt)
        data
    }

    suspend fun listNotifications(
        offset: Int = 0,
        limit: Int = 20,
        category: String? = null,
        unreadOnly: Boolean = false,
    ): NotificationListPageDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanCategory = category?.takeIf { it.isNotBlank() && it != "all" }
        val data = unwrap(
            api.listNotifications(
                authorization = auth,
                offset = offset.coerceAtLeast(0),
                limit = limit.coerceIn(1, 50),
                category = cleanCategory,
                unreadOnly = if (unreadOnly) "1" else null,
            ),
            "获取站内通知列表失败",
        )
        ensureGenerationUnchanged(generation)
        NotificationUnreadStore.update(data.unreadCount)
        data
    }

    suspend fun getDetail(id: String, markRead: Boolean = true): NotificationDetailDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanId = id.trim()
        if (cleanId.isEmpty()) throw NotificationApiException(400, "通知编号不能为空")
        val data = unwrap(
            api.getNotificationDetail(auth, cleanId, if (markRead) "1" else "0"),
            "读取通知详情失败",
        )
        ensureGenerationUnchanged(generation)
        data
    }

    suspend fun markRead(id: String): NotificationMarkReadResultDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanId = id.trim()
        if (cleanId.isEmpty()) throw NotificationApiException(400, "通知编号不能为空")
        val data = unwrap(api.markNotificationRead(auth, cleanId), "标记已读失败")
        ensureGenerationUnchanged(generation)
        NotificationUnreadStore.update(data.unreadCount, data.latestAt)
        data
    }

    suspend fun markAllRead(category: String? = null): NotificationMarkReadResultDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanCategory = category?.takeIf { it.isNotBlank() && it != "all" }
        val data = unwrap(
            api.markAllNotificationsRead(auth, NotificationMarkAllReadRequest(cleanCategory)),
            "全部标记已读失败",
        )
        ensureGenerationUnchanged(generation)
        NotificationUnreadStore.update(data.unreadCount, data.latestAt)
        data
    }

    suspend fun appeal20028(
        credentialId: String,
        notificationId: String? = null,
    ): Appeal20028ResultDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanId = credentialId.trim()
        if (cleanId.isEmpty()) throw NotificationApiException(400, "凭据编号不能为空")
        val cleanNotifId = notificationId?.trim()?.takeIf { it.isNotEmpty() }
        val response = api.appealMusicCredential20028(auth, cleanId, Appeal20028Request(cleanNotifId))
        ensureGenerationUnchanged(generation)
        if (!response.isSuccessful) {
            val errorText = runCatching { response.errorBody()?.string() }.getOrNull()
            val parsed = errorText?.let {
                runCatching { gson.fromJson(it, NotificationApiResponse::class.java) }.getOrNull()
            }
            val msg = parsed?.msg?.trim()?.takeIf { it.isNotEmpty() }
                ?: "验证失败，请稍等一两分钟再试，或者撤回后重新登录"
            return@withContext Appeal20028ResultDto(
                passed = false,
                enabled = false,
                message = msg,
                errorCode = parsed?.errorCode,
            )
        }
        val body = response.body()
        val data = body?.data
        if (body == null || !body.success || data == null) {
            return@withContext Appeal20028ResultDto(
                passed = false,
                enabled = false,
                message = body?.msg?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "验证失败，请稍等一两分钟再试，或者撤回后重新登录",
                errorCode = body?.errorCode,
            )
        }
        data
    }

    private fun requireAuthScope(): Pair<String, Long> {
        val generation = AccountSessionStore.libraryGeneration
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn) {
            throw NotificationApiException(401, "请先登录账号")
        }
        return "Bearer ${session.token}" to generation
    }

    private fun ensureGenerationUnchanged(expectedGeneration: Long) {
        if (AccountSessionStore.libraryGeneration != expectedGeneration) {
            throw NotificationApiException(409, "账号状态已变更，请重新操作")
        }
    }

    private fun <T> unwrap(response: Response<NotificationApiResponse<T>>, fallbackMessage: String): T {
        if (!response.isSuccessful) {
            val httpCode = response.code()
            val errorText = runCatching { response.errorBody()?.string() }.getOrNull()
            val parsed = errorText?.let {
                runCatching { gson.fromJson(it, NotificationApiResponse::class.java) }.getOrNull()
            }
            val code = parsed?.code?.takeIf { it > 0 } ?: httpCode
            val msg = parsed?.msg?.trim()?.takeIf { it.isNotEmpty() } ?: when (code) {
                404 -> "该通知不存在或已删除"
                401 -> "请先登录账号"
                else -> fallbackMessage
            }
            throw NotificationApiException(code, msg)
        }
        val body = response.body() ?: throw NotificationApiException(500, fallbackMessage)
        if (!body.success || body.code != 0 || body.data == null) {
            val code = if (body.code > 0) body.code else 500
            val msg = body.msg.trim().ifEmpty { fallbackMessage }
            throw NotificationApiException(code, msg)
        }
        return body.data
    }
}
