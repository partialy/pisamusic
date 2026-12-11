package cn.partialy.pm.network.qa

import android.content.Context
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import com.google.gson.Gson
import com.google.gson.JsonElement
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SystemApiService,
) {
    private val gson = Gson()

    suspend fun getPublicList(
        offset: Int = 0,
        limit: Int = 20,
        keyword: String? = null,
    ): QaPaginatedList<QaPublicListItemDto> = withContext(Dispatchers.IO) {
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 50)
        val cleanKeyword = keyword?.trim()?.take(100)?.takeIf { it.isNotEmpty() }
        val auth = optionalAuthHeader()
        unwrap(api.getQaPublicList(auth, safeOffset, safeLimit, cleanKeyword), "获取问答列表失败")
    }

    suspend fun getItemDetail(id: String): QaDetailDto = withContext(Dispatchers.IO) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) throw QaApiException(400, "问题标识不能为空")
        val auth = optionalAuthHeader()
        unwrap(api.getQaItemDetail(auth, cleanId), "该问答已撤下或不存在")
    }

    suspend fun getItemComments(
        id: String,
        offset: Int = 0,
        limit: Int = 20,
    ): QaPaginatedList<QaCommentDto> = withContext(Dispatchers.IO) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) throw QaApiException(400, "问题标识不能为空")
        val auth = optionalAuthHeader()
        unwrap(
            api.getQaItemComments(auth, cleanId, offset.coerceAtLeast(0), limit.coerceIn(1, 50)),
            "获取评论失败",
        )
    }

    suspend fun getCommentReplies(
        commentId: String,
        offset: Int = 0,
        limit: Int = 20,
    ): QaPaginatedList<QaReplyDto> = withContext(Dispatchers.IO) {
        val cleanId = commentId.trim()
        if (cleanId.isEmpty()) throw QaApiException(400, "评论标识不能为空")
        val auth = optionalAuthHeader()
        unwrap(
            api.getQaCommentReplies(auth, cleanId, offset.coerceAtLeast(0), limit.coerceIn(1, 50)),
            "获取回复失败",
        )
    }

    suspend fun submitQuestion(
        requestId: String,
        title: String,
        description: String?,
    ): QaMyQuestionDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) throw QaApiException(400, "请填写问题标题")
        val body = QaSubmitQuestionRequest(
            requestId = requestId.trim().take(64),
            title = cleanTitle.take(200),
            description = description?.trim()?.take(2000)?.takeIf { it.isNotEmpty() },
        )
        val result = unwrap(api.submitQaQuestion(auth, body), "提交提问失败")
        ensureGenerationUnchanged(generation)
        result
    }

    suspend fun getMyQuestions(
        offset: Int = 0,
        limit: Int = 20,
    ): QaPaginatedList<QaMyQuestionDto> = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val result = unwrap(
            api.getMyQaQuestions(auth, offset.coerceAtLeast(0), limit.coerceIn(1, 50)),
            "获取我的提问失败",
        )
        ensureGenerationUnchanged(generation)
        result
    }

    suspend fun getMyQuestionDetail(id: String): QaMyQuestionDto = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanId = id.trim()
        if (cleanId.isEmpty()) throw QaApiException(400, "提问标识不能为空")
        val result = unwrap(api.getMyQaQuestionDetail(auth, cleanId), "获取提问详情失败")
        ensureGenerationUnchanged(generation)
        result
    }

    suspend fun postComment(
        faqId: String,
        requestId: String,
        content: String,
        rootCommentId: String? = null,
        replyToCommentId: String? = null,
    ): QaPostCommentOutcome = withContext(Dispatchers.IO) {
        val (auth, generation) = requireAuthScope()
        val cleanFaqId = faqId.trim()
        val cleanContent = content.trim()
        if (cleanFaqId.isEmpty()) throw QaApiException(400, "问题标识不能为空")
        if (cleanContent.isEmpty()) throw QaApiException(400, "请输入评论内容")
        val body = QaPostCommentRequest(
            requestId = requestId.trim().take(64),
            content = cleanContent.take(500),
            rootCommentId = rootCommentId?.trim()?.takeIf { it.isNotEmpty() },
            replyToCommentId = replyToCommentId?.trim()?.takeIf { it.isNotEmpty() },
        )
        val raw: JsonElement = unwrap(api.postQaComment(auth, cleanFaqId, body), "评论发送失败")
        ensureGenerationUnchanged(generation)
        QaContentParser.normalizePostCommentResponse(raw)
    }

    private fun optionalAuthHeader(): String? {
        val session = AccountSessionStore.read(context)
        return session.token.takeIf { session.loggedIn }?.let { "Bearer $it" }
    }

    private fun requireAuthScope(): Pair<String, Long> {
        val generation = AccountSessionStore.libraryGeneration
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn) {
            throw QaApiException(401, "请先登录账号")
        }
        return "Bearer ${session.token}" to generation
    }

    private fun ensureGenerationUnchanged(expectedGeneration: Long) {
        if (AccountSessionStore.libraryGeneration != expectedGeneration) {
            throw QaApiException(409, "账号状态已变更，请重新操作")
        }
    }

    private fun <T> unwrap(response: Response<QaApiResponse<T>>, fallbackMessage: String): T {
        if (!response.isSuccessful) {
            val httpCode = response.code()
            val errorText = runCatching { response.errorBody()?.string() }.getOrNull()
            val parsed = errorText?.let {
                runCatching { gson.fromJson(it, QaApiResponse::class.java) }.getOrNull()
            }
            val code = parsed?.code?.takeIf { it > 0 } ?: httpCode
            val msg = parsed?.msg?.trim()?.takeIf { it.isNotEmpty() } ?: when (code) {
                404 -> "该问答已撤下或不存在"
                403 -> "当前问答暂不开放评论"
                401 -> "请先登录账号"
                else -> fallbackMessage
            }
            throw QaApiException(code, msg)
        }
        val body = response.body() ?: throw QaApiException(500, fallbackMessage)
        if (!body.success || body.code != 0 || body.data == null) {
            val code = if (body.code > 0) body.code else 500
            val msg = body.msg.trim().ifEmpty {
                when (code) {
                    404 -> "该问答已撤下或不存在"
                    403 -> "当前问答暂不开放评论"
                    401 -> "请先登录账号"
                    else -> fallbackMessage
                }
            }
            throw QaApiException(code, msg)
        }
        return body.data
    }
}
