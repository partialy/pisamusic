package cn.partialy.pm.ui.guide

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 聚焦式功能引导调度与生命周期协调器。
 * - 全局仅持弱引用，Activity 暂停或销毁时自动清理遮罩且不误标完成；
 * - 同一 Activity 仅展示一个引导，新引导可替换旧引导或跳过已完成引导。
 */
internal object FeatureGuideCoordinator {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val overlays = WeakHashMap<Activity, WeakReference<PmFeatureGuideOverlay>>()
    private var lifecycleRegistered = false

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun ensureLifecycleRegistered(activity: Activity) {
        if (lifecycleRegistered) return
        val app = activity.application ?: return
        lifecycleRegistered = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPaused(act: Activity) {
                dismissForActivity(act, GuideDismissReason.HostPaused, immediate = true)
            }

            override fun onActivityDestroyed(act: Activity) {
                dismissForActivity(act, GuideDismissReason.HostDestroyed, immediate = true)
            }

            override fun onActivityCreated(act: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(act: Activity) = Unit
            override fun onActivityResumed(act: Activity) = Unit
            override fun onActivityStopped(act: Activity) = Unit
            override fun onActivitySaveInstanceState(act: Activity, outState: Bundle) = Unit
        })
    }

    fun show(activity: Activity, spec: FeatureGuideSpec): FeatureGuideHandle? {
        if (activity.isFinishing || activity.isDestroyed) return null
        if (spec.id.isBlank() || spec.targets.isEmpty()) return null
        if (FeatureGuidePrefs.isCompleted(activity, spec.id, spec.showPolicy)) return null

        ensureLifecycleRegistered(activity)

        val existing = overlays[activity]?.get()
        if (existing != null && existing.isShowing()) {
            if (existing.spec.id == spec.id) {
                return createHandle(existing)
            }
            existing.dismiss(GuideDismissReason.Replaced, immediate = true)
        }

        val overlay = PmFeatureGuideOverlay(
            activity = activity,
            spec = spec,
            onDismissed = { reason ->
                if (overlays[activity]?.get() === null) {
                    overlays.remove(activity)
                } else if (overlays[activity]?.get()?.spec?.id == spec.id) {
                    overlays.remove(activity)
                }
                if (reason.marksCompleted) {
                    FeatureGuidePrefs.markCompleted(activity, spec.id, spec.showPolicy)
                }
                spec.onDismiss?.invoke(reason)
            },
        )

        if (!overlay.attachToActivity()) return null
        overlays[activity] = WeakReference(overlay)
        return createHandle(overlay)
    }

    fun complete(context: Context, id: String, policy: GuideShowPolicy = GuideShowPolicy.Once) {
        FeatureGuidePrefs.markCompleted(context, id, policy)
        runOnMain {
            val activeEntries = overlays.values.mapNotNull { it.get() }
            activeEntries.forEach { overlay ->
                if (overlay.spec.id == id && overlay.isShowing()) {
                    overlay.dismiss(GuideDismissReason.CompletedExternally)
                }
            }
        }
    }

    fun dismiss(activity: Activity) {
        runOnMain {
            dismissForActivity(activity, GuideDismissReason.Replaced, immediate = false)
        }
    }

    fun isShowing(activity: Activity, id: String? = null): Boolean {
        val current = overlays[activity]?.get() ?: return false
        if (!current.isShowing()) return false
        return id == null || current.spec.id == id
    }

    private fun dismissForActivity(
        activity: Activity,
        reason: GuideDismissReason,
        immediate: Boolean,
    ) {
        val overlay = overlays.remove(activity)?.get() ?: return
        if (overlay.isShowing()) {
            overlay.dismiss(reason, immediate = immediate)
        }
    }

    private fun createHandle(overlay: PmFeatureGuideOverlay): FeatureGuideHandle {
        val weak = WeakReference(overlay)
        return object : FeatureGuideHandle {
            override fun dismiss() {
                runOnMain {
                    weak.get()?.dismiss(GuideDismissReason.CloseButton)
                }
            }

            override fun isShowing(): Boolean = weak.get()?.isShowing() == true
        }
    }
}
