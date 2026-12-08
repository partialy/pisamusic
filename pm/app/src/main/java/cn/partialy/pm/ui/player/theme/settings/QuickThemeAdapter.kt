package cn.partialy.pm.ui.player.theme.settings

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPlayerThemeQuickBinding
import kotlin.math.roundToInt

internal class QuickThemeAdapter(
    private val onSelect: (QuickThemeItem) -> Unit,
) : ListAdapter<QuickThemeItem, QuickThemeAdapter.Holder>(DIFF) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemPlayerThemeQuickBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))
    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) holder.bind(getItem(position)) else holder.bindSelection(getItem(position))
    }
    override fun onViewRecycled(holder: Holder) {
        holder.clear()
        super.onViewRecycled(holder)
    }

    inner class Holder(private val binding: ItemPlayerThemeQuickBinding) : RecyclerView.ViewHolder(binding.root) {
        private val context = binding.root.context
        private val density = context.resources.displayMetrics.density

        init {
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onSelect(getItem(pos))
            }
            // 横屏/矮屏缩小整张预览，保留标题及更多入口。
            val screenDp = context.resources.configuration.screenHeightDp
            val frameHeightDp = if (screenDp > 0) (screenDp * 0.85f - 138f).coerceIn(96f, 198f) else 198f
            val frameWidthDp = ((frameHeightDp - 6f) / 2f + 6f).coerceAtMost(102f)
            binding.root.layoutParams = binding.root.layoutParams.apply { width = (frameWidthDp * density).roundToInt() }
            binding.quickFrame.layoutParams = binding.quickFrame.layoutParams.apply {
                width = (frameWidthDp * density).roundToInt()
                height = (frameHeightDp * density).roundToInt()
            }
            binding.quickPoster.clipToOutline = true
            binding.quickPoster.background = ThemeSettingsUiKit.roundedDrawable(0xFF0D1322.toInt(), 8f, density)
        }

        fun bind(item: QuickThemeItem) {
            val style = item.classicStyle
            val candidates = if (style != null) ThemeThumbnailResolver.classic(context, style)
                else ThemeThumbnailResolver.candidates(context, item.definition)
            val fallback = if (style != null) ClassicThumbDrawable(style) else ThemePosterDrawable(item.previewConfig)
            ThemeThumbnailBinder.bind(binding.quickPoster, candidates, fallback)
            binding.quickTitle.text = item.title
            bindSelection(item)
        }

        fun bindSelection(item: QuickThemeItem) {
            val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
            binding.quickFrame.background = ThemeSettingsUiKit.roundedDrawable(
                Color.TRANSPARENT, 11f, density,
                if (item.selected) accent else Color.TRANSPARENT, 2f,
            )
            binding.quickTitle.setTextColor(if (item.selected) accent
                else ContextCompat.getColor(context, R.color.player_theme_text_primary))
            binding.root.isSelected = item.selected
        }

        fun clear() = ThemeThumbnailBinder.clear(binding.quickPoster)
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<QuickThemeItem>() {
            override fun areItemsTheSame(oldItem: QuickThemeItem, newItem: QuickThemeItem) =
                oldItem.stableId == newItem.stableId
            override fun areContentsTheSame(oldItem: QuickThemeItem, newItem: QuickThemeItem) = oldItem == newItem
            override fun getChangePayload(oldItem: QuickThemeItem, newItem: QuickThemeItem): Any? =
                if (oldItem.copy(selected = newItem.selected) == newItem) Unit else null
        }
    }
}
