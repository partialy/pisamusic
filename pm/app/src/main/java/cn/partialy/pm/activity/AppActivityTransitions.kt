package cn.partialy.pm.activity

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.annotation.AnimRes
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity

/**
 * 应用内 Activity 统一横向过渡动画。
 */
object AppActivityTransitions {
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

    fun applyPlayerForward(context: Context) {
        context.findActivity()?.overridePendingTransition(
            R.anim.slide_up,
            R.anim.dim_and_scale_out,
        )
    }

    fun applyPlayerBack(activity: Activity) {
        activity.overridePendingTransition(
            R.anim.dim_and_scale_in,
            R.anim.slide_down,
        )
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
