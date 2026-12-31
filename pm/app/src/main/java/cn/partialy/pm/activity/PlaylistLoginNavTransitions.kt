package cn.partialy.pm.activity

import android.app.Activity
import android.content.Context

/**
 * 酷狗与网易云导入登录页的进出动画。
 */
object PlaylistLoginNavTransitions {

    /** 在调用方 `startActivity` 之后立即调用（需 [Context] 为 [Activity]）。 */
    fun applyOpenFromCaller(context: Context) {
        AppActivityTransitions.applyForward(context)
    }

    /** 在 `super.finish()` 之后调用。 */
    fun applyCloseAfterFinish(activity: Activity) {
        AppActivityTransitions.applyBack(activity)
    }
}
