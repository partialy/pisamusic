package cn.partialy.pm.activity

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.AnimRes
import androidx.core.app.ActivityOptionsCompat
import androidx.window.embedding.ActivityEmbeddingController
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.player.PlayerBehindScaleCoordinator

/**
 * 应用内 Activity 统一横向过渡动画。
 */
object AppActivityTransitions {
    fun canOpenDrawer(context: Context): Boolean {
        if (context.resources.getBoolean(R.bool.pm_activity_drawer)) return true
        // 窄栏的资源宽度可能小于门槛，目标抽屉窗口由分栏规则展开。
        val activity = context.findActivity() ?: return false
        return ActivityEmbeddingController.getInstance(activity).isActivityEmbedded(activity)
    }

    fun startDrawerPage(
        context: Context,
        intent: Intent,
        @AnimRes enterAnimation: Int = R.anim.slide_to_left,
        useMiniPlayerTransition: Boolean = false,
    ) {
        if (context.findActivity() == null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        }
        if (canOpenDrawer(context)) {
            val still = R.anim.pm_drawer_window_still
            val options = ActivityOptions.makeCustomAnimation(context, still, still)
            context.startActivity(intent, options.toBundle())
        } else if (useMiniPlayerTransition) {
            startMiniPlayerPage(context, intent, enterAnimation)
        } else {
            context.startActivity(intent)
            applyForward(context)
        }
    }

    fun launchDrawerPage(
        context: Context,
        launcher: ActivityResultLauncher<Intent>,
        intent: Intent,
    ) {
        if (canOpenDrawer(context)) {
            val still = R.anim.pm_drawer_window_still
            launcher.launch(intent, ActivityOptionsCompat.makeCustomAnimation(context, still, still))
        } else {
            launcher.launch(intent)
            applyForward(context)
        }
    }

    @Suppress("DEPRECATION")
    fun startConfiguredPage(context: Context, intent: Intent, animate: Boolean = true) {
        if (context.findActivity() == null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        }
        val component = intent.component
        val usesDrawerTheme = component?.let {
            try {
                context.packageManager.getActivityInfo(it, 0).theme == R.style.Theme_Pm_ActivityDrawer
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        } == true
        if (usesDrawerTheme) {
            startDrawerPage(context, intent, useMiniPlayerTransition = false)
        } else {
            context.startActivity(intent)
            if (animate) applyForward(context)
        }
    }

    fun startMiniPlayerPage(
        context: Context,
        intent: Intent,
        @AnimRes enterAnimation: Int = R.anim.slide_to_left,
        beforeLaunch: () -> Unit = {},
    ) {
        val activity = context.findActivity()
        val launch: () -> Unit = {
            beforeLaunch()
            context.startActivity(intent)
            activity?.overridePendingTransition(enterAnimation, R.anim.dim_and_scale_out)
        }
        val miniPlayerPage = (activity as? BaseActivity)?.miniPlayerPage
        if (miniPlayerPage != null) miniPlayerPage.start(intent, launch) else launch()
    }

    fun applyForward(context: Context) {
        context.findActivity()?.overridePendingTransition(
            R.anim.slide_to_left,
            R.anim.dim_and_scale_out,
        )
    }

    fun applyBack(activity: Activity) {
        activity.overridePendingTransition(
            R.anim.playlist_previous_scale_from_95,
            R.anim.slide_to_right,
        )
    }

    @Suppress("DEPRECATION")
    fun startPlayerSheet(context: Context, intent: Intent) {
        val activity = context.findActivity()
        PlayerBehindScaleCoordinator.prepareHost(activity)
        val still = R.anim.pm_drawer_window_still
        val options = ActivityOptions.makeCustomAnimation(context, still, still)
        context.startActivity(intent, options.toBundle())
        activity?.overridePendingTransition(still, still)
    }

    @Suppress("DEPRECATION")
    fun applyPlayerForward(context: Context) {
        val activity = context.findActivity() ?: return
        activity.overridePendingTransition(0, 0)
    }

    @Suppress("DEPRECATION")
    fun applyPlayerBack(activity: Activity) {
        activity.overridePendingTransition(0, 0)
    }

    private fun Context.findActivity(): Activity? {
        var ctx: Context? = this
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}
