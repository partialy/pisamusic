package cn.partialy.pm.ui.artist

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemArtistAlbumBinding
import cn.partialy.pm.databinding.ItemArtistSongsHeaderBinding
import cn.partialy.pm.databinding.ItemPlaylistDetailStatusBinding
import cn.partialy.pm.databinding.ItemSearchArtistBinding
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.*
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateDelegate
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import coil.load
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import java.util.Locale

internal fun formatArtistCount(value: Long): String =
    if (value >= 10000) String.format(Locale.CHINA, "%.1f万", value / 10000.0).replace(".0万", "万") else value.toString()

internal fun ArtistStats.label(): String = listOfNotNull(
    fanCount?.takeIf { it > 0 }?.let { "${formatArtistCount(it)} 粉丝" },
    songCount?.takeIf { it > 0 }?.let { "${formatArtistCount(it)} 首" },
    albumCount?.takeIf { it > 0 }?.let { "${formatArtistCount(it)} 专辑" },
).joinToString(" · ")

internal fun ArtistRole.displayLabel(): String = when (this) {
    ArtistRole.SING -> "演唱歌曲"
    ArtistRole.COMPOSER -> "作曲作品"
    ArtistRole.LYRICIST -> "作词作品"
    ArtistRole.ARRANGER -> "编曲作品"
    ArtistRole.PRODUCER -> "制作作品"
    ArtistRole.MUSICIAN -> "音乐人作品"
}

internal fun bindArtistRow(
    binding: ItemSearchArtistBinding,
    item: ArtistSummary,
    click: (ArtistRef) -> Unit,
    remove: ((ArtistRef) -> Unit)? = null,
) {
    binding.artistRowName.text = item.ref.name
    val statsText = item.stats.label().ifBlank { item.aliases.joinToString(" / ") }
    binding.artistRowStats.text = statsText
    binding.artistRowStats.isVisible = statsText.isNotBlank()
    SongSourceTagBinder.bind(binding.artistRowSource, item.ref.key.source)
    binding.artistRowAvatar.load(item.ref.avatarUrl?.replace("{size}", "240")) {
        placeholder(R.drawable.default_music_cover)
        error(R.drawable.default_music_cover)
    }
    binding.root.setOnClickListener { click(item.ref) }
    binding.artistRowAction.setImageResource(if (remove == null) R.drawable.ic_chevron_right_24 else R.drawable.ic_close_24dp)
    binding.artistRowAction.contentDescription = if (remove == null) "查看歌手" else "取消收藏"
    binding.artistRowAction.setOnClickListener { if (remove == null) click(item.ref) else remove(item.ref) }
}

internal class ArtistRowAdapter(
    private val click: (ArtistRef) -> Unit,
    private val remove: ((ArtistRef) -> Unit)? = null,
) : ListAdapter<ArtistSummary, ArtistRowAdapter.Holder>(object : DiffUtil.ItemCallback<ArtistSummary>() {
    override fun areItemsTheSame(oldItem: ArtistSummary, newItem: ArtistSummary) = oldItem.ref.key == newItem.ref.key
    override fun areContentsTheSame(oldItem: ArtistSummary, newItem: ArtistSummary) = oldItem == newItem
}) {
    class Holder(val binding: ItemSearchArtistBinding) : RecyclerView.ViewHolder(binding.root) {
        init { AnchoredPressHelper.attach(binding.root, pressedScale = 0.985f, pressedAlpha = 0.92f) }
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemSearchArtistBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) = bindArtistRow(holder.binding, getItem(position), click, remove)
}

