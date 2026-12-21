package cn.partialy.pm.ui.player.apple

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.comment.dp
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmSideSheetDialog
import cn.partialy.pm.ui.dialog.SongInfoHeaderBinder
import cn.partialy.pm.ui.player.PlayerActionGrid
import cn.partialy.pm.ui.player.PlayerPressScale
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 类 Apple Music 播放页半透明暗色卡片四宫格菜单：
 * - 与流光封面底盘统一暗色毛玻璃质感；
 * - 固定四列紧凑宫格布局，收纳全部外露隐藏功能。
 */
internal object PlayerAppleActionSheet {

    fun show(
        activity: FragmentActivity,
        song: SongInfo,
        sections: List<List<PlayerActionGrid.Item>>,
        onDismissed: (() -> Unit)? = null,
    ): Dialog {
        val dialog = PmBottomSheet.createAdaptiveDialog(
            activity,
            transparentSideSheetSurface = true,
        )
        val isSideSheet = dialog is PmSideSheetDialog
        val outer = FrameLayout(activity).apply {
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(12))
            setBackgroundColor(Color.TRANSPARENT)
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_apple_action_sheet_card)
            setPadding(0, context.dp(10), 0, context.dp(14))
        }

        val handle = View(activity).apply {
            setBackgroundResource(R.drawable.bg_apple_grabber)
            visibility = if (isSideSheet) View.GONE else View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(context.dp(38), context.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = context.dp(12)
            }
        }
        card.addView(handle)

        val headerView = activity.layoutInflater.inflate(R.layout.include_song_info_header, card, false).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = context.dp(16)
                marginEnd = context.dp(16)
                bottomMargin = context.dp(12)
            }
        }
        SongInfoHeaderBinder.bind(headerView, song)
        tintHeaderForDarkCard(headerView)
        card.addView(headerView)

        card.addView(createDarkDivider(activity))

        val groups = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(context.dp(10), context.dp(10), context.dp(10), 0)
        }
        val columns = 4
        val iconColor = Color.WHITE
        val labelColor = Color.parseColor("#E6FFFFFF")
        var pendingAction: (() -> Unit)? = null

        sections.forEachIndexed { sectionIndex, items ->
            if (sectionIndex > 0) {
                groups.addView(createDarkDivider(activity, verticalMarginDp = 8))
            }
            items.chunked(columns).forEach { cells ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = context.dp(8)
                    }
                }
                cells.forEach { item ->
                    val cell = TextView(activity).apply {
                        gravity = Gravity.CENTER
                        minHeight = context.dp(72)
                        setPaddingRelative(context.dp(4), context.dp(10), context.dp(4), context.dp(10))
                        textSize = 12f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setText(item.label)
                        setTextColor(labelColor)
                        compoundDrawablePadding = context.dp(6)
                        val icon = ContextCompat.getDrawable(activity, item.icon)?.mutate()
                        icon?.setBounds(0, 0, context.dp(22), context.dp(22))
                        setCompoundDrawables(null, icon, null, null)
                        if (item.tintIcon) {
                            compoundDrawableTintList = ColorStateList.valueOf(
                                if (item.emphasis) Color.parseColor("#FF5C6C") else iconColor,
                            )
                        }
                        setBackgroundResource(R.drawable.bg_apple_action_cell)
                        if (item.enabled) {
                            PlayerPressScale.attach(this, pressedScale = 0.92f)
                            setOnClickListener {
                                pendingAction = item.onClick
                                dialog.dismiss()
                            }
                        }
                        isEnabled = item.enabled
                        isFocusable = item.enabled
                        alpha = if (item.enabled) 1f else 0.36f
                    }
                    val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = activity.dp(4)
                        marginEnd = activity.dp(4)
                    }
                    row.addView(cell, lp)
                }
                repeat(columns - cells.size) {
                    val lp = LinearLayout.LayoutParams(0, 0, 1f).apply {
                        marginStart = activity.dp(4)
                        marginEnd = activity.dp(4)
                    }
                    row.addView(Space(activity), lp)
                }
                groups.addView(row)
            }
        }

        val scrollView = ScrollView(activity).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = false
            addView(groups)
        }
        card.addView(
            scrollView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        outer.addView(
            card,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                if (isSideSheet) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY,
            ),
        )

        dialog.setContentView(outer)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnShowListener {
            PmBottomSheet.configureAdaptiveExpanded(dialog, maxHeightFraction = 0.82f)
            if (dialog is BottomSheetDialog) {
                dialog.window?.setDimAmount(0.56f)
                dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                    ?.setBackgroundColor(Color.TRANSPARENT)
                ViewCompat.setOnApplyWindowInsetsListener(outer) { v, insets ->
                    val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                    v.updatePadding(bottom = v.context.dp(12) + bars.bottom)
                    insets
                }
                outer.requestApplyInsets()
            }
        }
        dialog.setOnDismissListener {
            val selected = pendingAction
            pendingAction = null
            onDismissed?.invoke()
            if (!activity.isFinishing && !activity.isDestroyed) {
                selected?.invoke()
            }
        }
        dialog.show()
        return dialog
    }

    private fun tintHeaderForDarkCard(header: View) {
        header.findViewById<TextView>(R.id.songInfoTitleView)?.setTextColor(Color.WHITE)
        header.findViewById<TextView>(R.id.songInfoArtistView)?.setTextColor(Color.parseColor("#B3FFFFFF"))
    }

    private fun createDarkDivider(activity: FragmentActivity, verticalMarginDp: Int = 0): View =
        View(activity).apply {
            setBackgroundColor(Color.parseColor("#1FFFFFFF"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1,
            ).apply {
                marginStart = activity.dp(14)
                marginEnd = activity.dp(14)
                if (verticalMarginDp > 0) {
                    topMargin = activity.dp(verticalMarginDp)
                    bottomMargin = activity.dp(verticalMarginDp)
                }
            }
        }
}
