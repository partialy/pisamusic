package cn.partialy.pm.ui.mine

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemFavoritePlaylistCardRefreshedBinding
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.HomeRecommendPlaylist
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.utils.SongCoverUrl
import coil.dispose
import coil.load

/** 焕新版「歌单收藏」3 列圆角封面适配器（含曲目数轻暗角 + 右下角音源微标 + 轻量缩放反馈）。 */
internal class FavoritePlaylistGridAdapter(
    private val onItemClick: (HomeRecommendPlaylist) -> Unit,
    private val onItemLongClick: ((HomeRecommendPlaylist) -> Unit)? = null,
) : ListAdapter<HomeRecommendPlaylist, FavoritePlaylistGridAdapter.Vh>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Vh {
        val binding = ItemFavoritePlaylistCardRefreshedBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        AnchoredPressHelper.attach(binding.root, pressedScale = 0.96f)
        return Vh(binding, onItemClick, onItemLongClick)
    }

    override fun onBindViewHolder(holder: Vh, position: Int) {
        holder.bind(getItem(position))
    }

    class Vh(
        private val binding: ItemFavoritePlaylistCardRefreshedBinding,
        private val onItemClick: (HomeRecommendPlaylist) -> Unit,
        private val onItemLongClick: ((HomeRecommendPlaylist) -> Unit)?,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: HomeRecommendPlaylist) {
            binding.titleTextView.text = item.name
            binding.playCountTextView.text = item.playCountLabel
            bindSourceBadge(item.sourceType)

            if (item.coverUrl.isNotBlank()) {
                val source = item.sourceType.toCanonicalSource().takeUnless { it == "local" }.orEmpty()
                binding.coverImageView.load(
                    SongCoverUrl.getRemoteCover(source, item.coverUrl, SongCoverUrl.SIZE_MEDIUM),
                ) {
                    placeholder(R.drawable.default_playlist_cover)
                    error(R.drawable.default_playlist_cover)
                    fallback(R.drawable.default_playlist_cover)
                }
            } else {
                binding.coverImageView.dispose()
                binding.coverImageView.setImageResource(R.drawable.default_playlist_cover)
            }

            binding.root.setOnClickListener { onItemClick(item) }
            binding.root.setOnLongClickListener(
                onItemLongClick?.let { cb ->
                    android.view.View.OnLongClickListener {
                        cb(item)
                        true
                    }
                },
            )
        }

        private fun bindSourceBadge(type: CollectedPlaylistType) {
            val colorHex = when (type) {
                CollectedPlaylistType.KG, CollectedPlaylistType.IMPORT_KG -> 0xE01C7ED6.toInt()
                CollectedPlaylistType.WY, CollectedPlaylistType.IMPORT_WY -> 0xE0E03131.toInt()
                CollectedPlaylistType.QQ -> 0xE0188C4B.toInt()
                CollectedPlaylistType.KW -> 0xE0D97706.toInt()
                CollectedPlaylistType.SODA -> 0xE00F766E.toInt()
                CollectedPlaylistType.MIGU -> 0xE0B83260.toInt()
                CollectedPlaylistType.QIANQIAN -> 0xE0295D9C.toInt()
                CollectedPlaylistType.FIVESING -> 0xE069498E.toInt()
                CollectedPlaylistType.BILIBILI -> 0xE0B83280.toInt()
                CollectedPlaylistType.APPLE -> 0xE0A9243B.toInt()
                CollectedPlaylistType.JAMENDO -> 0xE05942A2.toInt()
                CollectedPlaylistType.JOOX -> 0xE0087450.toInt()
                CollectedPlaylistType.LOCAL -> Color.TRANSPARENT
            }
            val letter = MineRefreshedPlaylistsAdapter.sourceBadgeLabel(binding.root.context, type).orEmpty()
            binding.sourceTagView.isVisible = letter.isNotEmpty()
            if (letter.isEmpty()) return
            binding.sourceTagView.text = letter
            val radiusPx = 5f * binding.root.resources.displayMetrics.density
            binding.sourceTagView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(colorHex)
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<HomeRecommendPlaylist>() {
        override fun areItemsTheSame(a: HomeRecommendPlaylist, b: HomeRecommendPlaylist) =
            a.id == b.id && a.sourceType == b.sourceType

        override fun areContentsTheSame(a: HomeRecommendPlaylist, b: HomeRecommendPlaylist) = a == b
    }
}
