package cn.partialy.pm.ui.mine

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.LocalPlaylistDetailActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.MusicServicePlaylistDetailActivity
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.databinding.ItemMinePlaylistRowBinding
import cn.partialy.pm.model.CollectedPlaylist
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.utils.SongCoverUrl
import coil.load

class MinePlaylistsAdapter(
    private val onMoreClick: (CollectedPlaylist) -> Unit,
    private val onLongClick: ((CollectedPlaylist) -> Unit)? = null,
) : ListAdapter<CollectedPlaylist, MinePlaylistsAdapter.Vh>(Diff) {

    init {
        stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    /** 首个权威快照提交生效前阻止恢复；提交完成后空列表同样属于已加载状态。 */
    fun submitAuthoritativeList(list: List<CollectedPlaylist>) {
        submitList(list) {
            stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.ALLOW
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Vh {
        val binding = ItemMinePlaylistRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Vh(binding, onMoreClick, onLongClick)
    }

    override fun onBindViewHolder(holder: Vh, position: Int) {
        holder.bind(getItem(position))
    }

    class Vh(
        private val binding: ItemMinePlaylistRowBinding,
        private val onMoreClick: (CollectedPlaylist) -> Unit,
        private val onLongClick: ((CollectedPlaylist) -> Unit)?,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CollectedPlaylist) {
            binding.titleTextView.text = item.name
            val intro = item.intro.trim()
            if (intro.isNotEmpty()) {
                binding.descTextView.text = intro
                binding.descTextView.visibility = android.view.View.VISIBLE
            } else {
                binding.descTextView.visibility = android.view.View.GONE
            }
            val n = item.count.coerceAtLeast(0)
            val ctx = binding.root.context
            binding.trackCountTextView.text = ctx.getString(R.string.mine_playlist_track_count, n)

            bindCover(item)

            binding.root.setOnClickListener {
                when (item.type) {
                    CollectedPlaylistType.KG, CollectedPlaylistType.IMPORT_KG ->
                        if (item.id.startsWith("collection_")) {
                            val label =
                                if (n > 0) ctx.getString(R.string.mine_playlist_track_count, n) else "—"
                            PlaylistDetailActivity.start(
                                ctx,
                                playlistId = item.id,
                                title = item.name,
                                coverUrl = item.cover,
                                playCountLabel = label,
                            )
                        }
                    CollectedPlaylistType.LOCAL ->
                        LocalPlaylistDetailActivity.start(ctx, item.id)
                    CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> {
                        val label =
                            if (n > 0) ctx.getString(R.string.mine_playlist_track_count, n) else "—"
                        WyPlaylistDetailActivity.start(
                            ctx,
                            playlistId = item.id,
                            title = item.name,
                            coverUrl = item.cover,
                            playCountLabel = label,
                            trackCount = n,
                            storageType = item.type,
                        )
                    }
                    else -> MusicServicePlaylistDetailActivity.start(ctx, item.type.toCanonicalSource(), item.id, item.name, item.cover, item.intro, n)
                }
            }

            binding.root.setOnLongClickListener(if (onLongClick == null) null else android.view.View.OnLongClickListener {
                onLongClick.invoke(item)
                true
            })
            binding.moreButton.setOnClickListener { onMoreClick(item) }
        }

        private fun bindCover(item: CollectedPlaylist) {
            val iv = binding.coverImageView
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
            if (url.startsWith("http://") || url.startsWith("https://")) {
                val fallback = if (item.type == CollectedPlaylistType.LOCAL) {
                    MinePlaylistCoverResolver.defaultLocalCoverRes()
                } else {
                    MinePlaylistCoverResolver.fallbackCoverRes
                }
                iv.load(url) {
                    placeholder(fallback)
                    error(fallback)
                }
            } else {
                iv.setImageResource(
                    if (item.type == CollectedPlaylistType.LOCAL) {
                        MinePlaylistCoverResolver.defaultLocalCoverRes()
                    } else {
                        MinePlaylistCoverResolver.fallbackCoverRes
                    },
                )
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<CollectedPlaylist>() {
        override fun areItemsTheSame(a: CollectedPlaylist, b: CollectedPlaylist) =
            a.type == b.type && a.id == b.id

        override fun areContentsTheSame(a: CollectedPlaylist, b: CollectedPlaylist) = a == b
    }
}
