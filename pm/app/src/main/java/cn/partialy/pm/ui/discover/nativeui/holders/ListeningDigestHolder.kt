package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDiscoverListeningBinding
import cn.partialy.pm.listening.ListeningTrackStatDto
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import java.util.Locale

internal class ListeningDigestHolder(
    private val binding: ItemDiscoverListeningBinding,
    private val onDetailClick: () -> Unit,
    private val onLoginClick: () -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: DiscoverBlockItem.ListeningDigest, tabletWideMode: Boolean = false, paired: Boolean = false) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val sidePad = if (tabletWideMode) 0 else (16 * density).toInt()
        binding.root.setPadding(sidePad, 0, sidePad, (14 * density).toInt())
        val cardPad = ((if (tabletWideMode) 18 else 15) * density).toInt()
        binding.listeningDigestCard.setPadding(cardPad, cardPad, cardPad, cardPad)
        // 平板宽屏配对时与左侧「萤火计划」统一 296dp 最小高度，确保登录/游客态双卡底边齐平。
        binding.listeningDigestCard.minimumHeight = if (tabletWideMode && paired) (296 * density).toInt() else 0
        val violet = DiscoverSemanticPalette.tone(ctx, "violet")

        binding.listeningDigestCard.background = DiscoverSemanticPalette.cardBackground(ctx, "violet", 16f)
        binding.listeningActionPill.background = DiscoverSemanticPalette.pillBackground(
            Color.argb(32, Color.red(violet.accent), Color.green(violet.accent), Color.blue(violet.accent)),
            violet.stroke,
            (1f * density).toInt().coerceAtLeast(1),
        )

        if (!item.loggedIn) {
            binding.listeningMainValue.text = "--"
            binding.listeningMainUnit.text = "分钟"
            binding.listeningSubHint.text = "登录后自动汇总手机与桌面端听歌时长"
            binding.listeningActionPill.text = "去登录 ›"
            binding.listeningMetricsRow.isVisible = false
            binding.listeningSourceRatioBar.isVisible = false
            binding.listeningSourceLegend.isVisible = false
            binding.listeningActionPill.setOnClickListener { onLoginClick() }
            binding.listeningDigestCard.setOnClickListener { onLoginClick() }
            return
        }

        val summary = item.summary
        val totalMinutes = summary?.totalMinutes ?: 0L
        if (totalMinutes >= 60L) {
            val hours = totalMinutes / 60.0
            binding.listeningMainValue.text = String.format(Locale.US, "%.1f", hours)
            binding.listeningMainUnit.text = "小时"
        } else {
            binding.listeningMainValue.text = totalMinutes.toString()
            binding.listeningMainUnit.text = "分钟"
        }

        val level = summary?.level?.level ?: 1
        binding.listeningLevelVal.text = "Lv.$level"
        val topTrack = item.tracks.firstOrNull()
        binding.listeningTopSongVal.text = topTrack?.title?.ifBlank { "--" } ?: "--"

        val topArtist = computeTopArtist(item.tracks)
        binding.listeningTopArtistVal.text = topArtist ?: "--"

        binding.listeningSubHint.text = if (item.tracks.isNotEmpty()) {
            "累计记录 ${item.tracks.size} 首常听曲目"
        } else {
            "开始播放歌曲后将自动生成你的听歌足迹"
        }

        binding.listeningActionPill.text = "详情 ›"
        binding.listeningMetricsRow.isVisible = true
        renderSourceDistribution(item.tracks, density)

        binding.listeningActionPill.setOnClickListener { onDetailClick() }
        binding.listeningDigestCard.setOnClickListener { onDetailClick() }
    }

    private fun computeTopArtist(tracks: List<ListeningTrackStatDto>): String? {
        if (tracks.isEmpty()) return null
        val counts = LinkedHashMap<String, Long>()
        for (track in tracks) {
            val artist = track.artist.trim()
            if (artist.isBlank()) continue
            counts[artist] = (counts[artist] ?: 0L) + track.listenedMs.coerceAtLeast(1L)
        }
        return counts.maxByOrNull { it.value }?.key
    }

    private fun renderSourceDistribution(tracks: List<ListeningTrackStatDto>, density: Float) {
        val bar = binding.listeningSourceRatioBar
        val legend = binding.listeningSourceLegend
        bar.removeAllViews()
        if (tracks.isEmpty()) {
            bar.isVisible = false
            legend.isVisible = false
            return
        }
        val grouped = LinkedHashMap<String, Long>()
        var sum = 0L
        for (track in tracks) {
            val dur = track.listenedMs.coerceAtLeast(1L)
            grouped[track.source] = (grouped[track.source] ?: 0L) + dur
            sum += dur
        }
        if (sum <= 0L) {
            bar.isVisible = false
            legend.isVisible = false
            return
        }

        bar.isVisible = true
        legend.isVisible = true
        val ctx = binding.root.context
        val legendParts = ArrayList<String>()
        val entries = grouped.entries.sortedByDescending { it.value }
        entries.forEachIndexed { idx, (source, dur) ->
            val pct = ((dur * 100.0) / sum).toInt().coerceAtLeast(1)
            val color = when (source.lowercase(Locale.ROOT)) {
                "wy" -> ContextCompat.getColor(ctx, R.color.mine_card_rose_accent)
                "kg" -> ContextCompat.getColor(ctx, R.color.discover_sky_accent)
                "cloud" -> ContextCompat.getColor(ctx, R.color.discover_violet_accent)
                else -> ContextCompat.getColor(ctx, R.color.discover_emerald_accent)
            }
            val label = when (source.lowercase(Locale.ROOT)) {
                "wy" -> "WY"
                "kg" -> "KG"
                "kg-lite" -> "KL"
                "cloud" -> "C"
                "local" -> "L"
                "kw" -> "KW"
                else -> "—"
            }
            legendParts.add("$label $pct%")
            val seg = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, (5 * density).toInt(), dur.toFloat()).apply {
                    if (idx < entries.lastIndex) marginEnd = (2 * density).toInt()
                }
                background = DiscoverSemanticPalette.pillBackground(color)
            }
            bar.addView(seg)
        }
        legend.text = "音源分布：" + legendParts.joinToString(" · ")
    }
}
