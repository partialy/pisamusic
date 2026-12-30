package cn.partialy.pm.action

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 统一协调公告、问答等底部弹窗触发快捷动作时的隐藏、恢复与防重入生命周期。
 */
internal object PmActionOverlayCoordinator {

    private val OVERLAY_DIALOGS = setOf(
        "sleep_timer",
        "link_import",
        "theme",
        "listen_together",
        "redemption_history",
        "checkin_history",
        "extra_quota_history",
        "play_queue",
        "mini_player_water_settings",
        "lyric_style",
        "dynamic_background_settings",
    )

    private val OVERLAY_PAGES = setOf("redemption")
    private val OVERLAY_OPERATIONS = setOf("share_app")

    private val NAVIGATION_CLOSING_OPERATIONS = setOf(
        "open_setting",
        "open_faq",
        "search",
        "open_playlist",
        "join_room",
        "open_share",
        "check_update",
        "open_login",
        "scan",
    )

    fun isOverlayAction(binding: PmActionBinding?): Boolean {
        val uri = binding?.select("android") ?: return false
        val parsed = runCatching { PmActionProtocol.parse(uri) }.getOrNull() ?: return false
        return when (parsed.operation) {
            "open_page" -> parsed.params["page"] in OVERLAY_PAGES
            "open_dialog" -> parsed.params["dialog"] in OVERLAY_DIALOGS
            in OVERLAY_OPERATIONS -> true
            else -> false
        }
    }

    fun shouldConfirmAnnouncementAfterAction(binding: PmActionBinding?): Boolean {
        val uri = binding?.select("android") ?: return false
        val parsed = runCatching { PmActionProtocol.parse(uri) }.getOrNull() ?: return false
        return when (parsed.operation) {
            "open_page" -> parsed.params["page"] !in OVERLAY_PAGES
            "open_dialog" -> parsed.params["dialog"] !in OVERLAY_DIALOGS
            in NAVIGATION_CLOSING_OPERATIONS -> true
            else -> false
        }
    }

    fun shouldDismissHostSheetAfterAction(binding: PmActionBinding?): Boolean =
        shouldConfirmAnnouncementAfterAction(binding)

    class HostController(
        private val activity: Activity,
        private val dialog: BottomSheetDialog,
        private val scrollView: View? = null,
        private val expandedFraction: Float = 0.85f,
        private val fixedHeightFraction: Float? = null,
    ) {
        private var tempHidden = false
        private var hostDismissed = false
        private var savedScrollY = 0
        private var restoringInFlight = false

        fun markHostDismissed() {
            hostDismissed = true
            tempHidden = false
            restoringInFlight = false
        }

        fun isTemporarilyHidden(): Boolean = tempHidden

        fun execute(binding: PmActionBinding): PmActionResult {
            if (hostDismissed || restoringInFlight || tempHidden) {
                return PmActionResult(false, "BUSY", "请等待当前弹窗关闭")
            }
            val uri = binding.select("android")
            val isOverlay = isOverlayAction(binding)
            if (isOverlay) {
                savedScrollY = readScrollY(scrollView)
                tempHidden = true
                PmMessage.unregister(dialog)
                dialog.hide()
            }
            val ctx = PmActionDispatcher.Context(
                activity = activity,
                onOverlayDismiss = { restoreIfNeeded() },
            )
            val result = PmActionDispatcher.execute(uri, ctx)
            if (!result.success && isOverlay) {
                restoreIfNeeded()
            }
            return result
        }

        private fun restoreIfNeeded() {
            if (!tempHidden || hostDismissed || activity.isFinishing || activity.isDestroyed) {
                tempHidden = false
                return
            }
            restoringInFlight = true
            tempHidden = false
            try {
                PmMessage.register(dialog)
                dialog.show()
                if (fixedHeightFraction != null) {
                    PmBottomSheet.configureExpanded(dialog, fixedHeightFraction = fixedHeightFraction)
                } else {
                    PmBottomSheet.configureExpanded(dialog, maxHeightFraction = expandedFraction)
                }
                val targetScroll = scrollView
                val y = savedScrollY
                targetScroll?.post { restoreScrollY(targetScroll, y) }
            } finally {
                restoringInFlight = false
            }
        }
    }

    fun findScrollableChild(root: View?): View? {
        if (root == null) return null
        if (root is ScrollView || root is NestedScrollView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findScrollableChild(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun readScrollY(view: View?): Int = when (view) {
        is ScrollView -> view.scrollY
        is NestedScrollView -> view.scrollY
        else -> 0
    }

    private fun restoreScrollY(view: View, y: Int) {
        when (view) {
            is ScrollView -> view.scrollTo(0, y)
            is NestedScrollView -> view.scrollTo(0, y)
        }
    }
}
