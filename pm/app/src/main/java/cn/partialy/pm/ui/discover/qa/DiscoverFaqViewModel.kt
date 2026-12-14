package cn.partialy.pm.ui.discover.qa

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.qa.QaApiException
import cn.partialy.pm.network.qa.QaCommentDto
import cn.partialy.pm.network.qa.QaDetailDto
import cn.partialy.pm.network.qa.QaMyQuestionDto
import cn.partialy.pm.network.qa.QaPostCommentOutcome
import cn.partialy.pm.network.qa.QaPublicListItemDto
import cn.partialy.pm.network.qa.QaRepository
import cn.partialy.pm.network.qa.QaRequestIdTracker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class QaReplyTarget(
    val rootCommentId: String,
    val replyToCommentId: String,
    val authorName: String,
)

data class DiscoverFaqUiState(
    val loggedIn: Boolean = false,
    val keyword: String = "",
    val items: List<QaPublicListItemDto> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val listLoading: Boolean = false,
    val listLoadingMore: Boolean = false,
    val listInitialized: Boolean = false,
    val listError: String? = null,

    val activeQaId: String? = null,
    val detail: QaDetailDto? = null,
    val detailLoading: Boolean = false,
    val detailNotFound: Boolean = false,
    val detailError: String? = null,

    val comments: List<QaCommentDto> = emptyList(),
    val commentsTotal: Int = 0,
    val commentsHasMore: Boolean = false,
    val commentsLoading: Boolean = false,
    val commentsLoadingMore: Boolean = false,
    val commentsError: String? = null,
    val loadingReplyIds: Set<String> = emptySet(),
    val replyTarget: QaReplyTarget? = null,
    val commentDraft: String = "",
    val commentSubmitting: Boolean = false,

    val myQuestions: List<QaMyQuestionDto> = emptyList(),
    val myQuestionsHasMore: Boolean = false,
    val myQuestionsLoading: Boolean = false,
    val myQuestionsLoadingMore: Boolean = false,
    val myQuestionsLoaded: Boolean = false,
    val myQuestionsError: String? = null,
    val activeMyQuestion: QaMyQuestionDto? = null,
    val myQuestionDetailLoading: Boolean = false,

    val askTitleDraft: String = "",
    val askDescDraft: String = "",
    val askSubmitting: Boolean = false,

    val pendingOpenFaqId: String? = null,
    val pendingFaqSheet: cn.partialy.pm.activity.MainFaqSheetTarget? = null,
) {
    val hasRepliedMine: Boolean
        get() = loggedIn && myQuestions.any { it.status == "replied" || it.status == "published" }
}

