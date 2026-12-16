package cn.partialy.pm.ui.im

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import cn.partialy.pm.activity.ImChatActivity
import cn.partialy.pm.im.ImRealtimeUiEvent
import cn.partialy.pm.im.ImSessionCoordinator
import cn.partialy.pm.ui.banner.BannerHandle
import cn.partialy.pm.ui.banner.BannerPriority
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.ImMessageBannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 顶部专用 IM 新消息横幅全局分发器：
 * - App 在前台且收到非己方新消息、且当前不在对应会话的聊天详情页时，通过 PmNotificationBannerHost 弹出专用磨砂横幅；
 * - 同一会话在横幅尚未关闭前连发多条消息时，原地刷新摘要并累加右下角计数；
 * - 点击横幅直达对应聊天详情页；上滑/超时关闭不触发标记已读。
 */
object ImMessageBannerDispatcher {
    private const val BANNER_DURATION_MS = 4500L

    private val installed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var foregroundRef = WeakReference<ComponentActivity>(null)
    @Volatile
    private var activeChatConversationId: String? = null

    private val activeHandles = ConcurrentHashMap<String, BannerHandle>()
    private val pendingCounts = ConcurrentHashMap<String, Int>()

    fun install(application: Application, coordinator: ImSessionCoordinator) {
        if (!installed.compareAndSet(false, true)) return

        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                val comp = activity as? ComponentActivity ?: return
                foregroundRef = WeakReference(comp)
            }

            override fun onActivityPaused(activity: Activity) {
                if (foregroundRef.get() === activity) {
                    foregroundRef.clear()
                }
            }

            override fun onActivityDestroyed(activity: Activity) {
                if (foregroundRef.get() === activity) {
                    foregroundRef.clear()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })

        scope.launch {
            coordinator.events.collect { event ->
                if (event is ImRealtimeUiEvent.MessageReceived) {
                    handleIncomingMessage(coordinator, event)
                }
            }
        }
    }

    /** 聊天详情页 onResume / onPause 登记当前正在查看的会话，避免同会话重复弹横幅。 */
    fun setActiveChatConversation(conversationId: String?) {
        val normalized = conversationId?.trim()?.takeIf { it.isNotEmpty() }
        activeChatConversationId = normalized
        if (normalized != null) {
            pendingCounts.remove(normalized)
            activeHandles.remove(normalized)?.dismiss()
        }
    }

    internal fun shouldShowBanner(
        isFromSelf: Boolean,
        conversationId: String,
        currentActiveChatId: String?,
        hasForegroundActivity: Boolean,
    ): Boolean {
        if (isFromSelf || conversationId.isBlank() || !hasForegroundActivity) return false
        if (currentActiveChatId != null && currentActiveChatId == conversationId) return false
        return true
    }

    private fun handleIncomingMessage(
        coordinator: ImSessionCoordinator,
        event: ImRealtimeUiEvent.MessageReceived,
    ) {
        mainHandler.post {
            val activity = foregroundRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            if (!shouldShowBanner(event.isFromSelf, event.conversationId, activeChatConversationId, activity != null)) {
                return@post
            }
            val hostActivity = activity ?: return@post
            val convId = event.conversationId
            val existingHandle = activeHandles[convId]?.takeIf { it.isShowing() }
            val nextCount = if (existingHandle != null) {
                (pendingCounts[convId] ?: 1) + 1
            } else {
                val convUnread = coordinator.conversations.value
                    .firstOrNull { it.id == convId }
                    ?.unreadCount
                    ?: 0
                maxOf(1, convUnread)
            }
            pendingCounts[convId] = nextCount

            val preview = event.message.content.replace(Regex("\\s*\\n+\\s*"), " ").trim()
            val imSpec = ImMessageBannerSpec(
                conversationId = convId,
                peerDisplayName = event.peerDisplayName.ifBlank { "作者" },
                peerAvatarUrl = event.peerAvatarUrl,
                isOfficial = event.isOfficialPeer,
                preview = preview,
                timestampMs = event.message.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                count = nextCount,
            )
            val spec = BannerSpec(
                id = "im-msg:$convId",
                title = imSpec.peerDisplayName,
                content = preview,
                badgeCount = nextCount,
                durationMs = BANNER_DURATION_MS,
                priority = BannerPriority.HIGH,
                swipeDismissible = true,
                dismissOnClick = true,
                imMessage = imSpec,
            )

            val handle = PmNotificationBanner.show(
                activity = hostActivity,
                spec = spec,
                onClick = {
                    pendingCounts.remove(convId)
                    activeHandles.remove(convId)
                    val conv = coordinator.conversations.value.firstOrNull { it.id == convId }
                    ImChatActivity.start(
                        context = hostActivity,
                        conversationId = convId,
                        peerUserId = conv?.safePeerProfile?.userId.orEmpty(),
                        peerName = imSpec.peerDisplayName,
                        peerAvatar = imSpec.peerAvatarUrl,
                        isOfficial = imSpec.isOfficial,
                        archived = conv?.archived == true,
                        peerOnline = conv?.safePresence?.online ?: imSpec.isOfficial,
                    )
                },
                onDismiss = {
                    // 上滑或超时自动关闭绝不标已读，仅清理本地临时计数
                    pendingCounts.remove(convId)
                    activeHandles.remove(convId)
                },
            )
            activeHandles[convId] = handle
        }
    }
}
