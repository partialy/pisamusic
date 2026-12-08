package cn.partialy.pm.ui.settings

import android.graphics.Rect
import android.view.View
import androidx.core.view.doOnLayout
import androidx.core.widget.NestedScrollView

internal object SettingsDeepTarget {
    fun locate(scroll: NestedScrollView, targetId: Int) {
        if (targetId == 0) return
        scroll.doOnLayout {
            scroll.post {
                val target = scroll.findViewById<View>(targetId) ?: return@post
                if (!target.isShown) return@post
                val rect = Rect()
                target.getDrawingRect(rect)
                scroll.offsetDescendantRectToMyCoords(target, rect)
                scroll.smoothScrollTo(0, rect.top - scroll.paddingTop)
                SettingsTargetPulse().show(target)
            }
        }
    }
}