@HiltViewModel
class DiscoverFaqViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: QaRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DiscoverFaqUiState(loggedIn = AccountSessionStore.read(context).loggedIn),
    )
    val uiState: StateFlow<DiscoverFaqUiState> = _uiState.asStateFlow()

    private var listGeneration = 0L
    private var detailGeneration = 0L
    private var accountGeneration = 0L

    private val commentRequestIds = QaRequestIdTracker("cmt")
    private val askRequestIds = QaRequestIdTracker("ask")

    fun ensureInitialized() {
        val loggedIn = AccountSessionStore.read(context).loggedIn
        if (_uiState.value.loggedIn != loggedIn) {
            onAccountChanged()
        }
        if (!_uiState.value.listInitialized && !_uiState.value.listLoading) {
            loadPublicList(reset = true)
        }
        if (loggedIn && !_uiState.value.myQuestionsLoaded && !_uiState.value.myQuestionsLoading) {
            loadMyQuestions(reset = true, silent = true)
        }
    }

    fun requestOpenFaqDetail(faqId: String) {
        val clean = faqId.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(pendingOpenFaqId = clean) }
    }

    fun consumePendingOpenFaqId(): String? {
        val id = _uiState.value.pendingOpenFaqId ?: return null
        _uiState.update { it.copy(pendingOpenFaqId = null) }
        return id
    }

    internal fun requestOpenFaqSheet(sheet: cn.partialy.pm.activity.MainFaqSheetTarget) {
        _uiState.update { it.copy(pendingFaqSheet = sheet) }
    }

    internal fun consumePendingFaqSheet(): cn.partialy.pm.activity.MainFaqSheetTarget? {
        val sheet = _uiState.value.pendingFaqSheet ?: return null
        _uiState.update { it.copy(pendingFaqSheet = null) }
        return sheet
    }

    fun setKeyword(keyword: String) {
        _uiState.update { it.copy(keyword = keyword) }
    }

    fun loadPublicList(reset: Boolean = true, keywordOverride: String? = null) {
        if (keywordOverride != null) {
            _uiState.update { it.copy(keyword = keywordOverride) }
        }
        val current = _uiState.value
        if (!reset && (current.listLoading || current.listLoadingMore || !current.hasMore)) return

        val ticket = ++listGeneration
        val offset = if (reset) 0 else current.items.size
        val queryKeyword = _uiState.value.keyword.trim().takeIf { it.isNotEmpty() }

        _uiState.update {
            if (reset) {
                it.copy(listLoading = true, listError = null)
            } else {
                it.copy(listLoadingMore = true)
            }
        }

        viewModelScope.launch {
            runCatching {
                repository.getPublicList(offset = offset, limit = PAGE_LIMIT, keyword = queryKeyword)
            }.onSuccess { page ->
                if (ticket != listGeneration) return@onSuccess
                _uiState.update { state ->
                    val merged = if (reset) {
                        page.list
                    } else {
                        val existing = state.items.mapTo(HashSet()) { it.id }
                        state.items + page.list.filter { existing.add(it.id) }
                    }
                    state.copy(
                        items = merged,
                        total = page.total,
                        hasMore = page.hasMore,
                        listLoading = false,
                        listLoadingMore = false,
                        listInitialized = true,
                        listError = null,
                    )
                }
            }.onFailure { err ->
                if (ticket != listGeneration) return@onFailure
                _uiState.update {
                    it.copy(
                        listLoading = false,
                        listLoadingMore = false,
                        listError = err.message ?: "加载问答列表失败",
                    )
                }
            }
        }
    }

    fun openDetail(faqId: String) {
        val cleanId = faqId.trim()
        if (cleanId.isEmpty()) return
        val ticket = ++detailGeneration
        val isSameItem = _uiState.value.detail?.id == cleanId
        if (!isSameItem) {
            commentRequestIds.clear()
        }
        _uiState.update { state ->
            state.copy(
                activeQaId = cleanId,
                detail = if (isSameItem) state.detail else null,
                detailLoading = true,
                detailNotFound = false,
                detailError = null,
                comments = if (isSameItem) state.comments else emptyList(),
                commentsTotal = if (isSameItem) state.commentsTotal else 0,
                commentsHasMore = if (isSameItem) state.commentsHasMore else false,
                commentsError = null,
                replyTarget = if (isSameItem) state.replyTarget else null,
                commentDraft = if (isSameItem) state.commentDraft else "",
            )
        }

        viewModelScope.launch {
            runCatching {
                repository.getItemDetail(cleanId)
            }.onSuccess { detail ->
                if (ticket != detailGeneration) return@onSuccess
                _uiState.update {
                    it.copy(
                        detail = detail,
                        detailLoading = false,
                        detailNotFound = false,
                        detailError = null,
                    )
                }
                if (detail.isCommentable) {
                    loadComments(cleanId, reset = true, expectedTicket = ticket)
                } else {
                    _uiState.update {
                        it.copy(
                            comments = emptyList(),
                            commentsTotal = 0,
                            commentsHasMore = false,
                            commentsLoading = false,
                            commentsError = null,
                        )
                    }
                }
            }.onFailure { err ->
                if (ticket != detailGeneration) return@onFailure
                val notFound = (err as? QaApiException)?.isNotFound == true
                _uiState.update {
                    it.copy(
                        detail = null,
                        detailLoading = false,
                        detailNotFound = notFound,
                        detailError = if (notFound) null else (err.message ?: "加载问答详情失败"),
                    )
                }
            }
        }
    }

    fun closeDetail() {
        detailGeneration++
        _uiState.update {
            it.copy(
                activeQaId = null,
                detailLoading = false,
                replyTarget = null,
            )
        }
    }

    fun loadComments(faqId: String, reset: Boolean = true, expectedTicket: Long = detailGeneration) {
        val current = _uiState.value
        if (!reset && (current.commentsLoading || current.commentsLoadingMore || !current.commentsHasMore)) return
        val offset = if (reset) 0 else current.comments.size
        _uiState.update {
            if (reset) it.copy(commentsLoading = true, commentsError = null)
            else it.copy(commentsLoadingMore = true)
        }
        viewModelScope.launch {
            runCatching {
                repository.getItemComments(faqId, offset = offset, limit = PAGE_LIMIT)
            }.onSuccess { page ->
                if (expectedTicket != detailGeneration || _uiState.value.activeQaId != faqId) return@onSuccess
                _uiState.update { state ->
                    val merged = if (reset) {
                        page.list
                    } else {
                        val existing = state.comments.mapTo(HashSet()) { it.id }
                        state.comments + page.list.filter { existing.add(it.id) }
                    }
                    state.copy(
                        comments = merged,
                        commentsTotal = page.total,
                        commentsHasMore = page.hasMore,
                        commentsLoading = false,
                        commentsLoadingMore = false,
                        commentsError = null,
                    )
                }
            }.onFailure { err ->
                if (expectedTicket != detailGeneration || _uiState.value.activeQaId != faqId) return@onFailure
                _uiState.update {
                    it.copy(
                        commentsLoading = false,
                        commentsLoadingMore = false,
                        commentsError = err.message ?: "加载评论失败",
                    )
                }
            }
        }
    }

    fun loadMoreReplies(commentId: String, onError: (String) -> Unit) {
        val current = _uiState.value
        val target = current.comments.firstOrNull { it.id == commentId } ?: return
        if (!target.effectiveHasMoreReplies || current.loadingReplyIds.contains(commentId)) return

        val ticket = detailGeneration
        _uiState.update { it.copy(loadingReplyIds = it.loadingReplyIds + commentId) }
        viewModelScope.launch {
            runCatching {
                repository.getCommentReplies(commentId, offset = target.replies.size, limit = PAGE_LIMIT)
            }.onSuccess { page ->
                if (ticket != detailGeneration) return@onSuccess
                _uiState.update { state ->
                    val updated = state.comments.map { item ->
                        if (item.id != commentId) item
                        else {
                            val existing = item.replies.mapTo(HashSet()) { it.id }
                            val nextReplies = item.replies + page.list.filter { existing.add(it.id) }
                            val nextCount = maxOf(item.effectiveReplyCount, page.total, nextReplies.size)
                            item.copy(
                                replies = nextReplies,
                                replyCount = nextCount,
                                hasMoreReplies = page.hasMore && nextReplies.size < nextCount,
                            )
                        }
                    }
                    state.copy(
                        comments = updated,
                        loadingReplyIds = state.loadingReplyIds - commentId,
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(loadingReplyIds = it.loadingReplyIds - commentId) }
                if (ticket == detailGeneration) {
                    onError(err.message ?: "展开回复失败")
                }
            }
        }
    }

    fun setReplyTarget(target: QaReplyTarget?) {
        commentRequestIds.clear()
        _uiState.update { it.copy(replyTarget = target) }
    }

    fun setCommentDraft(draft: String) {
        _uiState.update { it.copy(commentDraft = draft) }
    }

    fun submitComment(
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val state = _uiState.value
        val detail = state.detail ?: return
        if (!detail.isCommentable || state.commentSubmitting) return
        val content = state.commentDraft.trim()
        if (content.isEmpty()) return

        val replyTarget = state.replyTarget
        val payloadKey = "${detail.id}|${replyTarget?.rootCommentId.orEmpty()}|${replyTarget?.replyToCommentId.orEmpty()}|$content"
        val requestId = commentRequestIds.acquire(payloadKey)
        val acctTicket = accountGeneration
        val dTicket = detailGeneration

        _uiState.update { it.copy(commentSubmitting = true) }
        viewModelScope.launch {
            runCatching {
                repository.postComment(
                    faqId = detail.id,
                    requestId = requestId,
                    content = content,
                    rootCommentId = replyTarget?.rootCommentId,
                    replyToCommentId = replyTarget?.replyToCommentId,
                )
            }.onSuccess { outcome ->
                if (acctTicket != accountGeneration || dTicket != detailGeneration) return@onSuccess
                commentRequestIds.clear()
                _uiState.update { current ->
                    var incremented = false
                    val nextComments = when (outcome) {
                        is QaPostCommentOutcome.Reply -> {
                            current.comments.map { item ->
                                if (item.id == outcome.reply.rootCommentId &&
                                    item.replies.none { it.id == outcome.reply.id }
                                ) {
                                    incremented = true
                                    val nextReplies = item.replies + outcome.reply
                                    item.copy(
                                        replies = nextReplies,
                                        replyCount = maxOf(item.effectiveReplyCount + 1, nextReplies.size),
                                    )
                                } else {
                                    item
                                }
                            }
                        }
                        is QaPostCommentOutcome.TopLevel -> {
                            if (current.comments.none { it.id == outcome.comment.id }) {
                                incremented = true
                                listOf(outcome.comment) + current.comments
                            } else {
                                current.comments
                            }
                        }
                    }
                    val nextDetail = if (incremented) {
                        current.detail?.copy(commentCount = current.detail.commentCount + 1)
                    } else {
                        current.detail
                    }
                    val nextItems = if (incremented) {
                        current.items.map { item ->
                            if (item.id == detail.id) item.copy(commentCount = item.commentCount + 1) else item
                        }
                    } else {
                        current.items
                    }
                    current.copy(
                        detail = nextDetail,
                        items = nextItems,
                        comments = nextComments,
                        commentsTotal = if (incremented && outcome is QaPostCommentOutcome.TopLevel) {
                            current.commentsTotal + 1
                        } else {
                            current.commentsTotal
                        },
                        commentDraft = "",
                        replyTarget = null,
                        commentSubmitting = false,
                    )
                }
                onSuccess()
            }.onFailure { err ->
                if (acctTicket == accountGeneration) {
                    _uiState.update { it.copy(commentSubmitting = false) }
                    onError(err.message ?: "发送失败，请重试")
                }
            }
        }
    }

    fun loadMyQuestions(reset: Boolean = true, silent: Boolean = false) {
        if (!AccountSessionStore.read(context).loggedIn) return
        val current = _uiState.value
        if (!reset && (current.myQuestionsLoading || current.myQuestionsLoadingMore || !current.myQuestionsHasMore)) return

        val acctTicket = accountGeneration
        val offset = if (reset) 0 else current.myQuestions.size
        _uiState.update {
            if (reset) {
                it.copy(myQuestionsLoading = !silent, myQuestionsError = null)
            } else {
                it.copy(myQuestionsLoadingMore = true)
            }
        }

        viewModelScope.launch {
            runCatching {
                repository.getMyQuestions(offset = offset, limit = PAGE_LIMIT)
            }.onSuccess { page ->
                if (acctTicket != accountGeneration) return@onSuccess
                _uiState.update { state ->
                    val merged = if (reset) {
                        page.list
                    } else {
                        val existing = state.myQuestions.mapTo(HashSet()) { it.id }
                        state.myQuestions + page.list.filter { existing.add(it.id) }
                    }
                    state.copy(
                        myQuestions = merged,
                        myQuestionsHasMore = page.hasMore,
                        myQuestionsLoading = false,
                        myQuestionsLoadingMore = false,
                        myQuestionsLoaded = true,
                        myQuestionsError = null,
                    )
                }
            }.onFailure { err ->
                if (acctTicket != accountGeneration) return@onFailure
                _uiState.update {
                    it.copy(
                        myQuestionsLoading = false,
                        myQuestionsLoadingMore = false,
                        myQuestionsError = if (silent) it.myQuestionsError else (err.message ?: "获取我的提问失败"),
                    )
                }
            }
        }
    }

    fun openMyQuestionDetail(id: String) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return
        val acctTicket = accountGeneration
        val cached = _uiState.value.myQuestions.firstOrNull { it.id == cleanId }
        _uiState.update {
            it.copy(
                activeMyQuestion = cached,
                myQuestionDetailLoading = true,
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.getMyQuestionDetail(cleanId)
            }.onSuccess { fresh ->
                if (acctTicket != accountGeneration) return@onSuccess
                _uiState.update { state ->
                    val updatedList = state.myQuestions.map { if (it.id == fresh.id) fresh else it }
                    state.copy(
                        myQuestions = updatedList,
                        activeMyQuestion = fresh,
                        myQuestionDetailLoading = false,
                    )
                }
            }.onFailure {
                if (acctTicket != accountGeneration) return@onFailure
                _uiState.update { it.copy(myQuestionDetailLoading = false) }
            }
        }
    }

    fun clearActiveMyQuestion() {
        _uiState.update { it.copy(activeMyQuestion = null, myQuestionDetailLoading = false) }
    }

    fun setAskDraft(title: String, desc: String) {
        _uiState.update { it.copy(askTitleDraft = title, askDescDraft = desc) }
    }

    fun submitQuestion(
        onSuccess: (QaMyQuestionDto) -> Unit,
        onError: (String) -> Unit,
    ) {
        val state = _uiState.value
        if (state.askSubmitting) return
        val title = state.askTitleDraft.trim()
        val desc = state.askDescDraft.trim()
        if (title.isEmpty()) {
            onError("请填写问题标题")
            return
        }
        val requestId = askRequestIds.acquire("$title|$desc")
        val acctTicket = accountGeneration
        _uiState.update { it.copy(askSubmitting = true) }

        viewModelScope.launch {
            runCatching {
                repository.submitQuestion(
                    requestId = requestId,
                    title = title,
                    description = desc.takeIf { it.isNotEmpty() },
                )
            }.onSuccess { created ->
                if (acctTicket != accountGeneration) return@onSuccess
                askRequestIds.clear()
                _uiState.update { current ->
                    current.copy(
                        askTitleDraft = "",
                        askDescDraft = "",
                        askSubmitting = false,
                        myQuestions = listOf(created) + current.myQuestions.filterNot { it.id == created.id },
                        myQuestionsLoaded = true,
                    )
                }
                onSuccess(created)
            }.onFailure { err ->
                if (acctTicket == accountGeneration) {
                    _uiState.update { it.copy(askSubmitting = false) }
                    onError(err.message ?: "提交失败，请重试")
                }
            }
        }
    }

    fun onAccountChanged() {
        accountGeneration++
        commentRequestIds.clear()
        askRequestIds.clear()
        val loggedIn = AccountSessionStore.read(context).loggedIn
        _uiState.update { state ->
            state.copy(
                loggedIn = loggedIn,
                myQuestions = emptyList(),
                myQuestionsHasMore = false,
                myQuestionsLoading = false,
                myQuestionsLoadingMore = false,
                myQuestionsLoaded = false,
                myQuestionsError = null,
                activeMyQuestion = null,
                myQuestionDetailLoading = false,
                askTitleDraft = "",
                askDescDraft = "",
                askSubmitting = false,
                replyTarget = null,
                commentDraft = "",
                commentSubmitting = false,
            )
        }
        if (loggedIn) {
            loadMyQuestions(reset = true, silent = true)
        }
    }

    companion object {
        private const val PAGE_LIMIT = 20
    }
}
