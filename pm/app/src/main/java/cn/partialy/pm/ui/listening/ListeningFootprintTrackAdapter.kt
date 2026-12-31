package cn.partialy.pm.ui.listening

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import cn.partialy.pm.databinding.ItemListeningFootprintTrackBinding
import cn.partialy.pm.listening.ListeningTrackStatDto
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 听歌足迹常听曲目榜 Adapter（无框直铺画布 + 相对时长进度细条 + 音源徽标）。
 */
internal class ListeningFootprintTrackAdapter(
    private val onTrackClick: (ListeningTrackStatDto, List<ListeningTrackStatDto>) -> Unit,
) : RecyclerView.Adapter<ListeningFootprintTrackAdapter.Holder>() {

    private val items = ArrayList<ListeningTrackStatDto>()
    private var sortBy: String = ListeningFootprintUiState.SORT_LISTENED_MS
    private var maxListenedMs: Long = 1L

    fun submit(list: List<ListeningTrackStatDto>, sort: String) {
        items.clear()
        items.addAll(list)
        sortBy = sort
        maxListenedMs = list.maxOfOrNull { it.listenedMs }?.coerceAtLeast(1L) ?: 1L
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemListeningFootprintTrackBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val b = holder.binding
        val ctx = b.root.context
        val density = ctx.resources.displayMetrics.density

        // 1. 排名序号（前 3 名金/银/铜点缀）
        b.trackRankText.text = String.format(Locale.US, "%02d", position + 1)
        b.trackRankText.setTextColor(
            when (position) {
                0 -> 0xFFD97706.toInt()
                1 -> 0xFF64748B.toInt()
                2 -> 0xFFB45309.toInt()
                else -> ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary)
            },
        )

        // 2. 44dp 圆角渐变首字封面
        val coverChar = item.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "♪"
        val gradPair = COVER_GRADIENTS[position % COVER_GRADIENTS.size]
        b.trackCoverChar.text = coverChar
        b.trackCoverChar.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(gradPair.first, gradPair.second),
        ).apply {
            cornerRadius = 11f * density
        }

        val cover = SongCoverUrl.getRemoteCover(item.source, item.coverUrl, SongCoverUrl.SIZE_SMALL)
        b.trackCoverImage.background = GradientDrawable().apply { cornerRadius = 11f * density; setColor(Color.TRANSPARENT) }
        b.trackCoverImage.clipToOutline = true
        // 每次绑定重置请求；空值或加载失败时，底层首字占位仍可见。
        b.trackCoverImage.load(cover.takeIf { it.isNotBlank() }) { crossfade(false) }

        // 3. 歌名、音源徽标、歌手与专辑
        b.trackTitle.text = item.title.ifBlank { "未知歌曲" }
        val type = SongType.fromCanonicalSourceOrNull(item.source)
        val srcTone = DiscoverSemanticPalette.tone(ctx, sourceTone(item.source))
        b.trackSourceTag.text = type?.let { SongSourceTagBinder.shortLabel(ctx, it) } ?: "—"
        b.trackSourceTag.contentDescription = type?.let { SongSourceTagBinder.fullLabel(it) }
        b.trackSourceTag.setTextColor(srcTone.accent)
        b.trackSourceTag.background = GradientDrawable().apply {
            cornerRadius = 5f * density
            setColor(ColorUtils.setAlphaComponent(srcTone.accent, 30))
            setStroke((1f * density).roundToInt().coerceAtLeast(1), srcTone.stroke)
        }

        val artistPart = item.artist.trim().ifBlank { "未知歌手" }
        val albumPart = item.album.trim()
        b.trackSubtitle.text = if (albumPart.isNotBlank()) "$artistPart · $albumPart" else artistPart

        // 4. 相对时长细条
        val hairline = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        val violet = DiscoverSemanticPalette.tone(ctx, "violet")
        b.trackProgressTrack.background = DiscoverSemanticPalette.pillBackground(hairline)
        b.trackProgressFill.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(violet.iconStart, violet.iconEnd),
        ).apply { cornerRadius = 999f }

        val ratio = (item.listenedMs.toFloat() / maxListenedMs.toFloat()).coerceIn(0.10f, 1f)
        b.trackProgressTrack.post {
            val w = b.trackProgressTrack.width
            if (w > 0) {
                val targetW = (w * ratio).roundToInt().coerceAtLeast((8 * density).roundToInt())
                if (b.trackProgressFill.layoutParams.width != targetW) {
                    b.trackProgressFill.layoutParams = b.trackProgressFill.layoutParams.apply {
                        width = targetW
                    }
                }
            }
        }

        // 5. 右侧主次统计指标
        val durText = formatDuration(item.listenedMs)
        if (sortBy == ListeningFootprintUiState.SORT_PLAY_COUNT) {
            b.trackStatPrimary.text = "${item.playCount} 次"
            b.trackStatSecondary.text = "$durText · 完播 ${item.completedCount}"
        } else {
            b.trackStatPrimary.text = durText
            b.trackStatSecondary.text = "${item.playCount} 次 · 完播 ${item.completedCount}"
        }

        b.footprintTrackRowRoot.setOnClickListener {
            onTrackClick(item, items.toList())
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalMinutes = (ms / 60_000.0)
        return when {
            totalMinutes >= 60.0 -> {
                val hours = totalMinutes / 60.0
                val formatted = String.format(Locale.US, "%.1f", hours).removeSuffix(".0")
                "$formatted 小时"
            }
            totalMinutes >= 1.0 -> "${totalMinutes.roundToInt()} 分钟"
            ms > 0L -> "${(ms / 1000L).coerceAtLeast(1L)} 秒"
            else -> "0 分钟"
        }
    }

    private fun sourceTone(source: String): String = when (source.lowercase(Locale.ROOT)) {
        "kg" -> "sky"
        "kg-lite" -> "violet"
        "wy" -> "rose"
        "kw" -> "amber"
        "cloud" -> "emerald"
        "local" -> "emerald"
        else -> "sky"
    }

    class Holder(val binding: ItemListeningFootprintTrackBinding) : RecyclerView.ViewHolder(binding.root)

    private companion object {
        val COVER_GRADIENTS = listOf(
            0xFF0284C7.toInt() to 0xFF38BDF8.toInt(),
            0xFFDB2777.toInt() to 0xFFF59E0B.toInt(),
            0xFF4F46E5.toInt() to 0xFF818CF8.toInt(),
            0xFFE11D48.toInt() to 0xFFFB7185.toInt(),
            0xFF0F766E.toInt() to 0xFF34D399.toInt(),
            0xFF6D28D9.toInt() to 0xFFA78BFA.toInt(),
            0xFFD97706.toInt() to 0xFFFBBF24.toInt(),
        )
    }
}
