package cn.partialy.pm.ui.player

import android.app.Dialog
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.comment.dp
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.SongInfoHeaderBinder
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider

object PlayerActionGrid {
    data class Item(
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
        val enabled: Boolean = true,
        val emphasis: Boolean = false,
        val tintIcon: Boolean = true,
        val onClick: () -> Unit,
    )

    fun show(activity: FragmentActivity, song: SongInfo, sections: List<List<Item>>): Dialog {
        val isLandscape = PmAdaptiveMetrics.isLandscape(activity)
        val columns = if (isLandscape) 3 else 4
        val dialog = PmBottomSheet.createAdaptiveDialog(activity)
        val root = activity.layoutInflater.inflate(R.layout.layout_action_menu_bottom_sheet, null)
        SongInfoHeaderBinder.bind(root, song)
        val container = root.findViewById<LinearLayout>(R.id.actionMenuItemsContainer)
        val groups = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val side = context.dp(12)
            setPaddingRelative(side, context.dp(8), side, 0)
        }
        container.addView(ScrollView(activity).apply {
            isFillViewport = true
            addView(groups)
        })
        val normalColor = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface)
        var action: (() -> Unit)? = null
        sections.forEachIndexed { index, items ->
            if (index > 0) groups.addView(MaterialDivider(activity))
            items.chunked(columns).forEach { cells ->
                val row = LinearLayout(activity)
                cells.forEach { item ->
                    val cell = TextView(activity).apply {
                        gravity = Gravity.CENTER
                        minHeight = context.dp(72)
                        setPaddingRelative(context.dp(2), context.dp(9), context.dp(2), context.dp(9))
                        textSize = 13f
                        setText(item.label)
                        setTextColor(normalColor)
                        compoundDrawablePadding = context.dp(5)
                        val icon = ContextCompat.getDrawable(activity, item.icon)?.mutate()
                        icon?.setBounds(0, 0, context.dp(24), context.dp(24))
                        setCompoundDrawables(null, icon, null, null)
                        if (item.tintIcon) {
                            compoundDrawableTintList = ColorStateList.valueOf(
                                if (item.emphasis) ContextCompat.getColor(activity, R.color.red) else normalColor,
                            )
                        }
                        val surface = TypedValue()
                        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, surface, true)) {
                            setBackgroundResource(surface.resourceId)
                        }
                        if (item.enabled) setOnClickListener {
                            action = item.onClick
                            dialog.dismiss()
                        }
                        isEnabled = item.enabled
                        isFocusable = item.enabled
                        alpha = if (item.enabled) 1f else 0.42f
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
                }
                repeat(columns - cells.size) { row.addView(Space(activity), LinearLayout.LayoutParams(0, 0, 1f)) }
                groups.addView(row)
            }
        }
        dialog.setContentView(root)
        PmBottomSheet.applyAdaptiveNavigationBarInsetPadding(dialog, root)
        dialog.setOnShowListener {
            PmBottomSheet.configureAdaptiveExpanded(dialog)
            root.requestApplyInsets()
        }
        dialog.setOnDismissListener {
            val selected = action
            action = null
            if (!activity.isFinishing && !activity.isDestroyed) selected?.invoke()
        }
        dialog.show()
        return dialog
    }
}