internal class ArtistSongAdapter(
    private val onSongClick: (SongInfo) -> Unit,
    private val isSongLiked: (SongInfo) -> Boolean,
    private val onLoveClick: (SongInfo) -> Unit,
    private val onDownloadClick: (SongInfo) -> Unit,
    private val onMoreClick: (SongInfo) -> Unit,
    private val onSongLongClick: ((SongInfo) -> Unit)? = null,
) : ListAdapter<SongInfo, ArtistSongAdapter.Holder>(object : DiffUtil.ItemCallback<SongInfo>() {
    override fun areItemsTheSame(oldItem: SongInfo, newItem: SongInfo) =
        oldItem.type == newItem.type && oldItem.id == newItem.id
    override fun areContentsTheSame(oldItem: SongInfo, newItem: SongInfo) = oldItem == newItem
}), SongListPlaybackStateTarget {

    private val playbackStateDelegate = SongListPlaybackStateDelegate(
        indexOfSong = { target -> currentList.indexOfFirst { it.type == target.type && it.id == target.id } },
        notifyItemChanged = ::notifyItemChanged,
    )

    inner class Holder(binding: ItemSongListBinding) : RecyclerView.ViewHolder(binding.root) {
        private val itemBinder = SongListItemBinder(binding)
        fun bind(song: SongInfo) {
            itemBinder.bind(
                song = song,
                liked = isSongLiked(song),
                options = SongListItemOptions(showDownload = song.type != SongType.LOCAL),
                playbackState = playbackStateDelegate.state,
                actions = SongListItemActions(
                    onClick = onSongClick,
                    onLongClick = onSongLongClick,
                    onLoveClick = onLoveClick,
                    onDownloadClick = onDownloadClick,
                    onMoreClick = onMoreClick,
                ),
            )
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemSongListBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    override fun updatePlaybackState(state: SongListPlaybackState) = playbackStateDelegate.updatePlaybackState(state)

    fun notifySongChanged(song: SongInfo) {
        val index = currentList.indexOfFirst { it.type == song.type && it.id == song.id }
        if (index >= 0) notifyItemChanged(index)
    }
}

internal data class ArtistSongsHeaderState(
    val countText: String = "",
    val playEnabled: Boolean = false,
    val sort: ArtistSongSort = ArtistSongSort.HOT,
    val roles: Set<ArtistRole> = setOf(ArtistRole.SING),
    val selectedRole: ArtistRole = ArtistRole.SING,
)

internal class ArtistSongsHeaderAdapter(
    private val onPlayAll: () -> Unit,
    private val onSortSelected: (ArtistSongSort) -> Unit,
    private val onRoleSelected: (ArtistRole) -> Unit,
) : RecyclerView.Adapter<ArtistSongsHeaderAdapter.Holder>() {

    private var state = ArtistSongsHeaderState()

    fun submit(next: ArtistSongsHeaderState) {
        if (state == next) return
        state = next
        notifyItemChanged(0)
    }

    class Holder(val binding: ItemArtistSongsHeaderBinding) : RecyclerView.ViewHolder(binding.root) {
        var lastRolesKey: Pair<Set<ArtistRole>, ArtistRole>? = null
        init { AnchoredPressHelper.attach(binding.playAllArea, pressedScale = 0.97f, pressedAlpha = 0.88f) }
    }

    override fun getItemCount() = 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemArtistSongsHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
        val ctx = root.context
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        songsCountText.text = state.countText
        songsCountText.isVisible = state.countText.isNotBlank()
        playAllArea.isEnabled = state.playEnabled
        playAllArea.alpha = if (state.playEnabled) 1f else 0.45f
        playAllArea.setOnClickListener { if (state.playEnabled) onPlayAll() }

        val isHot = state.sort == ArtistSongSort.HOT
        val primaryColor = ContextCompat.getColor(ctx, R.color.search_text_primary)
        val secondaryColor = ContextCompat.getColor(ctx, R.color.search_text_secondary)
        sortHotPill.setBackgroundResource(if (isHot) R.drawable.bg_artist_sort_pill_active else android.R.color.transparent)
        sortHotPill.setTextColor(if (isHot) primaryColor else secondaryColor)
        sortHotPill.setTypeface(Typeface.DEFAULT, if (isHot) Typeface.BOLD else Typeface.NORMAL)
        sortLatestPill.setBackgroundResource(if (!isHot) R.drawable.bg_artist_sort_pill_active else android.R.color.transparent)
        sortLatestPill.setTextColor(if (!isHot) primaryColor else secondaryColor)
        sortLatestPill.setTypeface(Typeface.DEFAULT, if (!isHot) Typeface.BOLD else Typeface.NORMAL)
        sortHotPill.setOnClickListener { onSortSelected(ArtistSongSort.HOT) }
        sortLatestPill.setOnClickListener { onSortSelected(ArtistSongSort.LATEST) }

        val showRoles = state.roles.size > 1
        rolesScroll.isVisible = showRoles
        val roleKey = state.roles to state.selectedRole
        if (showRoles && holder.lastRolesKey != roleKey) {
            holder.lastRolesKey = roleKey
            rolesContainer.removeAllViews()
            val brandColor = ContextCompat.getColor(ctx, R.color.search_brand)
            ArtistRole.entries.filter { it in state.roles }.forEachIndexed { idx, role ->
                val active = role == state.selectedRole
                val chip = TextView(ctx).apply {
                    text = role.displayLabel()
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    setTextColor(if (active) brandColor else secondaryColor)
                    setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
                    setBackgroundResource(if (active) R.drawable.bg_artist_role_chip_active else R.drawable.bg_artist_role_chip_inactive)
                    AnchoredPressHelper.attach(this, pressedScale = 0.96f, pressedAlpha = 0.88f)
                    setOnClickListener { onRoleSelected(role) }
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = dp(6)
                }
                rolesContainer.addView(chip, lp)
            }
        }
    }
}

internal class ArtistAlbumAdapter(
    private val click: (ArtistAlbum) -> Unit,
) : ListAdapter<ArtistAlbum, ArtistAlbumAdapter.Holder>(object : DiffUtil.ItemCallback<ArtistAlbum>() {
    override fun areItemsTheSame(oldItem: ArtistAlbum, newItem: ArtistAlbum) = oldItem.key == newItem.key
    override fun areContentsTheSame(oldItem: ArtistAlbum, newItem: ArtistAlbum) = oldItem == newItem
}) {
    class Holder(val binding: ItemArtistAlbumBinding) : RecyclerView.ViewHolder(binding.root) {
        init { AnchoredPressHelper.attach(binding.root, pressedScale = 0.97f, pressedAlpha = 0.92f) }
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemArtistAlbumBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val album = getItem(position)
        with(holder.binding) {
            albumTitle.text = album.title
            albumDate.text = album.releaseDate.orEmpty()
            albumDate.isVisible = !album.releaseDate.isNullOrBlank()
            albumCount.text = album.trackCount?.takeIf { it > 0 }?.let { "$it 首" }.orEmpty()
            albumCount.isVisible = album.trackCount != null && album.trackCount > 0
            albumCover.load(album.coverUrl?.replace("{size}", "480")) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }
            root.setOnClickListener { click(album) }
        }
    }
}

