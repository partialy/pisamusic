package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.widget.PmSheetLayout
import kotlin.math.roundToInt

/** 所有主题分类共用同一设置面板；关闭不提交正式主题。 */
internal class ThemeEditorOptionsSheet(
    private val context: Context,
    title: String,
    private val onReset: () -> Unit,
    private val buildContent: () -> View,
    private val onClosed: () -> Unit,
) {
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    private val dialog = PmBottomSheet.createDialog(context)
    private val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = NestedScrollView(context).apply {
        tag = "pm_sheet_body"
        isVerticalScrollBarEnabled = false
        addView(content)
    }

    init {
        val root = PmSheetLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(16), 0, dp(16), dp(12))
        }
        LayoutInflater.from(context).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)
        root.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = title
                gravity = Gravity.CENTER_VERTICAL
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.player_theme_text_primary))
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(TextView(context).apply {
                text = "重置"
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.player_theme_accent))
                setOnClickListener { onReset(); refresh() }
            }, LinearLayout.LayoutParams(dp(56), dp(44)))
        })
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.78f) }
        dialog.setOnDismissListener { onClosed() }
    }

    fun refresh() {
        val y = scroll.scrollY
        content.removeAllViews()
        content.addView(buildContent(), LinearLayout.LayoutParams(-1, -2))
        scroll.post { scroll.scrollTo(0, y) }
    }

    fun show() { refresh(); dialog.show() }
    fun dismiss() = dialog.dismiss()
}
