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
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal enum class ImNotificationDeliveryTarget {
    NONE,
    FOREGROUND_BANNER,
    BACKGROUND_OVERLAY_AND_STATUS_NOTIFICATION,
    BACKGROUND_SYSTEM_NOTIFICATION,
}

/**
 * 顶部专用 IM 新消息横幅与后台系统通知全局分发器：
 * - App 在前台且收到非己方新消息、且当前不在对应会话的聊天详情页时，通过 PmNotificationBannerHost 弹出专用磨砂横幅；
 * - App 不在前台且后台系统通知开关开启时，按服务端策略派发悬浮/状态栏系统通知（支持桌面角标数字与隐私隐藏正文）；
 * - 点击横幅或系统通知直达对应聊天详情页；上滑/超时关闭横幅不触发标记已读；进入聊天页自动清除该会话系统通知。
 */
object ImMessageBannerDispatcher {
    private const val BANNER_DURATION_MS = 4500L

    private val installed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var foregroundRef = WeakReference<ComponentActivity>(null)
    private val startedActivityCount = AtomicInteger(0)
    @Volatile
    private var activeChatConversationId: String? = null
    @Volatile
    private var systemNotifier: ImSystemNotifier? = null

    private val activeHandles = ConcurrentHashMap<String, BannerHandle>()
    private val pendingCounts = ConcurrentHashMap<String, Int>()
    private val backgroundCounts = ConcurrentHashMap<String, Int>()

    fun install(application: Application, coordinator: ImSessionCoordinator) {
        if (!installed.compareAndSet(false, true)) return
        systemNotifier = ImSystemNotifier(application)

        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivityCount.incrementAndGet()
            }