internal enum class ArtistFooterState { HIDDEN, LOADING, RETRY, END }

internal class ArtistListFooterAdapter(
    private val onRetry: () -> Unit,
) : RecyclerView.Adapter<ArtistListFooterAdapter.Holder>() {
    private var state = ArtistFooterState.HIDDEN

    fun submit(next: ArtistFooterState) {
        if (state == next) return
        val wasVisible = state != ArtistFooterState.HIDDEN
        val nowVisible = next != ArtistFooterState.HIDDEN
        state = next
        when {
            !wasVisible && nowVisible -> notifyItemInserted(0)
            wasVisible && !nowVisible -> notifyItemRemoved(0)
            nowVisible -> notifyItemChanged(0)
        }
    }

    class Holder(val binding: ItemPlaylistDetailStatusBinding) : RecyclerView.ViewHolder(binding.root)

    override fun getItemCount() = if (state == ArtistFooterState.HIDDEN) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemPlaylistDetailStatusBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
        statusIllustration.isVisible = false
        statusProgressBar.visibility = if (state == ArtistFooterState.LOADING) View.VISIBLE else View.GONE
        statusTextView.text = when (state) {
            ArtistFooterState.LOADING -> root.context.getString(R.string.loading)
            ArtistFooterState.RETRY -> "加载失败，点击重试"
            ArtistFooterState.END -> root.context.getString(R.string.playlist_list_end)
            ArtistFooterState.HIDDEN -> ""
        }
        root.isClickable = state == ArtistFooterState.RETRY
        root.setOnClickListener(if (state == ArtistFooterState.RETRY) View.OnClickListener { onRetry() } else null)
    }
}

