package cn.partialy.pm.ui.home

import android.app.Activity
import android.content.Context
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.ui.guide.FeatureGuideSpec
import cn.partialy.pm.ui.guide.GuideInteraction
import cn.partialy.pm.ui.guide.GuidePlacement
import cn.partialy.pm.ui.guide.GuideShape
import cn.partialy.pm.ui.guide.GuideShowPolicy
import cn.partialy.pm.ui.guide.GuideTarget
import cn.partialy.pm.ui.guide.PmFeatureGuide
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.utils.SettingsPrefs

/**
 * 导航栏焕新 V2 业务侧功能引导封装。
 * 只维护底栏引导的文案、目标 View 组装与展示资格判断，所有渲染与持久化交由通用组件 [PmFeatureGuide]。
 */
internal object BottomNavFeatureGuide {

    const val GUIDE_ID = "bottom_nav_refresh_v2"

    fun isCompleted(context: Context): Boolean =
        PmFeatureGuide.isCompleted(context, GUIDE_ID, GuideShowPolicy.Once)

    fun complete(context: Context) {
        PmFeatureGuide.complete(context, GUIDE_ID, GuideShowPolicy.Once)
    }

    /**
     * 判断当前是否满足导航栏焕新引导的静态业务资格（纯函数便于单测）。
     */
    internal fun isEligible(
        completed: Boolean,
        style: SettingsPrefs.BottomNavStyle,
        startupNoticesFinished: Boolean,
        hasBlockingLaunchAction: Boolean,
        permissionGuideBusy: Boolean,
        drawerOpen: Boolean,
    ): Boolean {
        if (completed) return false
        if (!style.isFloating) return false
        if (!startupNoticesFinished) return false
        if (hasBlockingLaunchAction) return false
        if (permissionGuideBusy) return false
        if (drawerOpen) return false
        return true
    }

    fun tryShow(
        activity: Activity,
        floatingNavView: PmFloatingBottomNavView,
        canShowNow: () -> Boolean,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!canShowNow()) return
        if (isCompleted(activity)) return
        if (!SettingsPrefs.getBottomNavStyle(activity).isFloating) return
        if (!floatingNavView.isVisible) return

        val showNow = {
            if (!activity.isFinishing &&
                !activity.isDestroyed &&
                canShowNow() &&
                !isCompleted(activity) &&
                SettingsPrefs.getBottomNavStyle(activity).isFloating &&
                floatingNavView.isVisible &&
                floatingNavView.isAttachedToWindow &&
                !PmFeatureGuide.isShowing(activity, GUIDE_ID)
            ) {
                val targetViews = floatingNavView.guideHighlightViews()
                    .filter { it.isShown && it.width > 0 && it.height > 0 }
                if (targetViews.isNotEmpty()) {
                    PmFeatureGuide.show(
                        activity = activity,
                        spec = FeatureGuideSpec(
                            id = GUIDE_ID,
                            title = activity.getString(R.string.guide_bottom_nav_refresh_title),
                            message = activity.getString(R.string.guide_bottom_nav_refresh_message),
                            targets = targetViews.map { targetView ->
                                GuideTarget(
                                    view = targetView,
                                    shape = GuideShape.Pill,
                                    paddingDp = 4f,
                                )
                            },
                            placement = GuidePlacement.Above,
                            interaction = GuideInteraction.PassThroughTarget,
                            showPolicy = GuideShowPolicy.Once,
                            confirmText = activity.getString(R.string.guide_action_confirm_default),
                        ),
                    )
                }
            }
        }

        if (floatingNavView.isLaidOut && floatingNavView.width > 0 && floatingNavView.height > 0) {
            floatingNavView.post { showNow() }
        } else {
            floatingNavView.doOnLayout { floatingNavView.post { showNow() } }
        }
    }
}
