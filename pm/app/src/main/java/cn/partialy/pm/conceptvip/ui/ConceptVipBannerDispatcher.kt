package cn.partialy.pm.conceptvip.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.ConceptVipActivity
import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinOutcome
import cn.partialy.pm.conceptvip.schedule.ConceptVipNotifier
import cn.partialy.pm.ui.banner.BannerPriority
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

internal enum class ConceptVipBannerAction {
    SHOW_NOW,
    SHOW_BACKGROUND_OVERLAY,
    QUEUE_FOR_RESUME,
    SKIP,
}

/**
 * KLAUTO 领取完成 App 内外消息卡片全局分发器：
 * - App 在前台：立即在当前前台页面弹出卡片（有悬浮窗权限走悬浮窗，无权限走当前 Activity）；
 * - App 在后台 + 有悬浮窗权限：弹出悬浮窗卡片（与系统通知栏留痕配合）；
 * - App 在后台 + 无悬浮窗权限且系统通知未发出：暂存结果，回到前台时补弹一次；
 * - App 在后台 + 无悬浮窗权限且系统通知已发出：不再重复补弹。
 */
internal object ConceptVipBannerDispatcher {
    private val installed = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var foregroundRef = WeakReference<ComponentActivity>(null)
    private var pendingSpec: BannerSpec? = null

    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                val componentActivity = activity as? ComponentActivity ?: return
                foregroundRef = WeakReference(componentActivity)
                val queued = pendingSpec ?: return
                pendingSpec = null
                showBannerOn(componentActivity, queued)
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
    }

    internal fun decideBannerAction(
        hasForegroundActivity: Boolean,
        systemNotified: Boolean,
        allowHiddenFallback: Boolean = !systemNotified,
        canDrawOverlays: Boolean = false,
        allowBackgroundOverlay: Boolean = true,
    ): ConceptVipBannerAction = when {
        hasForegroundActivity -> ConceptVipBannerAction.SHOW_NOW
        canDrawOverlays && allowBackgroundOverlay -> ConceptVipBannerAction.SHOW_BACKGROUND_OVERLAY
        allowHiddenFallback && !systemNotified -> ConceptVipBannerAction.QUEUE_FOR_RESUME
        else -> ConceptVipBannerAction.SKIP
    }

    internal fun buildBannerSpec(results: List<ConceptVipCheckinOutcome>): BannerSpec {
        val ok = results.count { it.success }
        val fail = results.size - ok
        val title = when {
            fail == 0 -> "KLAUTO 领取完成（$ok/${results.size} 成功）"
            ok == 0 -> "KLAUTO 领取失败（0/${results.size}）"
            else -> "KLAUTO 领取完成（成功 $ok，失败 $fail）"
        }
        val first = results.firstOrNull()
        val detail = when {
            first == null -> "点击查看执行日志"
            results.size == 1 -> {
                val tail = when {
                    first.error.isNotBlank() -> first.error
                    first.vipEndTime.isNotBlank() -> "VIP 至 ${first.vipEndTime}"
                    first.success -> "点击查看执行日志"
                    else -> "领取未完全成功，点击查看日志"
                }
                "${first.nickname}：$tail"
            }
            fail == 0 && first.vipEndTime.isNotBlank() ->
                "${first.nickname} 等 ${results.size} 个账号已领，VIP 至 ${first.vipEndTime}"
            else -> "点击查看 ${results.size} 个账号的详细执行日志"
        }
        return BannerSpec(
            id = "klauto-checkin-result",
            title = title,
            content = detail,
            durationMs = 6000L,
            priority = BannerPriority.HIGH,
        )
    }

    fun publishResult(
        results: List<ConceptVipCheckinOutcome>,
        systemNotified: Boolean,
        allowHiddenFallback: Boolean = !systemNotified,
        allowBackgroundOverlay: Boolean = true,
    ) {
        if (results.isEmpty()) return
        val spec = buildBannerSpec(results)
        val postBlock = Runnable {
            val activity = foregroundRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                ?: PmOverlayRuntime.currentForegroundComponentActivity()
            when (
                decideBannerAction(
                    hasForegroundActivity = activity != null,
                    systemNotified = systemNotified,
                    allowHiddenFallback = allowHiddenFallback,
                    canDrawOverlays = PmOverlayRuntime.canDrawOverlays(),
                    allowBackgroundOverlay = allowBackgroundOverlay,
                )
            ) {
                ConceptVipBannerAction.SHOW_NOW -> {
                    pendingSpec = null
                    showBannerOn(requireNotNull(activity), spec)
                }
                ConceptVipBannerAction.SHOW_BACKGROUND_OVERLAY -> {
                    if (PmOverlayRuntime.isScreenInteractiveAndUnlocked()) {
                        pendingSpec = null
                        showBackgroundOverlay(spec)
                    } else if (allowHiddenFallback && !systemNotified) {
                        pendingSpec = spec
                    } else {
                        pendingSpec = null
                    }
                }
                ConceptVipBannerAction.QUEUE_FOR_RESUME -> {
                    pendingSpec = spec
                }
                ConceptVipBannerAction.SKIP -> {
                    pendingSpec = null
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            postBlock.run()
        } else {
            mainHandler.post(postBlock)
        }
    }

    private fun showBackgroundOverlay(spec: BannerSpec) {
        PmNotificationBanner.show(
            spec = spec,
            onClick = {
                val app = PmOverlayRuntime.application() ?: return@show
                ConceptVipNotifier(app).cancelResultNotification()
                val launchContext = PmOverlayRuntime.currentForegroundActivity() ?: app
                AppActivityTransitions.startDrawerPage(
                    launchContext,
                    Intent(launchContext, ConceptVipActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            },
        )
    }

    private fun showBannerOn(activity: ComponentActivity, spec: BannerSpec) {
        if (activity.isFinishing || activity.isDestroyed) return
        PmNotificationBanner.show(
            activity = activity,
            spec = spec,
            onClick = {
                if (activity !is ConceptVipActivity) {
                    AppActivityTransitions.startDrawerPage(
                        activity,
                        Intent(activity, ConceptVipActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            },
        )
    }
}
