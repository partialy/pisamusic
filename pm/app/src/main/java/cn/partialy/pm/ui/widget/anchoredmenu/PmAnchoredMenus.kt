package cn.partialy.pm.ui.widget.anchoredmenu

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt

data class PmAnchoredMenuItem(
    val title: CharSequence,
    @DrawableRes val iconRes: Int,
    val enabled: Boolean = true,
    val danger: Boolean = false,
    val dimmed: Boolean = false,
    val onClick: () -> Unit,
)

data class PmAnchoredSelectOption<T>(
    val value: T,
    val label: CharSequence? = null,
    val bindLeadingTag: ((TextView) -> Unit)? = null,
    val contentDescription: CharSequence? = null,
    val enabled: Boolean = true,
)

/**
 * 锚点操作菜单（支持右上角向下弹出与底部操作栏向上弹出）：
 * - 默认右边缘对齐锚点右边缘，向下弹出下移 44dp，向上弹出留白 8dp，圆角 12dp，行距 2dp；
 * - 行高 >= 42dp，无默认波纹，按压 0.97 缩放 / 0.85 alpha；
 * - 支持 danger（危险红）与 dimmed（置灰但可点击，例如未登录批量下载引导）；
 * - 菜单动作仅在弹层动画收起并卸载后执行一次。
 */
object PmAnchoredMenu {

    fun show(
        anchor: View,
        items: List<PmAnchoredMenuItem>,
        minWidthDp: Int = 136,
        maxWidthDp: Int = 248,
        topOffsetDp: Int = 44,
        horizontalAlign: PmAnchoredHorizontalAlign = PmAnchoredHorizontalAlign.END,
        verticalPlacement: PmAnchoredVerticalPlacement = PmAnchoredVerticalPlacement.AUTO,
        aboveGapDp: Int = 8,
        onDismiss: (() -> Unit)? = null,
    ): PmAnchoredPopupHandle {
        val pivotX = if (horizontalAlign == PmAnchoredHorizontalAlign.END) 0.90f else 0.10f
        val config = PmAnchoredPopupConfig(
            minWidthDp = minWidthDp,
            maxWidthDp = maxWidthDp,
            topOffsetDp = topOffsetDp,
            horizontalAlign = horizontalAlign,
            verticalPlacement = verticalPlacement,
            aboveGapDp = aboveGapDp,
            pivotXFraction = pivotX,
            pivotYFraction = 0.04f,
            onDismiss = onDismiss,
        )
        return PmAnchoredPopupController.showOrToggle(anchor, config) { controller, container ->
            val context = container.context
            val density = context.resources.displayMetrics.density
            val rowGapPx = (2f * density).roundToInt()
            val rowMinHeightPx = (42f * density).roundToInt()
            val padStartPx = (12f * density).roundToInt()
            val padEndPx = (16f * density).roundToInt()
            val padVPx = (8f * density).roundToInt()
            val iconSizePx = (18f * density).roundToInt()
            val iconTextGapPx = (10f * density).roundToInt()

            val normalColor = MaterialColors.getColor(
                container,
                com.google.android.material.R.attr.colorOnSurface,
                ContextCompat.getColor(context, R.color.colorOnBgNormal),
            )
            val dangerColor = ContextCompat.getColor(context, R.color.pm_dialog_danger)
            val semiBold = createSemiBoldTypeface()

            items.forEachIndexed { index, item ->
                val itemColor = if (item.danger) dangerColor else normalColor
                val baseAlpha = when {
                    !item.enabled -> 0.4f
                    item.dimmed -> 0.45f
                    else -> 1f
                }

                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = rowMinHeightPx
                    setPadding(padStartPx, padVPx, padEndPx, padVPx)
                    isClickable = item.enabled
                    isFocusable = item.enabled
                    isEnabled = item.enabled
                    alpha = baseAlpha
                    background = null
                }

                val iconView = ImageView(context).apply {
                    setImageResource(item.iconRes)
                    setColorFilter(itemColor)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(iconView, LinearLayout.LayoutParams(iconSizePx, iconSizePx))

                val titleView = TextView(context).apply {
                    text = item.title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(itemColor)
                    typeface = semiBold
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                row.addView(
                    titleView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = iconTextGapPx },
                )

                AnchoredPressHelper.attach(row) { baseAlpha }
                row.setOnClickListener {
                    if (!item.enabled || controller.isClosing) return@setOnClickListener
                    controller.requestClose(postDismissAction = item.onClick)
                }

                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = rowGapPx
                }
                container.addView(row, lp)
            }
        }
    }
}

