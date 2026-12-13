package cn.partialy.pm.ui.credentialcontribution

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentTagStyle
import kotlin.math.roundToInt

/** 萤火授权与明细统一使用完整音源短码、现有音源标签的昼夜语义色。 */
internal object FireflySourceSegments {
    val sourceIds = listOf("kg", "kg-lite", "wy", "qq")
    val sheetStyle = PmSegmentStyle(
        heightDp = 44f, insetDp = 3f, spacingDp = 3f, labelPaddingDp = 8f,
        textSizeSp = 14f, equalWidth = true,
    )
    val filterStyle = sheetStyle.copy(heightDp = 32f, insetDp = 2f, textSizeSp = 12f)

    private fun palette(source: String) = when (source) {
        "kg-lite" -> PmSegmentTagStyle(R.color.song_tag_kgl_text, R.color.song_tag_kgl_fill, R.color.song_tag_kgl_border)
        "kg" -> PmSegmentTagStyle(R.color.song_tag_kg_text, R.color.song_tag_kg_fill, R.color.song_tag_kg_border)
        "wy" -> PmSegmentTagStyle(R.color.song_tag_wy_text, R.color.song_tag_wy_fill, R.color.song_tag_wy_border)
        "qq" -> PmSegmentTagStyle(R.color.song_tag_qq_text, R.color.song_tag_qq_fill, R.color.song_tag_qq_border)
        else -> null
    }

    private fun label(source: String) = when (source) {
        "kg-lite" -> "KL"
        "kg" -> "KG"
        "wy" -> "WY"
        "qq" -> "QQ"
        else -> "其他"
    }

    fun items(enabled: (String) -> Boolean = { true }) = sourceIds.map { source ->
        PmSegmentItem(source, label(source), enabled(source), palette(source))
    }

    fun tag(context: Context, source: String) = TextView(context).apply {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).roundToInt()
        text = label(source)
        textSize = 12f
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(dp(6), dp(3), dp(6), dp(3))
        minimumWidth = dp(32)
        val colors = palette(source)
        if (colors != null) {
            setTextColor(ContextCompat.getColor(context, colors.textColorRes))
            background = colors.background(context)
        } else {
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        }
        layoutParams = ViewGroup.LayoutParams(-2, -2)
    }
}