            override fun onActivityStopped(activity: Activity) {
                val next = startedActivityCount.decrementAndGet()
                if (next < 0) startedActivityCount.set(0)
            }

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
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })

        scope.launch {
            var lastUserId = ""
            coordinator.unreadState.collect { snap ->
                val accountSwitched = lastUserId.isNotEmpty() && snap.userId != lastUserId
                lastUserId = snap.userId
                if (accountSwitched || !snap.enabled || snap.unreadCount <= 0) {
                    backgroundCounts.clear()
                    systemNotifier?.cancelAll()
                }
            }
        }

        scope.launch {
            coordinator.events.collect { event ->
                if (event is ImRealtimeUiEvent.MessageReceived) {
                    handleIncomingMessage(coordinator, event)
                }
            }
        }
    }

    /** 聊天详情页 onResume / onPause 登记当前正在查看的会话，避免同会话重复弹横幅并自动清理系统通知。 */
    fun setActiveChatConversation(conversationId: String?) {
        val normalized = conversationId?.trim()?.takeIf { it.isNotEmpty() }
        activeChatConversationId = normalized
        if (normalized != null) {
            pendingCounts.remove(normalized)
            backgroundCounts.remove(normalized)
            activeHandles.remove(normalized)?.dismiss()
            systemNotifier?.cancelConversation(normalized)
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

    internal fun decideDelivery(
        isFromSelf: Boolean,
        conversationId: String,
        currentActiveChatId: String?,
        isAppInForeground: Boolean,
        systemNotificationEnabled: Boolean,
        canDrawOverlays: Boolean = false,
    ): ImNotificationDeliveryTarget {
        if (isFromSelf || conversationId.isBlank()) return ImNotificationDeliveryTarget.NONE
        if (isAppInForeground) {
            return if (currentActiveChatId != null && currentActiveChatId == conversationId) {
                ImNotificationDeliveryTarget.NONE
            } else {
                ImNotificationDeliveryTarget.FOREGROUND_BANNER
            }
        }
        if (!systemNotificationEnabled) return ImNotificationDeliveryTarget.NONE
        return if (canDrawOverlays) {
            ImNotificationDeliveryTarget.BACKGROUND_OVERLAY_AND_STATUS_NOTIFICATION
        } else {
            ImNotificationDeliveryTarget.BACKGROUND_SYSTEM_NOTIFICATION
        }
    }

    private fun handleIncomingMessage(
        coordinator: ImSessionCoordinator,
        event: ImRealtimeUiEvent.MessageReceived,
    ) {
        mainHandler.post {
            val activity = foregroundRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                ?: PmOverlayRuntime.currentForegroundComponentActivity()
            val isAppInForeground = (startedActivityCount.get() > 0 || PmOverlayRuntime.isAppInForeground()) && activity != null
            val unreadSnap = coordinator.unreadState.value
            val notifyConfig = unreadSnap.notificationConfig
            val target = decideDelivery(
                isFromSelf = event.isFromSelf,
                conversationId = event.conversationId,
                currentActiveChatId = activeChatConversationId,
                isAppInForeground = isAppInForeground,
                systemNotificationEnabled = notifyConfig.enabled,
                canDrawOverlays = PmOverlayRuntime.canDrawOverlays(),
            )

            when (target) {
                ImNotificationDeliveryTarget.NONE -> Unit
                ImNotificationDeliveryTarget.FOREGROUND_BANNER -> {
                    val hostActivity = activity ?: return@post
                    showForegroundBanner(coordinator, hostActivity, event)
                }
                ImNotificationDeliveryTarget.BACKGROUND_OVERLAY_AND_STATUS_NOTIFICATION -> {
                    // 优先用我们自己的悬浮窗弹出，同时在系统通知栏留痕（不弹系统横幅避免重叠）。
                    showBackgroundSystemNotification(coordinator, event, forceStatusBarOnly = true)
                    showBackgroundOverlayBanner(coordinator, event, hideContent = notifyConfig.hideContent)
                }
                ImNotificationDeliveryTarget.BACKGROUND_SYSTEM_NOTIFICATION -> {
                    showBackgroundSystemNotification(coordinator, event, forceStatusBarOnly = false)
                }
            }
        }
    }

    private fun showBackgroundOverlayBanner(
        coordinator: ImSessionCoordinator,
        event: ImRealtimeUiEvent.MessageReceived,
        hideContent: Boolean,
    ) {
        if (!PmOverlayRuntime.isScreenInteractiveAndUnlocked()) return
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

        val rawPreview = event.message.displayPreview()
        val displayName = if (hideContent) "联系作者" else event.peerDisplayName.ifBlank { "作者" }
        val preview = if (hideContent) "收到 $nextCount 条新消息" else rawPreview
        val imSpec = ImMessageBannerSpec(
            conversationId = convId,
            peerDisplayName = displayName,
            peerAvatarUrl = if (hideContent) "" else event.peerAvatarUrl,
            isOfficial = if (hideContent) false else event.isOfficialPeer,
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
            spec = spec,
            onClick = {
                pendingCounts.remove(convId)
                backgroundCounts.remove(convId)
                activeHandles.remove(convId)
                systemNotifier?.cancelConversation(convId)
                val conv = coordinator.conversations.value.firstOrNull { it.id == convId }
                val launchContext = PmOverlayRuntime.currentForegroundActivity()
                    ?: PmOverlayRuntime.application()
                    ?: return@show
                ImChatActivity.start(
                    context = launchContext,
                    conversationId = convId,
                    peerUserId = conv?.safePeerProfile?.userId.orEmpty(),
                    peerName = event.peerDisplayName.ifBlank { "作者" },
                    peerAvatar = event.peerAvatarUrl,
                    isOfficial = event.isOfficialPeer,
                    archived = conv?.archived == true,
                    peerOnline = conv?.safePresence?.online ?: event.isOfficialPeer,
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

    private fun showForegroundBanner(
        coordinator: ImSessionCoordinator,
        hostActivity: ComponentActivity,
        event: ImRealtimeUiEvent.MessageReceived,
    ) {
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

        val preview = event.message.displayPreview()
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

    private fun showBackgroundSystemNotification(
        coordinator: ImSessionCoordinator,
        event: ImRealtimeUiEvent.MessageReceived,
        forceStatusBarOnly: Boolean = false,
    ) {
        val notifier = systemNotifier ?: return
        val convId = event.conversationId
        val conv = coordinator.conversations.value.firstOrNull { it.id == convId }
        val prevBgCount = backgroundCounts[convId] ?: 0
        val convUnread = maxOf(prevBgCount + 1, conv?.unreadCount ?: 0)
        backgroundCounts[convId] = convUnread

        val snap = coordinator.unreadState.value
        val totalUnread = maxOf(snap.unreadCount, convUnread)
        val preview = event.message.displayPreview()

        notifier.notifyMessage(
            conversationId = convId,
            peerUserId = conv?.safePeerProfile?.userId.orEmpty(),
            peerDisplayName = event.peerDisplayName.ifBlank { "作者" },
            peerAvatarUrl = event.peerAvatarUrl,
            isOfficial = event.isOfficialPeer,
            archived = conv?.archived == true,
            peerOnline = conv?.safePresence?.online ?: event.isOfficialPeer,
            preview = preview,
            timestampMs = event.message.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
            conversationUnreadCount = convUnread,
            totalUnreadCount = totalUnread,
            config = snap.notificationConfig,
            forceStatusBarOnly = forceStatusBarOnly,
        )
    }
}