/**
 * 下拉 Select 卡片菜单：
 * - 顶部下移 40dp，原点 (.86, .04) / START 对齐为 (.14, .04)；
 * - 6dp 状态圆点 + 可选前导音源标签 + 当前项强调色浅底与粗体；
 * - 换项轻触感反馈 + 先立即回调刷新再播收起动画。
 */
object PmAnchoredSelect {

    fun <T> show(
        anchor: View,
        options: List<PmAnchoredSelectOption<T>>,
        selectedValue: T,
        arrowView: ImageView? = null,
        minWidthDp: Int = 96,
        maxWidthDp: Int = 220,
        horizontalAlign: PmAnchoredHorizontalAlign = PmAnchoredHorizontalAlign.END,
        topOffsetDp: Int = 40,
        maxHeightDp: Int = 340,
        onSelected: (T) -> Unit,
    ): PmAnchoredPopupHandle {
        val pivotX = if (horizontalAlign == PmAnchoredHorizontalAlign.END) 0.86f else 0.14f
        val config = PmAnchoredPopupConfig(
            minWidthDp = minWidthDp,
            maxWidthDp = maxWidthDp,
            topOffsetDp = topOffsetDp,
            maxHeightDp = maxHeightDp,
            horizontalAlign = horizontalAlign,
            pivotXFraction = pivotX,
            pivotYFraction = 0.04f,
        )
        return PmAnchoredPopupController.showOrToggle(anchor, config, arrowView) { controller, container ->
            val context = container.context
            val density = context.resources.displayMetrics.density
            val rowGapPx = (2f * density).roundToInt()
            val rowMinHeightPx = (42f * density).roundToInt()
            val padStartPx = (10f * density).roundToInt()
            val padEndPx = (14f * density).roundToInt()
            val padVPx = (8f * density).roundToInt()
            val rowCornerPx = 8f * density
            val dotSizePx = (6f * density).roundToInt()
            val dotGapPx = (8f * density).roundToInt()
            val tagSizePx = (16f * density).roundToInt()
            val tagGapPx = (8f * density).roundToInt()

            val primaryColor = MaterialColors.getColor(
                container,
                androidx.appcompat.R.attr.colorPrimary,
                ContextCompat.getColor(context, R.color.primary),
            )
            val normalTextColor = MaterialColors.getColor(
                container,
                com.google.android.material.R.attr.colorOnSurface,
                ContextCompat.getColor(context, R.color.colorOnBgNormal),
            )
            val selectedBgColor = ContextCompat.getColor(context, R.color.pm_anchored_menu_selected_bg)
            val inactiveDotColor = ContextCompat.getColor(context, R.color.pm_anchored_menu_dot_inactive)
            val boldTypeface = createSemiBoldTypeface()

            options.forEachIndexed { index, option ->
                val isSelected = option.value == selectedValue

                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = rowMinHeightPx
                    setPadding(padStartPx, padVPx, padEndPx, padVPx)
                    isClickable = option.enabled
                    isFocusable = option.enabled
                    isEnabled = option.enabled
                    alpha = if (option.enabled) 1f else 0.4f
                    option.contentDescription?.let { contentDescription = it }
                    background = if (isSelected) {
                        GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = rowCornerPx
                            setColor(selectedBgColor)
                        }
                    } else {
                        null
                    }
                }

                // 6dp 状态圆点
                val dotView = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isSelected) primaryColor else inactiveDotColor)
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(dotView, LinearLayout.LayoutParams(dotSizePx, dotSizePx))

                // 可选前导音源标签（如 K / Y / W / WN）：先挂载 LayoutParams 再 bind，保证 updateSize() 可读写宽高
                val tagBinder = option.bindLeadingTag
                if (tagBinder != null) {
                    val tagView = TextView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(tagSizePx, tagSizePx).apply {
                            marginStart = dotGapPx
                        }
                    }
                    row.addView(tagView)
                    tagBinder(tagView)
                }

                if (!option.label.isNullOrEmpty()) {
                    val labelView = TextView(context).apply {
                        text = option.label
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTextColor(if (isSelected) primaryColor else normalTextColor)
                        typeface = if (isSelected) boldTypeface else Typeface.DEFAULT
                        includeFontPadding = false
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    row.addView(
                        labelView,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            marginStart = if (tagBinder != null) tagGapPx else dotGapPx
                        },
                    )
                }

                AnchoredPressHelper.attach(row) { if (option.enabled) 1f else 0.4f }
                row.setOnClickListener {
                    if (!option.enabled || controller.isClosing) return@setOnClickListener
                    if (option.value != selectedValue) {
                        row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSelected(option.value)
                    }
                    controller.requestClose()
                }

                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = rowGapPx
                }
                container.addView(row, lp)
            }
        }
    }
}

private fun createSemiBoldTypeface(): Typeface =
    Typeface.create(Typeface.DEFAULT, 600, false)
