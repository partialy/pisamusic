package cn.partialy.pm.ui.mine

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.LocalPlaylistDetailActivity
import cn.partialy.pm.activity.MusicServicePlaylistDetailActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.databinding.ItemMineRefreshedNewPlaylistCardBinding
import cn.partialy.pm.databinding.ItemMineRefreshedNewPlaylistRowBinding
import cn.partialy.pm.databinding.ItemMineRefreshedPlaylistCardBinding
import cn.partialy.pm.databinding.ItemMineRefreshedPlaylistRowBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.utils.SongCoverUrl
import coil.load

internal sealed interface MineRefreshedPlaylistRow {
    data class Playlist(val item: CollectedPlaylist) : MineRefreshedPlaylistRow
    data object CreateLocal : MineRefreshedPlaylistRow
}

internal class MineRefreshedPlaylistsAdapter(
    private val showSourceBadge: Boolean,
    private val onMoreClick: (CollectedPlaylist) -> Unit,
    private val onLongClick: ((CollectedPlaylist) -> Unit)? = null,
    private val onCreateLocalClick: (() -> Unit)? = null,
    initialGridMode: Boolean = false,
) : ListAdapter<MineRefreshedPlaylistRow, RecyclerView.ViewHolder>(Diff) {

    var gridMode: Boolean = initialGridMode
        set(value) {
            if (field == value) return
            field = value
            notifyDataSetChanged()
        }

    init {
        stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    fun submitAuthoritativeRows(rows: List<MineRefreshedPlaylistRow>) {
        submitList(rows) {
            stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.ALLOW
        }
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is MineRefreshedPlaylistRow.Playlist -> if (gridMode) VIEW_TYPE_PLAYLIST_CARD else VIEW_TYPE_PLAYLIST_ROW
        MineRefreshedPlaylistRow.CreateLocal -> if (gridMode) VIEW_TYPE_CREATE_CARD else VIEW_TYPE_CREATE_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_CREATE_ROW -> CreateLocalVh(
                ItemMineRefreshedNewPlaylistRowBinding.inflate(inflater, parent, false).root,
                onCreateLocalClick,
            )
            VIEW_TYPE_CREATE_CARD -> CreateLocalVh(
                ItemMineRefreshedNewPlaylistCardBinding.inflate(inflater, parent, false).root,
                onCreateLocalClick,
            )
            VIEW_TYPE_PLAYLIST_CARD -> PlaylistCardVh(
                ItemMineRefreshedPlaylistCardBinding.inflate(inflater, parent, false),
                showSourceBadge,
                onMoreClick,
                onLongClick,
            )
            else -> PlaylistVh(
                ItemMineRefreshedPlaylistRowBinding.inflate(inflater, parent, false),
                showSourceBadge,
                onMoreClick,
                onLongClick,
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is MineRefreshedPlaylistRow.Playlist -> when (holder) {
                is PlaylistCardVh -> holder.bind(row.item)
                is PlaylistVh -> holder.bind(row.item)
            }
            MineRefreshedPlaylistRow.CreateLocal -> Unit
        }
    }

    private class CreateLocalVh(
        itemView: View,
        onCreateLocalClick: (() -> Unit)?,
    ) : RecyclerView.ViewHolder(itemView) {
        init {
            itemView.setOnClickListener { onCreateLocalClick?.invoke() }
        }
    }

    private class PlaylistCardVh(
        private val binding: ItemMineRefreshedPlaylistCardBinding,
        private val showSourceBadge: Boolean,
        private val onMoreClick: (CollectedPlaylist) -> Unit,
        private val onLongClick: ((CollectedPlaylist) -> Unit)?,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CollectedPlaylist) {
            val ctx = binding.root.context
            binding.titleTextView.text = item.name.ifBlank { ctx.getString(R.string.mine_playlist_untitled) }

            val count = item.count.coerceAtLeast(0)
            binding.countOverlayTextView.text = ctx.getString(R.string.mine_refreshed_count_songs, count)
            val intro = item.intro.trim()
            binding.metaTextView.text = intro
            binding.metaTextView.isVisible = intro.isNotEmpty()

            if (showSourceBadge) {
                val badge = sourceBadgeLabel(ctx, item.type)
                binding.sourceBadgeTextView.text = badge.orEmpty()
                binding.sourceBadgeTextView.isVisible = !badge.isNullOrBlank()
            } else {
                binding.sourceBadgeTextView.isVisible = false
            }

            bindPlaylistCover(binding.coverImageView, item)

            binding.root.setOnClickListener { openPlaylistDetail(ctx, item, count) }
            binding.root.setOnLongClickListener(
                if (onLongClick == null) null else View.OnLongClickListener {
                    onLongClick.invoke(item)
                    true
                },
            )
            binding.moreButton.setOnClickListener { onMoreClick(item) }
        }
    }

    private class PlaylistVh(
        private val binding: ItemMineRefreshedPlaylistRowBinding,
        private val showSourceBadge: Boolean,
        private val onMoreClick: (CollectedPlaylist) -> Unit,
        private val onLongClick: ((CollectedPlaylist) -> Unit)?,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CollectedPlaylist) {
            val ctx = binding.root.context
            binding.titleTextView.text = item.name.ifBlank { ctx.getString(R.string.mine_playlist_untitled) }

            val count = item.count.coerceAtLeast(0)
            val countText = ctx.getString(R.string.mine_refreshed_count_songs, count)
            val intro = item.intro.trim()
            binding.metaTextView.text = if (intro.isNotEmpty()) "$countText · $intro" else countText

            if (showSourceBadge) {
                val badge = sourceBadgeLabel(ctx, item.type)
                binding.sourceBadgeTextView.text = badge.orEmpty()
                binding.sourceBadgeTextView.isVisible = !badge.isNullOrBlank()
            } else {
                binding.sourceBadgeTextView.isVisible = false
            }

            bindPlaylistCover(binding.coverImageView, item)

            binding.root.setOnClickListener { openPlaylistDetail(ctx, item, count) }
            binding.root.setOnLongClickListener(
                if (onLongClick == null) null else View.OnLongClickListener {
                    onLongClick.invoke(item)
                    true
                },
            )
            binding.moreButton.setOnClickListener { onMoreClick(item) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<MineRefreshedPlaylistRow>() {
        override fun areItemsTheSame(a: MineRefreshedPlaylistRow, b: MineRefreshedPlaylistRow): Boolean =
            when {
                a is MineRefreshedPlaylistRow.CreateLocal && b is MineRefreshedPlaylistRow.CreateLocal -> true
                a is MineRefreshedPlaylistRow.Playlist && b is MineRefreshedPlaylistRow.Playlist ->
                    a.item.type == b.item.type && a.item.id == b.item.id
                else -> false
            }

        override fun areContentsTheSame(a: MineRefreshedPlaylistRow, b: MineRefreshedPlaylistRow): Boolean = a == b
    }

    companion object {
        private const val VIEW_TYPE_PLAYLIST_ROW = 1
        private const val VIEW_TYPE_CREATE_ROW = 2
        private const val VIEW_TYPE_PLAYLIST_CARD = 3
        private const val VIEW_TYPE_CREATE_CARD = 4

        private fun openPlaylistDetail(ctx: Context, item: CollectedPlaylist, count: Int) {
            when (item.type) {
                CollectedPlaylistType.KG, CollectedPlaylistType.IMPORT_KG -> {
                    if (item.id.startsWith("collection_")) {
                        val label = if (count > 0) ctx.getString(R.string.mine_playlist_track_count, count) else "—"
                        PlaylistDetailActivity.start(
                            ctx,
                            playlistId = item.id,
                            title = item.name,
                            coverUrl = item.cover,
                            playCountLabel = label,
                        )
                    }
                }
                CollectedPlaylistType.LOCAL -> LocalPlaylistDetailActivity.start(ctx, item.id)
                CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> {
                    val label = if (count > 0) ctx.getString(R.string.mine_playlist_track_count, count) else "—"
                    WyPlaylistDetailActivity.start(
                        ctx,
                        playlistId = item.id,
                        title = item.name,
                        coverUrl = item.cover,
                        playCountLabel = label,
                        trackCount = count,
                        storageType = item.type,
                    )
                }
                else -> MusicServicePlaylistDetailActivity.start(
                    ctx,
                    item.type.toCanonicalSource(),
                    item.id,
                    item.name,
                    item.cover,
                    item.intro,
                    count,
                )
            }
        }

        private fun bindPlaylistCover(iv: ImageView, item: CollectedPlaylist) {
            MinePlaylistCoverResolver.localTemplateRes(item.cover)?.let { res ->
                iv.setImageResource(res)
                return
            }
            MinePlaylistCoverResolver.localFileForCover(item.cover)?.let { file ->
                val ph = MinePlaylistCoverResolver.defaultLocalCoverRes()
                iv.load(file) {
                    crossfade(true)
                    placeholder(ph)
                    error(ph)
                }
                return
            }
            val source = item.type.toCanonicalSource().takeUnless { it == "local" }.orEmpty()
            val url = SongCoverUrl.getRemoteCover(source, item.cover, SongCoverUrl.SIZE_MEDIUM)
            val fallback = if (item.type == CollectedPlaylistType.LOCAL) {
                MinePlaylistCoverResolver.defaultLocalCoverRes()
            } else {
                MinePlaylistCoverResolver.fallbackCoverRes
            }
            if (url.startsWith("http://") || url.startsWith("https://")) {
                iv.load(url) {
                    placeholder(fallback)
                    error(fallback)
                }
            } else {
                iv.setImageResource(fallback)
            }
        }

        fun sourceBadgeLabel(context: Context, type: CollectedPlaylistType): String? {
            val res = when (MineRefreshedPlaylistRules.normalizedOnlineSource(type)) {
                "kg" -> R.string.mine_refreshed_source_badge_kg
                "wy" -> R.string.mine_refreshed_source_badge_wy
                "qq" -> R.string.mine_refreshed_source_badge_qq
                "kw" -> R.string.mine_refreshed_source_badge_kw
                "soda" -> R.string.mine_refreshed_source_badge_soda
                "migu" -> R.string.mine_refreshed_source_badge_migu
                "qianqian" -> R.string.mine_refreshed_source_badge_qianqian
                "fivesing" -> R.string.mine_refreshed_source_badge_fivesing
                "bilibili" -> R.string.mine_refreshed_source_badge_bilibili
                "apple" -> R.string.mine_refreshed_source_badge_apple
                "jamendo" -> R.string.mine_refreshed_source_badge_jamendo
                "joox" -> R.string.mine_refreshed_source_badge_joox
                else -> return null
            }
            return context.getString(res)
        }
    }
}
