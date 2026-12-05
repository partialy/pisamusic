package cn.partialy.pm.ui.local.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLocalMusicGroupBinding
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.viewModels.LocalMusicGroup
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import kotlinx.coroutines.Job

internal data class LocalGroupRow(
    val group: LocalMusicGroup,
    val displayTitle: String,
    val folder: Boolean,
    val refreshing: Boolean,
)

internal class LocalMusicGroupAdapter(
    private val covers: LocalCoverLoader,
    private val onOpen: (LocalMusicGroup) -> Unit,
    private val onMenu: (View, LocalMusicGroup) -> Unit,
) : ListAdapter<LocalGroupRow, LocalMusicGroupAdapter.Holder>(Diff) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemLocalMusicGroupBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    override fun onViewRecycled(holder: Holder) = holder.recycle()

    inner class Holder(private val binding: ItemLocalMusicGroupBinding) : RecyclerView.ViewHolder(binding.root) {
        private var cover: Job? = null

        init {
            AnchoredPressHelper.attach(binding.root, pressedScale = 0.985f, pressedAlpha = 0.86f)
            AnchoredPressHelper.attach(binding.groupMore, pressedScale = 0.90f, pressedAlpha = 0.78f) {
                if (binding.groupMore.isEnabled) 1f else 0.4f
            }
        }

        fun bind(row: LocalGroupRow) = with(binding) {
            val group = row.group
            groupTitle.text = row.displayTitle
            groupSubtitle.text = group.subtitle
            groupSubtitle.isVisible = !group.subtitle.isNullOrBlank()
            groupTrackCount.text = if (row.refreshing) root.context.getString(R.string.local_music_folder_refreshing)
                else root.context.getString(R.string.local_music_group_count, group.tracks.size)
            groupMore.isVisible = row.folder && group.folders.isNotEmpty()
            groupMore.isEnabled = !row.refreshing
            groupMore.alpha = if (groupMore.isEnabled) 1f else 0.4f
            groupMore.setOnClickListener { onMenu(it, group) }
            root.setOnClickListener { onOpen(group) }
            cover?.cancel()
            cover = null
            if (row.folder) {
                groupImage.setBackgroundResource(R.drawable.bg_pm_local_music_gradient_pill)
                groupImage.scaleType = android.widget.ImageView.ScaleType.CENTER
                groupImage.setImageResource(R.drawable.ic_local_music_folder)
            } else {
                groupImage.background = null
                groupImage.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                cover = covers.bind(groupImage, group.tracks.first().reference)
            }
        }

        fun recycle() {
            cover?.cancel()
            cover = null
        }
    }

    private object Diff : DiffUtil.ItemCallback<LocalGroupRow>() {
        override fun areItemsTheSame(oldItem: LocalGroupRow, newItem: LocalGroupRow) = oldItem.group.key == newItem.group.key
        override fun areContentsTheSame(oldItem: LocalGroupRow, newItem: LocalGroupRow) = oldItem == newItem
    }
}
