package cn.partialy.pm.ui.insets

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 统一的软键盘显隐动作封装：
 * 优先使用 WindowInsetsControllerCompat，仅在视图已 attach 且窗口有效时请求；
 * 不擅自清除焦点或改写 editor action 业务语义。
 */
object PmImeActions {

    fun show(
        target: View,
        requestFocus: Boolean = true,
    ): Boolean {
        if (requestFocus && !target.hasFocus()) {
            target.requestFocus()
        }
        if (!target.isAttachedToWindow || target.windowToken == null || !target.hasFocus()) {
            return false
        }
        val window = resolveWindow(target)
        if (window != null) {
            WindowCompat.getInsetsController(window, target).show(WindowInsetsCompat.Type.ime())
            return true
        }
        @Suppress("DEPRECATION")
        val controller = ViewCompat.getWindowInsetsController(target)
        if (controller != null) {
            controller.show(WindowInsetsCompat.Type.ime())
            return true
        }
        val imm = target.context.getSystemService(InputMethodManager::class.java) ?: return false
        return imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)
    }

    /**
     * 在下一帧请求焦点并拉起软键盘（适用于刚切为 VISIBLE 的行内搜索框）。
     */
    fun showPost(
        target: View,
        requestFocus: Boolean = true,
    ) {
        if (requestFocus) {
            target.requestFocus()
        }
        target.post {
            if (target.isAttachedToWindow && target.visibility == View.VISIBLE) {
                show(target, requestFocus = requestFocus)
            }
        }
    }

    fun hide(
        target: View?,
        clearFocus: Boolean = false,
    ): Boolean {
        if (target == null) return false
        if (clearFocus && target.hasFocus()) {
            target.clearFocus()
        }
        val token = target.windowToken
        if (!target.isAttachedToWindow || token == null) {
            return false
        }
        val window = resolveWindow(target)
        if (window != null) {
            WindowCompat.getInsetsController(window, target).hide(WindowInsetsCompat.Type.ime())
            return true
        }
        val controller = ViewCompat.getWindowInsetsController(target)
        if (controller != null) {
            controller.hide(WindowInsetsCompat.Type.ime())
            return true
        }
        val imm = target.context.getSystemService(InputMethodManager::class.java) ?: return false
        return imm.hideSoftInputFromWindow(token, 0)
    }

    fun hide(
        activity: Activity,
        clearFocus: Boolean = false,
    ): Boolean {
        val target = activity.currentFocus ?: activity.window?.decorView ?: return false
        return hide(target, clearFocus = clearFocus)
    }

    fun hide(
        dialog: Dialog,
        clearFocus: Boolean = false,
    ): Boolean {
        val target = dialog.currentFocus ?: dialog.window?.decorView ?: return false
        return hide(target, clearFocus = clearFocus)
    }

    private fun resolveWindow(view: View): Window? {
        var ctx: Context? = view.context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) {
                val activityWindow = ctx.window
                // 独立 Dialog 窗口的 windowToken 与 Activity 不同，优先返回 null 以走 ViewCompat.getWindowInsetsController(view)
                return if (activityWindow?.decorView?.windowToken == view.windowToken) {
                    activityWindow
                } else {
                    null
                }
            }
            ctx = ctx.baseContext
        }
        return null
    }
}
