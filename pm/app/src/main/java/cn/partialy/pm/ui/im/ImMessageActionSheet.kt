package cn.partialy.pm.ui.im

import android.text.TextUtils
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider

/**
 * IM 聊天消息长按操作菜单（基于 PmBottomSheet，操作在弹窗关闭后执行，避免弹层重叠）。
 */
object ImMessageActionSheet {
    fun show(
        activity: FragmentActivity,
        summary: String,
        items: List<ActionMenuItem>,
    ): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()

        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(0, 0, 0, dp(16))
        }

        val inflater = LayoutInflater.from(activity)
        inflater.inflate(R.layout.include_pm_bottom_sheet_handle, root, true)

        if (summary.isNotBlank()) {
            val header = TextView(activity).apply {
                text = summary
                textSize = 13f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(activity, R.color.im_text_secondary))
                setPadding(dp(20), dp(4), dp(20), dp(12))
            }
            root.addView(
                header,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            root.addView(
                MaterialDivider(activity),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        var selectedAction: (() -> Unit)? = null
        items.forEach { item ->
            val row = inflater.inflate(R.layout.item_action_menu_row, root, false)
            val icon = row.findViewById<ImageView>(R.id.actionMenuItemIcon)
            val text = row.findViewById<TextView>(R.id.actionMenuItemText)
            val color = item.colorRes?.let { ContextCompat.getColor(activity, it) }
                ?: MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface)
            icon.setImageResource(item.iconRes)
            icon.setColorFilter(color)
            text.text = item.text
            text.setTextColor(color)
            val alpha = if (item.dimmed) 0.42f else 1f
            icon.alpha = alpha
            text.alpha = alpha
            row.setOnClickListener {
                selectedAction = item.onClick
                dialog.dismiss()
            }
            root.addView(row)
        }

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.65f)
        }
        dialog.setOnDismissListener {
            val action = selectedAction
            selectedAction = null
            action?.invoke()
        }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
