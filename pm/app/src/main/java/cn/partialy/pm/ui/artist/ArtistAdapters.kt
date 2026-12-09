package cn.partialy.pm.ui.artist

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemArtistAlbumBinding
import cn.partialy.pm.databinding.ItemSearchArtistBinding
import cn.partialy.pm.model.*
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import coil.load
import coil.transform.CircleCropTransformation
import coil.transform.RoundedCornersTransformation
import java.util.Locale

internal fun formatArtistCount(value: Long): String =
    if (value >= 10000) String.format(Locale.CHINA, "%.1f万", value / 10000.0).replace(".0万", "万") else value.toString()

internal fun ArtistStats.label(): String = listOfNotNull(
    songCount?.let { "${formatArtistCount(it)} 首歌曲" },
    albumCount?.let { "${formatArtistCount(it)} 张专辑" },
    fanCount?.let { "${formatArtistCount(it)} 粉丝" },
).joinToString(" · ")

internal fun bindArtistRow(binding: ItemSearchArtistBinding, item: ArtistSummary, click: (ArtistRef) -> Unit,
                           remove: ((ArtistRef) -> Unit)? = null) {
    binding.artistRowName.text = item.ref.name
    binding.artistRowStats.text = item.stats.label().ifBlank { item.aliases.joinToString(" / ") }
    SongSourceTagBinder.bind(binding.artistRowSource, item.ref.key.source)
    binding.artistRowAvatar.load(item.ref.avatarUrl?.replace("{size}", "240")) {
        placeholder(R.drawable.default_music_cover); error(R.drawable.default_music_cover)
        transformations(CircleCropTransformation())
    }
    binding.root.setOnClickListener { click(item.ref) }
    binding.artistRowAction.text = if (remove == null) "›" else "×"
    binding.artistRowAction.setOnClickListener { if (remove == null) click(item.ref) else remove(item.ref) }
    binding.artistRowAction.contentDescription = if (remove == null) "查看歌手" else "取消收藏"
}

internal class ArtistRowAdapter(private val click: (ArtistRef) -> Unit,
                                private val remove: ((ArtistRef) -> Unit)? = null) :
    ListAdapter<ArtistSummary, ArtistRowAdapter.Holder>(object : DiffUtil.ItemCallback<ArtistSummary>() {
        override fun areItemsTheSame(oldItem: ArtistSummary, newItem: ArtistSummary) = oldItem.ref.key == newItem.ref.key
        override fun areContentsTheSame(oldItem: ArtistSummary, newItem: ArtistSummary) = oldItem == newItem
    }) {
    class Holder(val binding: ItemSearchArtistBinding) : RecyclerView.ViewHolder(binding.root)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemSearchArtistBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) = bindArtistRow(holder.binding, getItem(position), click, remove)
}

internal class ArtistAlbumAdapter(private val click: (ArtistAlbum) -> Unit) :
    ListAdapter<ArtistAlbum, ArtistAlbumAdapter.Holder>(object : DiffUtil.ItemCallback<ArtistAlbum>() {
        override fun areItemsTheSame(oldItem: ArtistAlbum, newItem: ArtistAlbum) = oldItem.key == newItem.key
        override fun areContentsTheSame(oldItem: ArtistAlbum, newItem: ArtistAlbum) = oldItem == newItem
    }) {
    class Holder(val binding: ItemArtistAlbumBinding) : RecyclerView.ViewHolder(binding.root)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemArtistAlbumBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val album = getItem(position)
        with(holder.binding) {
            albumTitle.text = album.title
            albumDate.text = album.releaseDate.orEmpty()
            albumDate.isVisible = !album.releaseDate.isNullOrBlank()
            albumCount.text = album.trackCount?.let { "$it 首" }.orEmpty()
            albumCount.isVisible = album.trackCount != null
            albumCover.load(album.coverUrl?.replace("{size}", "480")) {
                placeholder(R.drawable.default_music_cover); error(R.drawable.default_music_cover)
                transformations(RoundedCornersTransformation(14 * root.resources.displayMetrics.density))
            }
            albumCoverFrame.post {
                val width = albumCoverFrame.width
                if (width > 0 && albumCoverFrame.layoutParams.height != width)
                    albumCoverFrame.layoutParams = albumCoverFrame.layoutParams.apply { height = width }
            }
            root.setOnClickListener { click(album) }
        }
    }
}

internal class ArtistBiographyAdapter(private val click: (ArtistRef) -> Unit) :
    RecyclerView.Adapter<ArtistBiographyAdapter.Holder>() {
    private var biography: ArtistBiography? = null
    fun submit(value: ArtistBiography?) { if (biography != value) { biography = value; notifyDataSetChanged() } }
    class Holder(val container: LinearLayout) : RecyclerView.ViewHolder(container)
    override fun getItemCount() = if (biography == null) 0 else 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LinearLayout(parent.context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = RecyclerView.LayoutParams(-1, -2)
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
    })
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val bio = biography ?: return
        val root = holder.container
        root.removeAllViews()
        fun label(text: String, header: Boolean = false, collapsible: Boolean = false) {
            if (text.isBlank()) return
            val view = TextView(root.context).apply {
                this.text = text
                textSize = if (header) 18f else 14f
                setTextColor(root.context.getColor(if (header) R.color.home_mini_player_title else R.color.text_secondary))
                if (header) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
                setLineSpacing(3f, 1.15f)
                if (collapsible) { maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END }
            }
            root.addView(view)
            if (collapsible) {
                val toggle = TextView(root.context).apply {
                    this.text = "展开"; textSize = 13f
                    setPadding(0, 4, 0, 12)
                    setOnClickListener {
                        val expanded = view.maxLines == 4
                        view.maxLines = if (expanded) Int.MAX_VALUE else 4
                        this.text = if (expanded) "收起" else "展开"
                    }
                }
                root.addView(toggle)
                view.post { toggle.isVisible = (view.layout?.let { it.lineCount > 0 && it.getEllipsisCount(it.lineCount - 1) > 0 } == true) }
            }
        }
        bio.summary?.let { label("简介", true); label(it, collapsible = true) }
        if (bio.attributes.isNotEmpty()) { label("基本信息", true); bio.attributes.forEach { label("${it.label}　${it.value}") } }
        bio.sections.forEach { it.title?.let { title -> label(title, true) }; label(it.text, collapsible = true) }
        if (bio.honours.isNotEmpty()) { label("荣誉", true); bio.honours.forEach { label(it) } }
        if (bio.similarArtists.isNotEmpty()) {
            label("相似歌手", true)
            bio.similarArtists.forEach {
                val binding = ItemSearchArtistBinding.inflate(LayoutInflater.from(root.context), root, false)
                bindArtistRow(binding, it, click); root.addView(binding.root)
            }
        }
    }
}
