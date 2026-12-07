package cn.partialy.pm.ui.settings

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.core.view.doOnLayout
import androidx.core.widget.NestedScrollView

/** Full-width settings controls share the glass header; retain deep-link highlighting. */
internal class SettingsBandController(
    activity: ComponentActivity,
    root: ViewGroup,
    private val scroll: NestedScrollView,
    statusSpacer: View,
) {
    private val header = SettingsHeaderController(activity, root, scroll, statusSpacer = statusSpacer)
    private val pulse = SettingsTargetPulse()

    fun refresh() = header.refresh()

    fun locate(viewId: Int) {
        if (viewId == 0) return
        scroll.doOnLayout {
            scroll.post {
                val target = scroll.findViewById<View>(viewId) ?: return@post
                if (target.visibility != View.VISIBLE) return@post
                val targetPosition = IntArray(2)
                val scrollPosition = IntArray(2)
                target.getLocationOnScreen(targetPosition)
                scroll.getLocationOnScreen(scrollPosition)
                val inset = scroll.paddingTop + (16 * scroll.resources.displayMetrics.density).toInt()
                scroll.smoothScrollBy(0, targetPosition[1] - scrollPosition[1] - inset)
                pulse.show(target)
            }
        }
    }

    fun release() {
        pulse.cancel()
        header.release()
    }
}
