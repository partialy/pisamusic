package cn.partialy.pm.ui.local.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.local.LocalTrackBadges
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateDelegate
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.utils.LocalLibraryTrack
import coil.dispose
import kotlinx.coroutines.Job

internal data class LocalSongRow(val track: LocalLibraryTrack, val badges: LocalTrackBadges?)

internal class LocalMusicAdapter(
    private val covers: LocalCoverLoader,
    private val onSongClick: (SongInfo) -> Unit,
    private val onMoreClick: (View, LocalLibraryTrack, () -> Boolean) -> Unit,
    private val onSongLongClick: (SongInfo) -> Unit,
) : ListAdapter<LocalSongRow, LocalMusicAdapter.ViewHolder>(Diff), SongListPlaybackStateTarget {
    private val playback = SongListPlaybackStateDelegate(
        indexOfSong = { song -> currentList.indexOfFirst { it.track.song.id == song.id && it.track.song.type == song.type } },
        notifyItemChanged = ::notifyItemChanged,
    )

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSongListBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        val density = parent.resources.displayMetrics.density
        binding.root.updateLayoutParams { height = (LocalCoverLoader.SONG_ROW_HEIGHT_DP * density + 0.5f).toInt() }
        // 本地页面统一去系统水波纹，仅影响本 Adapter 承载的行，不影响其他复用 item_song_list 的页面。
        binding.root.foreground = null
        binding.root.background = null
        binding.btnMore.background = null
        val coverSize = LocalCoverLoader.songCoverSizePx(parent.context)
        (binding.coverImageView.parent as View).updateLayoutParams {
            width = coverSize
            height = coverSize
        }
        binding.songNameTextView.textSize = 15f
        binding.songNameTextView.typeface = android.graphics.Typeface.create(binding.songNameTextView.typeface, 600, false)
        return ViewHolder(binding, coverSize)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(getItem(position))

    override fun onViewRecycled(holder: ViewHolder) = holder.recycle()

    override fun updatePlaybackState(state: SongListPlaybackState) = playback.updatePlaybackState(state)

    inner class ViewHolder(
        private val binding: ItemSongListBinding,
        private val coverSizePx: Int,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val binder = SongListItemBinder(binding)
        private var cover: Job? = null
        private var coverReference: String? = null
        private var rowBaseAlpha = 1f

        init {
            AnchoredPressHelper.attach(binding.root, pressedScale = 0.985f, pressedAlpha = 0.86f) { rowBaseAlpha }
            AnchoredPressHelper.attach(binding.btnMore, pressedScale = 0.90f, pressedAlpha = 0.78f) {
                if (binding.btnMore.isEnabled) 1f else 0.4f
            }
        }

        fun bind(row: LocalSongRow) {
            binder.bind(
                song = row.track.song,
                options = SongListItemOptions(
                    showLove = false,
                    localPresentation = true,
                    localBadges = row.badges,
                    linkedLocalSource = row.track.sourceTag.source,
                    bindCover = false,
                ),
                playbackState = playback.state,
                actions = SongListItemActions(
                    onClick = onSongClick,
                    onMoreAnchorClick = { anchor, _ ->
                        onMoreClick(anchor, row.track) {
                            anchor.isAttachedToWindow &&
                                currentList.getOrNull(bindingAdapterPosition)?.track?.let {
                                    it.recordId == row.track.recordId && it.reference == row.track.reference
                                } == true
                        }
                    },
                    onLongClick = onSongLongClick,
                ),
            )
            rowBaseAlpha = binding.root.alpha
            if (coverReference != row.track.reference) {
                cover?.cancel()
                coverReference = row.track.reference
                cover = covers.bind(binding.coverImageView, row.track.reference, coverSizePx)
            }
        }

        fun recycle() {
            cover?.cancel()
            cover = null
            coverReference = null
            binding.coverImageView.dispose()
        }
    }

    private object Diff : DiffUtil.ItemCallback<LocalSongRow>() {
        override fun areItemsTheSame(oldItem: LocalSongRow, newItem: LocalSongRow) =
            oldItem.track.song.id == newItem.track.song.id

        override fun areContentsTheSame(oldItem: LocalSongRow, newItem: LocalSongRow) = oldItem == newItem
    }
}
