package cn.partialy.pm.ui.comment

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemSongCommentHeaderBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.comment.CommentSong
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.SongCoverUrl
import coil.load

/**
 * 评论区列表头适配器：承载随列表滚入磨砂背后的歌曲信息卡片与 46dp 吸顶排序栏占位槽。
 * 通过 ConcatAdapter 与 SongCommentAdapter 组合，不改变评论主列表的 DiffUtil 与 Payload 局部刷新。
 */
internal class SongCommentHeaderAdapter(
    private val song: CommentSong,
    private val onHeaderMeasured: (songCardHeightPx: Int) -> Unit,
) : RecyclerView.Adapter<SongCommentHeaderAdapter.HeaderHolder>() {

    var measuredSongCardHeightPx: Int = 0
        private set

    override fun getItemCount(): Int = 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HeaderHolder {
        val binding = ItemSongCommentHeaderBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return HeaderHolder(binding)
    }

    override fun onBindViewHolder(holder: HeaderHolder, position: Int) {
        holder.bind(song) { heightPx ->
            if (heightPx > 0 && heightPx != measuredSongCardHeightPx) {
                measuredSongCardHeightPx = heightPx
                onHeaderMeasured(heightPx)
            }
        }
    }

    internal class HeaderHolder(
        private val binding: ItemSongCommentHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        private var layoutListener: View.OnLayoutChangeListener? = null

        fun bind(song: CommentSong, onCardHeight: (Int) -> Unit) {
            val context = binding.root.context
            val coverData = SongCoverUrl.getSongCover(song.source, song.cover).ifBlank { null }
            binding.songCover.load(coverData) {
                placeholder(R.drawable.default_music_cover)
                fallback(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }

            binding.songName.text = song.title.ifBlank { context.getString(R.string.view_song_comments) }
            binding.songArtist.text = song.artist
            binding.songArtist.isVisible = song.artist.isNotBlank()

            if (song.source == SongType.KG) {
                binding.songSourceTag.setText(R.string.song_comment_source_kg)
                binding.songSourceTag.setBackgroundResource(R.drawable.bg_comment_source_kg)
                binding.songSourceTag.setTextColor(ContextCompat.getColor(context, R.color.song_tag_kg_text))
            } else if (song.source == SongType.WY) {
                binding.songSourceTag.setText(R.string.song_comment_source_wy)
                binding.songSourceTag.setBackgroundResource(R.drawable.bg_comment_source_wy)
                binding.songSourceTag.setTextColor(ContextCompat.getColor(context, R.color.song_tag_wy_text))
            } else {
                SongSourceTagBinder.bind(binding.songSourceTag, song.source)
            }

            layoutListener?.let { binding.songCardWrapper.removeOnLayoutChangeListener(it) }
            val listener = View.OnLayoutChangeListener { view, _, top, _, bottom, _, _, _, _ ->
                val h = bottom - top
                if (h > 0) onCardHeight(h)
            }
            layoutListener = listener
            binding.songCardWrapper.addOnLayoutChangeListener(listener)
            if (binding.songCardWrapper.height > 0) {
                onCardHeight(binding.songCardWrapper.height)
            }
        }
    }
}
