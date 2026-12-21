package cn.partialy.pm.ui.home.adapters

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateDelegate
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget

/**
 * 首页「今日歌曲推荐」与发现页「跨源新歌速递」共用的横向多行歌曲网格 Adapter。
 * 单行复用 `item_song_list.xml`，宽占 90% 屏宽（右侧微露下一列），高为 `@dimen/home_daily_song_row_height`。
 */
open class HorizontalSongGridAdapter<T : Any>(
    diffCallback: DiffUtil.ItemCallback<T>,
    private val toSongInfo: (T) -> SongInfo,
    private val displayTitle: (T) -> CharSequence? = { null },
    private val displayArtist: (T) -> CharSequence? = { null },
    private val isLiked: (SongInfo) -> Boolean,
    private val onItemClick: (T, Int) -> Unit,
    private val onLoveClick: (T, Int) -> Unit,
    private val onMoreClick: (T, Int) -> Unit,
    private val itemOptions: SongListItemOptions = SongListItemOptions(),
    private val skeletonCount: Int = 12,
) : ListAdapter<T, HorizontalSongGridAdapter<T>.Vh>(diffCallback),
    SongListPlaybackStateTarget {

    private var showSkeleton = false
    private var containerWidthPx = 0
    private var fillParentWidth = false
    private val playbackStateDelegate = SongListPlaybackStateDelegate(
        indexOfSong = ::indexOfSong,
        notifyItemChanged = ::notifyItemChanged,
    )

    fun updateContainerWidth(widthPx: Int) {
        if (widthPx <= 0 || containerWidthPx == widthPx) return
        containerWidthPx = widthPx
        notifyDataSetChanged()
    }

    /** 宽屏多列纵向网格模式下铺满列宽（MATCH_PARENT），横向多行条带模式保持卡片宽度计算。 */
    fun setFillParentWidth(enabled: Boolean) {
        if (fillParentWidth == enabled) return
        fillParentWidth = enabled
        notifyDataSetChanged()
    }

    private fun resolveItemWidthPx(view: View): Int {
        if (fillParentWidth) return ViewGroup.LayoutParams.MATCH_PARENT
        val containerW = containerWidthPx.takeIf { it > 0 }
            ?: (view.parent as? View)?.measuredWidth?.takeIf { it > 0 }
            ?: view.measuredWidth.takeIf { it > 0 }
            ?: view.resources.displayMetrics.widthPixels
        return PmAdaptiveMetrics.computeHorizontalCardWidthPx(
            containerWidthPx = containerW,
            isLandscape = PmAdaptiveMetrics.isLandscape(view.context),
            density = view.resources.displayMetrics.density,
            portraitFraction = 0.9f,
            landscapeMaxWidthDp = PmAdaptiveMetrics.HORIZONTAL_SONG_CARD_MAX_WIDTH_DP,
        )
    }

    fun showSkeleton() {
        if (showSkeleton) return
        showSkeleton = true
        notifyDataSetChanged()
    }

    fun hideSkeleton() {
        if (!showSkeleton) return
        showSkeleton = false
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Vh {
        val binding = ItemSongListBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        if (containerWidthPx <= 0 && parent.measuredWidth > 0) {
            containerWidthPx = parent.measuredWidth
        }
        val itemW = resolveItemWidthPx(parent)
        val itemH = parent.resources.getDimensionPixelSize(R.dimen.home_daily_song_row_height)
        binding.root.layoutParams = RecyclerView.LayoutParams(itemW, itemH)
        return Vh(binding)
    }

    override fun onBindViewHolder(holder: Vh, position: Int) {
        val targetW = resolveItemWidthPx(holder.itemView)
        val lp = holder.itemView.layoutParams
        if (lp != null && lp.width != targetW) {
            lp.width = targetW
            holder.itemView.layoutParams = lp
        }
        if (showSkeleton) {
            holder.bindSkeleton()
        } else {
            holder.bind(getItem(position))
        }
    }

    override fun getItemCount(): Int {
        return if (showSkeleton) skeletonCount else super.getItemCount()
    }

    override fun onViewRecycled(holder: Vh) {
        holder.recycle()
        super.onViewRecycled(holder)
    }

    inner class Vh(
        private val binding: ItemSongListBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val itemBinder = SongListItemBinder(binding)
        private var skeletonAnimator: Animator? = null

        private fun stopSkeletonAnim() {
            skeletonAnimator?.cancel()
            skeletonAnimator = null
            binding.coverImageView.alpha = 1f
            binding.songNameTextView.alpha = 1f
            binding.singerTextView.alpha = 1f
        }

        private fun startSkeletonAnim() {
            if (skeletonAnimator != null) return
            val cover = ObjectAnimator.ofFloat(binding.coverImageView, View.ALPHA, 0.35f, 0.85f).apply {
                duration = 850L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
            }
            val song = ObjectAnimator.ofFloat(binding.songNameTextView, View.ALPHA, 0.35f, 0.85f).apply {
                duration = 850L
                startDelay = 80L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
            }
            val artist = ObjectAnimator.ofFloat(binding.singerTextView, View.ALPHA, 0.35f, 0.85f).apply {
                duration = 850L
                startDelay = 140L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
            }
            skeletonAnimator = AnimatorSet().apply {
                playTogether(cover, song, artist)
                start()
            }
        }

        fun bind(item: T) {
            stopSkeletonAnim()
            val song = toSongInfo(item)
            binding.coverImageView.alpha = 1f
            binding.songNameTextView.alpha = 1f
            binding.songNameTextView.background = null
            binding.singerTextView.alpha = 1f
            binding.singerTextView.background = null
            itemBinder.bind(
                song = song,
                displayTitle = displayTitle(item),
                displayArtist = displayArtist(item),
                liked = isLiked(song),
                options = itemOptions,
                playbackState = playbackStateDelegate.state,
                actions = SongListItemActions(
                    onClick = { dispatchAtCurrentPosition(item, onItemClick) },
                    onLoveClick = { dispatchAtCurrentPosition(item, onLoveClick) },
                    onMoreClick = { dispatchAtCurrentPosition(item, onMoreClick) },
                ),
            )
        }

        private fun dispatchAtCurrentPosition(
            item: T,
            action: (T, Int) -> Unit,
        ) {
            val position = bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) action(item, position)
        }

        fun bindSkeleton() {
            startSkeletonAnim()
            binding.root.alpha = 1f
            binding.coverImageView.setImageResource(R.drawable.default_music_cover)
            binding.coverImageView.alpha = 0.25f
            binding.currentSongCoverMask.visibility = View.GONE
            binding.playingSpectrumView.setPlaybackState(selected = false, isPlaying = false)
            binding.songNameTextView.text = ""
            binding.songNameTextView.setBackgroundResource(R.drawable.bg_skeleton_rounded)
            binding.singerTextView.text = ""
            binding.singerTextView.setBackgroundResource(R.drawable.bg_skeleton_rounded)
            binding.songSourceTagTextView.visibility = View.GONE
            binding.btnLove.visibility = if (itemOptions.showLove) View.VISIBLE else View.GONE
            binding.btnMore.visibility = if (itemOptions.showMore) View.VISIBLE else View.GONE
            binding.btnLove.alpha = 0.2f
            binding.btnMore.alpha = 0.2f
            binding.root.setOnClickListener(null)
            binding.btnLove.setOnClickListener(null)
            binding.btnMore.setOnClickListener(null)
        }

        fun recycle() {
            stopSkeletonAnim()
            binding.playingSpectrumView.setPlaybackState(selected = false, isPlaying = false)
        }
    }

    fun refreshLoveStates() {
        notifyDataSetChanged()
    }

    override fun updatePlaybackState(state: SongListPlaybackState) {
        playbackStateDelegate.updatePlaybackState(state)
    }

    private fun indexOfSong(song: SongInfo): Int = currentList.indexOfFirst { item ->
        val candidate = toSongInfo(item)
        candidate.type == song.type && candidate.id == song.id
    }

    companion object {
        val SONG_INFO_DIFF = object : DiffUtil.ItemCallback<SongInfo>() {
            override fun areItemsTheSame(a: SongInfo, b: SongInfo): Boolean =
                a.id == b.id && a.type == b.type

            override fun areContentsTheSame(a: SongInfo, b: SongInfo): Boolean = a == b
        }

        fun forSongs(
            isLiked: (SongInfo) -> Boolean,
            onItemClick: (SongInfo, Int) -> Unit,
            onLoveClick: (SongInfo, Int) -> Unit,
            onMoreClick: (SongInfo, Int) -> Unit,
            itemOptions: SongListItemOptions = SongListItemOptions(),
            skeletonCount: Int = 8,
        ): HorizontalSongGridAdapter<SongInfo> = HorizontalSongGridAdapter(
            diffCallback = SONG_INFO_DIFF,
            toSongInfo = { it },
            displayArtist = { it.artist.ifBlank { "未知歌手" } },
            isLiked = isLiked,
            onItemClick = onItemClick,
            onLoveClick = onLoveClick,
            onMoreClick = onMoreClick,
            itemOptions = itemOptions,
            skeletonCount = skeletonCount,
        )
    }
}