internal class ArtistBiographyAdapter(
    private val onArtistClick: (ArtistRef) -> Unit,
) : RecyclerView.Adapter<ArtistBiographyAdapter.Holder>() {
    private var biography: ArtistBiography? = null

    fun submit(value: ArtistBiography?) {
        if (biography != value) {
            biography = value
            notifyDataSetChanged()
        }
    }

    class Holder(val container: LinearLayout) : RecyclerView.ViewHolder(container)

    override fun getItemCount() = if (biography == null) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val hPad = dp(parent.context, 16)
            setPadding(hPad, dp(parent.context, 8), hPad, dp(parent.context, 16))
        }
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val bio = biography ?: return
        val root = holder.container
        val ctx = root.context
        root.removeAllViews()

        val primaryColor = ContextCompat.getColor(ctx, R.color.search_text_primary)
        val secondaryColor = ContextCompat.getColor(ctx, R.color.search_text_secondary)
        val tertiaryColor = ContextCompat.getColor(ctx, R.color.search_text_tertiary)
        val brandColor = ContextCompat.getColor(ctx, R.color.search_brand)
        var sectionCount = 0

        fun addSectionHeader(title: String, @DrawableRes barRes: Int) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val topMargin = if (sectionCount == 0) 0 else dp(ctx, 20)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    this.topMargin = topMargin
                    bottomMargin = dp(ctx, 10)
                }
            }
            sectionCount++
            row.addView(
                View(ctx).apply { setBackgroundResource(barRes) },
                LinearLayout.LayoutParams(dp(ctx, 4), dp(ctx, 14)),
            )
            row.addView(
                TextView(ctx).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    setTextColor(primaryColor)
                    setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                    includeFontPadding = false
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(ctx, 8)
                },
            )
            root.addView(row)
        }

        fun addCollapsibleText(content: String) {
            val trimmed = content.trim()
            if (trimmed.isEmpty()) return
            val body = TextView(ctx).apply {
                text = trimmed
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(secondaryColor)
                setLineSpacing(dp(ctx, 4).toFloat(), 1.15f)
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
            }
            root.addView(body)
            val toggle = TextView(ctx).apply {
                text = "展开"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(brandColor)
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(0, dp(ctx, 6), dp(ctx, 12), dp(ctx, 4))
                isVisible = false
                setOnClickListener {
                    val expanded = body.maxLines == 4
                    body.maxLines = if (expanded) Int.MAX_VALUE else 4
                    text = if (expanded) "收起" else "展开"
                }
            }
            root.addView(toggle)
            body.post {
                val layout = body.layout
                toggle.isVisible = layout != null && layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0
            }
        }

        val validAttrs = bio.attributes.filter { it.label.isNotBlank() && it.value.isNotBlank() }
        if (validAttrs.isNotEmpty()) {
            addSectionHeader("基本档案", R.drawable.bg_search_section_bar_sky)
            validAttrs.chunked(2).forEachIndexed { rowIdx, pair ->
                val kvRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (rowIdx > 0) topMargin = dp(ctx, 10)
                    }
                }
                pair.forEachIndexed { colIdx, attr ->
                    val cell = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (colIdx > 0) marginStart = dp(ctx, 14)
                        }
                    }
                    cell.addView(TextView(ctx).apply {
                        text = attr.label
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(tertiaryColor)
                        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                        includeFontPadding = false
                    })
                    cell.addView(TextView(ctx).apply {
                        text = attr.value
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTextColor(primaryColor)
                        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                        setPadding(0, dp(ctx, 3), 0, 0)
                    })
                    kvRow.addView(cell)
                }
                if (pair.size == 1) {
                    kvRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(ctx, 14) })
                }
                root.addView(kvRow)
            }
        }

        if (!bio.summary.isNullOrBlank()) {
            addSectionHeader("简介", R.drawable.bg_section_bar_emerald)
            addCollapsibleText(bio.summary)
        }

        bio.sections.filter { it.text.isNotBlank() }.forEach { sec ->
            addSectionHeader(sec.title?.takeIf(String::isNotBlank) ?: "演艺经历", R.drawable.bg_search_section_bar_sky)
            addCollapsibleText(sec.text)
        }

        val honours = bio.honours.filter(String::isNotBlank)
        if (honours.isNotEmpty()) {
            addSectionHeader("荣誉", R.drawable.bg_playlist_cat_bar_amber)
            honours.forEachIndexed { idx, honour ->
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_artist_honour_item)
                    setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) topMargin = dp(ctx, 8)
                    }
                }
                val iconWrap = FrameLayout(ctx).apply {
                    setBackgroundResource(R.drawable.bg_mine_icon_amber)
                }
                iconWrap.addView(
                    ImageView(ctx).apply {
                        setImageResource(R.drawable.ic_mine_card_playlist_star_24)
                        setColorFilter(android.graphics.Color.WHITE)
                    },
                    FrameLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15), Gravity.CENTER),
                )
                card.addView(iconWrap, LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)))
                card.addView(
                    TextView(ctx).apply {
                        text = honour
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTextColor(primaryColor)
                        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                        setLineSpacing(dp(ctx, 2).toFloat(), 1.1f)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(ctx, 10)
                    },
                )
                root.addView(card)
            }
        }

        if (bio.similarArtists.isNotEmpty()) {
            addSectionHeader("相似歌手", R.drawable.bg_search_section_bar_violet)
            val scroll = HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            val strip = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(ctx, 2), 0, dp(ctx, 4))
            }
            val circleShape = ShapeAppearanceModel.builder().setAllCornerSizes(RelativeCornerSize(0.5f)).build()
            bio.similarArtists.forEachIndexed { idx, sim ->
                val item = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(dp(ctx, 68), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) marginStart = dp(ctx, 12)
                    }
                    AnchoredPressHelper.attach(this, pressedScale = 0.94f, pressedAlpha = 0.88f)
                    setOnClickListener { onArtistClick(sim.ref) }
                }
                val avatar = ShapeableImageView(ctx).apply {
                    shapeAppearanceModel = circleShape
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    load(sim.ref.avatarUrl?.replace("{size}", "240")) {
                        placeholder(R.drawable.default_music_cover)
                        error(R.drawable.default_music_cover)
                    }
                }
                item.addView(avatar, LinearLayout.LayoutParams(dp(ctx, 56), dp(ctx, 56)))
                item.addView(
                    TextView(ctx).apply {
                        text = sim.ref.name
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTextColor(primaryColor)
                        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(ctx, 6), 0, 0)
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
                strip.addView(item)
            }
            scroll.addView(strip)
            root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
