package cn.partialy.pm.ui.guide

import android.app.Activity
import android.content.Context

/**
 * PM 通用聚焦式功能引导公共入口（PmFeatureGuide V1）。
 * - 独立于具体业务，支持任意页面通过 [FeatureGuideSpec] 一键发起真实 View 镂空高亮引导；
 * - 持久化独立存储于 `pm_feature_guides`；
 * - 业务侧执行完目标操作后可调用 [complete] 主动关闭并永久记录完成。
 */
object PmFeatureGuide {

    fun show(activity: Activity, spec: FeatureGuideSpec): FeatureGuideHandle? =
        FeatureGuideCoordinator.show(activity, spec)

    fun complete(
        context: Context,
        id: String,
        policy: GuideShowPolicy = GuideShowPolicy.Once,
    ) {
        FeatureGuideCoordinator.complete(context, id, policy)
    }

    fun isCompleted(
        context: Context,
        id: String,
        policy: GuideShowPolicy = GuideShowPolicy.Once,
    ): Boolean = FeatureGuidePrefs.isCompleted(context, id, policy)

    fun isShowing(activity: Activity, id: String? = null): Boolean =
        FeatureGuideCoordinator.isShowing(activity, id)

    fun dismiss(activity: Activity) {
        FeatureGuideCoordinator.dismiss(activity)
    }

    fun reset(context: Context, id: String) {
        FeatureGuidePrefs.reset(context, id)
    }

    fun resetAll(context: Context) {
        FeatureGuidePrefs.resetAll(context)
    }
}
