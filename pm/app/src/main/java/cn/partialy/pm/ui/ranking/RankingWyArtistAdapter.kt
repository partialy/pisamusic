package cn.partialy.pm.ui.ranking

import android.animation.ValueAnimator
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import java.lang.ref.WeakReference
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemRankingArtistSheetRowBinding
import cn.partialy.pm.databinding.ItemRankingWyArtistHeroBinding
import cn.partialy.pm.model.ranking.RankingArtistItem
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowBannerView
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowConfig
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowIndicatorStyle
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowItem
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowShape
import coil.load

/**
 * 网易云音乐歌手榜顶部 Hero 状态。
 */
data class RankingWyArtistHeroState(
    val metaText: String = "",
    val topPaddingPx: Int = 0,
    val bannerItems: List<PmCoverFlowItem> = emptyList(),
    val bannerArtists: List<RankingArtistItem> = emptyList(),
    val bannerResetToken: Int = 0,
)

/**
 * 网易云音乐歌手榜独立页适配器：Hero（0，全宽 CoverFlow）+ 歌手列表行。
 */
class RankingWyArtistAdapter(
    private val onBannerArtistClick: (RankingArtistItem) -> Unit,
    private val onArtistClick: (RankingArtistItem) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var heroState = RankingWyArtistHeroState()
    private var artists: List<RankingArtistItem> = emptyList()
    private var highlightedArtistId: String? = null
    private var highlightToken: Int = 0
    private var heroBannerRef: WeakReference<PmCoverFlowBannerView>? = null
    private var heroAutoScrollAllowed: Boolean = true

    val currentArtists: List<RankingArtistItem>
        get() = artists

    fun setHeroBannerAutoScrollAllowed(allowed: Boolean) {
        if (heroAutoScrollAllowed == allowed) return
        heroAutoScrollAllowed = allowed
        heroBannerRef?.get()?.let { banner ->
            if (allowed) banner.resumeAutoScroll() else banner.pauseAutoScroll()
        }
    }

    fun releaseHeroBanner() {
        heroBannerRef?.get()?.release()
        heroBannerRef = null
    }

    fun updateHero(next: RankingWyArtistHeroState) {
        if (heroState == next) return
        heroState = next
        notifyItemChanged(0, PAYLOAD_HERO_UPDATE)
    }

    /**
     * 仅更新歌手列表区间，避免重绑 position 0 的 CoverFlow 造成滚动进度重置或闪烁。
     */
    fun submitArtists(nextArtists: List<RankingArtistItem>) {
        if (artists == nextArtists) return
        val oldCount = artists.size
        artists = nextArtists
        val newCount = artists.size

        val commonCount = minOf(oldCount, newCount)
        if (commonCount > 0) {
            notifyItemRangeChanged(1, commonCount)
        }
        when {
            newCount > oldCount -> notifyItemRangeInserted(1 + oldCount, newCount - oldCount)
            newCount < oldCount -> notifyItemRangeRemoved(1 + newCount, oldCount - newCount)
        }
    }

    fun pulseHighlightArtist(artist: RankingArtistItem) {
        highlightedArtistId = artist.id
        highlightToken += 1
        val idx = artists.indexOfFirst { it.id == artist.id }
        if (idx >= 0) {
            notifyItemChanged(idx + 1, PAYLOAD_HIGHLIGHT)
        }
    }

    override fun getItemCount(): Int = 1 + artists.size

    override fun getItemViewType(position: Int): Int = if (position == 0) TYPE_HERO else TYPE_ARTIST

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HERO -> HeroVH(ItemRankingWyArtistHeroBinding.inflate(inflater, parent, false))
            else -> ArtistVH(ItemRankingArtistSheetRowBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is HeroVH -> holder.bind(heroState)
            is ArtistVH -> holder.bind(artists[position - 1])
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
            return
        }
        when (holder) {
            is HeroVH -> holder.bind(heroState)
            is ArtistVH -> {
                val artist = artists[position - 1]
                if (payloads.contains(PAYLOAD_HIGHLIGHT) && artist.id == highlightedArtistId) {
                    holder.triggerHighlightPulse()
                } else {
                    holder.bind(artist)
                }
            }
        }
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder is HeroVH) {
            holder.syncAutoScroll(heroAutoScrollAllowed)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        when (holder) {
            is HeroVH -> holder.onRecycled()
            is ArtistVH -> holder.clearHighlight()
        }
        super.onViewRecycled(holder)
    }

    private inner class HeroVH(
        private val binding: ItemRankingWyArtistHeroBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var lastBoundItems: List<PmCoverFlowItem>? = null
        private var lastResetToken: Int = -1
        private var lastHadRealArtists: Boolean = false
        private var currentBannerArtists: List<RankingArtistItem> = emptyList()

        init {
            heroBannerRef = WeakReference(binding.artistHeroCoverFlow)
            binding.artistHeroCoverFlow.setConfig(
                PmCoverFlowConfig(
                    shape = PmCoverFlowShape.SQUARE,
                    cornerRadiusDp = 18f,
                    isCd = false,
                    loopEnabled = true,
                    autoScrollEnabled = true,
                    autoScrollIntervalMs = 3_000L,
                    reflectionEnabled = true,
                    showIndicator = true,
                    indicatorStyle = PmCoverFlowIndicatorStyle.DOTS,
                    showAmbientGlow = false,
                ),
            )
            binding.artistHeroCoverFlow.onActiveIndexChanged = { index, _, _ ->
                updateActiveArtistCaption(index)
            }
            binding.artistHeroCoverFlow.onItemClick = { index, _ ->
                currentBannerArtists.getOrNull(index)?.let(onBannerArtistClick)
            }
            binding.artistHeroActiveContainer.setOnClickListener {
                currentBannerArtists.getOrNull(binding.artistHeroCoverFlow.getCurrentIndex())
                    ?.let(onBannerArtistClick)
            }
        }

        fun bind(state: RankingWyArtistHeroState) = with(binding) {
            root.updatePadding(top = state.topPaddingPx)
            artistHeroMeta.text = state.metaText
            artistHeroMeta.isVisible = state.metaText.isNotBlank()

            currentBannerArtists = state.bannerArtists
            val itemsChanged = state.bannerItems != lastBoundItems
            val tokenChanged = state.bannerResetToken != lastResetToken
            if (itemsChanged || tokenChanged) {
                val shouldReset = tokenChanged || (!lastHadRealArtists && state.bannerArtists.isNotEmpty())
                lastBoundItems = state.bannerItems
                lastResetToken = state.bannerResetToken
                lastHadRealArtists = state.bannerArtists.isNotEmpty()
                artistHeroCoverFlow.setItems(state.bannerItems, resetPosition = shouldReset)
            }
            updateActiveArtistCaption(artistHeroCoverFlow.getCurrentIndex())
            syncAutoScroll(heroAutoScrollAllowed)
        }

        fun syncAutoScroll(allowed: Boolean) {
            if (allowed) binding.artistHeroCoverFlow.resumeAutoScroll()
            else binding.artistHeroCoverFlow.pauseAutoScroll()
        }

        private fun updateActiveArtistCaption(index: Int) = with(binding) {
            val artist = currentBannerArtists.getOrNull(index)
            if (artist == null) {
                artistHeroActiveContainer.isVisible = false
                return@with
            }
            artistHeroActiveContainer.isVisible = true
            artistHeroActiveName.text = artist.name
            val subText = buildList {
                add("NO.${artist.rank}")
                artist.scoreText.takeIf { it.isNotBlank() }?.let(::add)
            }.joinToString(" · ")
            artistHeroActiveSub.text = subText
            artistHeroActiveSub.isVisible = subText.isNotBlank()
        }

        fun onRecycled() {
            binding.artistHeroCoverFlow.pauseAutoScroll()
        }
    }

    private inner class ArtistVH(
        private val binding: ItemRankingArtistSheetRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var highlightAnimator: ValueAnimator? = null
        private var appliedHighlightToken: Int = 0

        fun bind(artist: RankingArtistItem) = with(binding) {
            clearHighlight()
            RankingHubAdapter.bindRankBadge(artistRankText, artist.rank)
            artistNameText.text = artist.name
            artistScoreText.text = artist.scoreText
            artistScoreText.isVisible = artist.scoreText.isNotBlank()
            artistAvatar.load(artist.picUrl) {
                crossfade(true)
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
                fallback(R.drawable.default_music_cover)
            }
            root.setOnClickListener { onArtistClick(artist) }

            if (artist.id == highlightedArtistId && appliedHighlightToken != highlightToken) {
                appliedHighlightToken = highlightToken
                triggerHighlightPulse()
            }
        }

        fun triggerHighlightPulse() {
            highlightAnimator?.cancel()
            appliedHighlightToken = highlightToken
            val brandColor = ContextCompat.getColor(binding.root.context, R.color.mine_refreshed_brand)
            val peakColor = ColorUtils.setAlphaComponent(brandColor, 44)
            highlightAnimator = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
                duration = 900L
                addUpdateListener { anim ->
                    val frac = anim.animatedValue as Float
                    binding.root.setBackgroundColor(ColorUtils.blendARGB(Color.TRANSPARENT, peakColor, frac))
                }
                start()
            }
            highlightedArtistId = null
        }

        fun clearHighlight() {
            highlightAnimator?.cancel()
            highlightAnimator = null
            binding.root.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    companion object {
        private const val TYPE_HERO = 0
        private const val TYPE_ARTIST = 1
        private const val PAYLOAD_HERO_UPDATE = "payload_hero_update"
        private const val PAYLOAD_HIGHLIGHT = "payload_highlight"
        const val MAX_BANNER_ARTISTS = 100
    }
}
