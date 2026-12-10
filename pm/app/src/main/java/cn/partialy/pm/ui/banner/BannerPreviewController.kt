package cn.partialy.pm.ui.banner

import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import cn.partialy.pm.R

/** Debug 页使用独立 ID 和模拟数据，不接触真实权限或 App 消息状态。 */
internal class BannerPreviewController(
    private val activity: ComponentActivity,
    root: View,
) {
    private data class Preview(var spec: BannerSpec, var handle: BannerHandle? = null)
    private val active = linkedMapOf<String, Preview>()
    private val events = ArrayDeque<String>()
    private val output = root.findViewById<TextView>(R.id.bannerPreviewEvents)
    private var released = false

    fun bind(root: View) {
        root.findViewById<View>(R.id.btnBannerPersistent).setOnClickListener {
            show(BannerSpec("debug_persistent", "常驻通知", activity.getText(R.string.dev_banner_persistent_content), badgeCount = 1))
        }
        root.findViewById<View>(R.id.btnBannerTimed).setOnClickListener {
            show(BannerSpec("debug_timed", "通知预览", activity.getText(R.string.dev_banner_timed_content), durationMs = 5000))
        }
        root.findViewById<View>(R.id.btnBannerPermission).setOnClickListener {
            show(BannerSpec("debug_permission", activity.getText(R.string.permission_guide_title),
                activity.getText(R.string.permission_guide_content), badgeCount = 2,
                priority = BannerPriority.HIGH, dismissOnClick = false))
        }
        root.findViewById<View>(R.id.btnBannerQueue).setOnClickListener {
            closeAll()
            val content = activity.getText(R.string.dev_banner_queue_content)
            show(BannerSpec("debug_queue_low", "队列 · LOW", content, durationMs = 3000, priority = BannerPriority.LOW))
            show(BannerSpec("debug_queue_normal", "队列 · NORMAL", content, durationMs = 3000))
            show(BannerSpec("debug_queue_high", "队列 · HIGH", content, badgeCount = 3, durationMs = 3000,
                priority = BannerPriority.HIGH))
        }
        root.findViewById<View>(R.id.btnBannerBadge).setOnClickListener {
            val preview = active.values.firstOrNull { it.handle?.isShowing() == true }
            if (preview == null) {
                show(BannerSpec("debug_badge", "角标预览", "继续点击更新角标，观察 99+ 与清零。", badgeCount = 98))
            } else {
                val next = when {
                    preview.spec.badgeCount >= 100 -> 0
                    else -> preview.spec.badgeCount + 1
                }
                preview.spec = preview.spec.copy(badgeCount = next)
                preview.handle?.update(preview.spec)
                log("UPDATE · ${preview.spec.id} · badge=$next")
            }
        }
        root.findViewById<View>(R.id.btnBannerDismiss).setOnClickListener { closeAll() }
    }

    private fun show(spec: BannerSpec) {
        if (released) return
        val preview = active[spec.id] ?: Preview(spec).also { active[spec.id] = it }
        preview.spec = spec
        preview.handle = PmNotificationBanner.show(activity, spec,
            onClick = { log("CLICK · ${spec.id}") },
            onDismiss = { reason ->
                if (active[spec.id] === preview) active.remove(spec.id)
                // CLICK 已由点击回调记录；这里保留真实关闭原因。
                log("DISMISS · ${spec.id} · ${reason.name}")
            },
        )
        log("SHOW · ${spec.id}")
    }

    private fun log(message: String) {
        if (released) return
        events.addFirst(message)
        while (events.size > 8) events.removeLast()
        output.text = activity.getString(R.string.dev_banner_event_title) + "\n" + events.joinToString("\n")
    }

    private fun closeAll() {
        active.values.toList().forEach { it.handle?.dismiss() }
        active.clear()
    }

    fun release() {
        released = true
        closeAll()
    }
}
