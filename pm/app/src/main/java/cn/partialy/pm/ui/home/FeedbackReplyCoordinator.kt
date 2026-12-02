package cn.partialy.pm.ui.home

import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.feedback.FeedbackHistoryRepository
import cn.partialy.pm.feedback.UnreadFeedbackRepliesDto
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * 反馈回复汇总提示：
 * - 只在专属消息弹窗之后、公告之前展示一次；
 * - 进程内只出示一次，热刷新不重复弹；
 * - 只要弹窗弹出即异步向服务端标为已读（后续冷启动不再弹窗），
 *   当前会话内保持侧栏红点，直到用户点击「查看」或进入反馈记录页再清空。
 */
@Singleton
class FeedbackReplyCoordinator @Inject constructor(
    private val feedbackHistoryRepository: FeedbackHistoryRepository,
) {
    private val markReadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var presentedInProcess = false

    fun hasPresentedInProcess(): Boolean = presentedInProcess

    suspend fun presentIfNeeded(
        activity: AppCompatActivity,
        unread: UnreadFeedbackRepliesDto,
        onView: () -> Unit,
    ) {
        if (presentedInProcess) return
        if (unread.total <= 0) return
        if (!AccountSessionStore.read(activity).loggedIn) return
        if (activity.isFinishing || activity.isDestroyed) return

        presentedInProcess = true
        // 弹窗一旦弹出即异步通知服务端标为已读，避免后续启动重复弹窗，同时保留当前会话红点
        markReadScope.launch {
            feedbackHistoryRepository.markAllRepliesRead()
        }
        suspendCancellableCoroutine { cont ->
            val dialog = PmMinimalDialog.show(
                context = activity,
                title = activity.getString(R.string.feedback_reply_dialog_title),
                message = activity.getString(R.string.feedback_reply_dialog_message, unread.total),
                cancelText = activity.getString(R.string.feedback_reply_dialog_close),
                confirmText = activity.getString(R.string.feedback_reply_dialog_view),
                confirmColor = ContextCompat.getColor(activity, R.color.pm_dialog_confirm),
                widthDp = 320,
                onCancel = {
                    if (cont.isActive) cont.resume(Unit)
                },
                onConfirm = {
                    onView()
                    if (cont.isActive) cont.resume(Unit)
                },
            )
            cont.invokeOnCancellation {
                if (dialog.isShowing) dialog.dismiss()
            }
        }
    }

    /** 本地模式下不消费也不展示任何启动提示 */
    fun reset() {
        presentedInProcess = false
    }
}
