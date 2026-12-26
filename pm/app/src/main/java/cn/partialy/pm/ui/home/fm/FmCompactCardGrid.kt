package cn.partialy.pm.ui.home.fm

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Space

/** FM 场景和每日风格共享的等宽卡片断点。 */
internal fun fmCompactCardColumns(widthDp: Float): Int = when {
    widthDp >= 720 -> 5
    widthDp >= 520 -> 4
    else -> 3
}

/** 末行不足时保留相同列宽，避免剩余卡片被拉宽。 */
internal fun LinearLayout.replaceFmCompactCards(
    count: Int,
    columns: Int,
    cardHeight: Int,
    gap: Int,
    createCard: (index: Int, parent: LinearLayout) -> View,
) {
    removeAllViews()
    for (rowStart in 0 until count step columns) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (rowStart > 0) topMargin = gap
            }
        }
        for (column in 0 until columns) {
            val index = rowStart + column
            val child = if (index < count) createCard(index, row) else Space(context)
            row.addView(child, LinearLayout.LayoutParams(0, cardHeight, 1f).apply {
                if (column > 0) marginStart = gap
            })
        }
        addView(row)
    }
}
