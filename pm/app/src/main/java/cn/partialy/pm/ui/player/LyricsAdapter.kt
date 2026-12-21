package cn.partialy.pm.ui.player

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.lyric.LyricLine
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.utils.LyricDisplayPrefs

typealias LyricRow = LyricLine

class LyricsAdapter : ListAdapter<LyricRow, LyricsAdapter.VH>(Diff()) {

    private var currentIndex: Int = -1
    private var displayStyle: LyricDisplayStyle = LyricDisplayStyle.DEFAULT
    private var secondaryMode: SecondaryLyricMode = SecondaryLyricMode.TRANSLATION
    private var effectiveSecondaryMode: SecondaryLyricMode = SecondaryLyricMode.OFF

    fun applyStyleFromPrefs(
        context: Context,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ) {
        displayStyle = LyricDisplayPrefs.readStyle(context, scope)
        secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(context, scope)
        recomputeEffectiveSecondaryMode()
        notifyDataSetChanged()
    }

    fun setDisplayStyle(style: LyricDisplayStyle) {
        displayStyle = style
        notifyDataSetChanged()
    }

    fun setSecondaryMode(mode: SecondaryLyricMode) {
        if (secondaryMode == mode) return
        secondaryMode = mode
        recomputeEffectiveSecondaryMode()
        notifyDataSetChanged()
    }

    override fun submitList(list: List<LyricRow>?, commitCallback: Runnable?) {
        super.submitList(list) {
            recomputeEffectiveSecondaryMode()
            commitCallback?.run()
        }
    }

    override fun submitList(list: List<LyricRow>?) {
        super.submitList(list)
        recomputeEffectiveSecondaryMode()
    }

    private fun recomputeEffectiveSecondaryMode() {
        effectiveSecondaryMode = LyricParser.resolveEffectiveSecondaryMode(currentList, secondaryMode)
    }

    fun setCurrentIndex(index: Int) {
        if (index == currentIndex) return
        val old = currentIndex
        currentIndex = index
        if (old >= 0) notifyItemChanged(old, PAYLOAD_HIGHLIGHT)
        if (currentIndex >= 0) notifyItemChanged(currentIndex, PAYLOAD_HIGHLIGHT)
    }

    fun adjustTextSize(deltaSp: Float, context: Context) {
        LyricDisplayPrefs.addTextSizeSp(context, deltaSp)
        applyStyleFromPrefs(context)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_lyric_line, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(getItem(position), position == currentIndex, displayStyle, effectiveSecondaryMode)
    }

    override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_HIGHLIGHT)) {
            holder.applyHighlight(position == currentIndex, displayStyle)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    class VH(root: View) : RecyclerView.ViewHolder(root) {
        private val tv: TextView = root.findViewById(R.id.lyricLineText)
        private val subTv: TextView = root.findViewById(R.id.lyricLineSecondaryText)

        fun bind(
            row: LyricRow,
            highlighted: Boolean,
            style: LyricDisplayStyle,
            effectiveSecondaryMode: SecondaryLyricMode,
        ) {
            tv.text = row.lineText
            val subText = row.secondaryText(effectiveSecondaryMode)
            if (subText.isNullOrBlank()) {
                subTv.visibility = View.GONE
            } else {
                subTv.text = subText
                subTv.visibility = View.VISIBLE
            }
            applyHighlight(highlighted, style)
        }

        fun applyHighlight(highlighted: Boolean, style: LyricDisplayStyle) {
            val mainSizeSp = when {
                highlighted && style.currentLineEnlarged -> style.textSizeSp + style.currentLineEnlargedDxSp
                else -> style.textSizeSp
            }
            val subSizeSp = (mainSizeSp - 1f).coerceAtLeast(11f)
            tv.textSize = mainSizeSp
            subTv.textSize = subSizeSp
            when (style.alignment) {
                LyricAlignment.START -> {
                    tv.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    tv.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    subTv.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    subTv.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }
                LyricAlignment.CENTER -> {
                    tv.textAlignment = View.TEXT_ALIGNMENT_CENTER
                    tv.gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                    subTv.textAlignment = View.TEXT_ALIGNMENT_CENTER
                    subTv.gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                }
                LyricAlignment.END -> {
                    tv.textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                    tv.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    subTv.textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                    subTv.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                }
            }
            val wantBold = style.allLinesBold || (highlighted && style.currentLineBold)
            val activeFont = LyricFontManager.getInstance(itemView.context).currentActiveTypeface()
            activeFont.applyToTextView(tv, wantBold)
            activeFont.applyToTextView(subTv, wantBold)
            val color = if (highlighted) style.currentColorArgb else style.resolvedNormalColor()
            tv.setTextColor(color)
            subTv.setTextColor(color)
        }
    }

    private class Diff : DiffUtil.ItemCallback<LyricRow>() {
        override fun areItemsTheSame(oldItem: LyricRow, newItem: LyricRow): Boolean =
            oldItem.startTime == newItem.startTime && oldItem.lineText == newItem.lineText

        override fun areContentsTheSame(oldItem: LyricRow, newItem: LyricRow): Boolean = oldItem == newItem
    }

    private companion object {
        private val PAYLOAD_HIGHLIGHT = Any()
    }
}
