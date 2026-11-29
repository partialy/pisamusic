package cn.partialy.pm.ui.home

import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.feedback.UnreadFeedbackRepliesDto
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * 反馈回复汇总提示：
 * - 只在专属消息弹窗之后、公告之前展示一次；
 * - 进程内只出示一次，热刷新不重复弹；
 * - 点「关闭」不标已读，下次冷启动仍会提示；点「查看」跳记录页并标记已读。
 */
@Singleton
class FeedbackReplyCoordinator @Inject constructor() {
    private var presentedInProcess = false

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
