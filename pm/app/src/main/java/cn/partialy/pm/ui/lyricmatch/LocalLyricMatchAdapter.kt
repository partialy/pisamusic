package cn.partialy.pm.ui.lyricmatch

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLyricMatchCandidateBinding
import cn.partialy.pm.databinding.ItemLyricMatchSourceBinding
import cn.partialy.pm.databinding.ItemLyricMatchStatusBinding
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import java.util.Locale

internal class LocalLyricMatchAdapter(
    private val onRetryGroup: (SearchSource) -> Unit,
    private val onRetryCandidate: (MatchGroup, MatchCandidate) -> Unit,
    private val onUse: (MatchGroup, MatchCandidate) -> Unit,
) : ListAdapter<LocalLyricMatchAdapter.Row, RecyclerView.ViewHolder>(DIFF) {
    sealed interface Row {
        val key: String
        data class Header(val group: MatchGroup, val enabled: Boolean) : Row {
            override val key = "header:" + group.source.name
        }
        data class Status(val group: MatchGroup, val enabled: Boolean) : Row {
            override val key = "status:" + group.source.name
        }
        data class Card(val group: MatchGroup, val candidate: MatchCandidate, val enabled: Boolean) : Row {
            override val key = group.source.name + ":" + candidate.row.stableId
        }
    }

    fun submit(screen: MatchScreen) = submitList(buildList {
        for (group in screen.groups) {
            val enabled = !screen.saving && !screen.invalid
            add(Row.Header(group.copy(candidates = emptyList()), enabled))
            if (group.candidates.isEmpty()) add(Row.Status(group, enabled))
            else group.candidates.forEach { add(Row.Card(group.copy(candidates = emptyList()), it, enabled)) }
        }
    })

    fun span(position: Int): Int = if (currentList.getOrNull(position) is Row.Card) 1 else 3

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is Row.Header -> 0
        is Row.Status -> 1
        is Row.Card -> 2
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            0 -> HeaderHolder(ItemLyricMatchSourceBinding.inflate(inflater, parent, false))
            1 -> StatusHolder(ItemLyricMatchStatusBinding.inflate(inflater, parent, false))
            else -> CardHolder(ItemLyricMatchCandidateBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is Row.Header -> (holder as HeaderHolder).bind(row)
            is Row.Status -> (holder as StatusHolder).bind(row)
            is Row.Card -> (holder as CardHolder).bind(row)
        }
    }

    private inner class HeaderHolder(private val b: ItemLyricMatchSourceBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: Row.Header) {
            val group = row.group
            SongSourceTagBinder.bind(b.sourceTag, group.source.songType, showKuwoMusicServiceLabel = group.source == SearchSource.KUWO_MUSIC_SERVICE)
            b.sourceTitle.text = b.root.context.getString(R.string.lyric_match_source, group.source.songType.name)
            b.retryButton.isEnabled = row.enabled
            b.retryButton.setOnClickListener { onRetryGroup(group.source) }
        }
    }

    private inner class StatusHolder(private val b: ItemLyricMatchStatusBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: Row.Status) {
            b.root.setText(when (row.group.status) {
                MatchStatus.LOADING -> R.string.lyric_match_searching
                MatchStatus.ERROR -> R.string.lyric_match_search_failed
                else -> R.string.lyric_match_search_empty
            })
            b.root.setOnClickListener(if (row.enabled && row.group.status == MatchStatus.ERROR) {
                android.view.View.OnClickListener { onRetryGroup(row.group.source) }
            } else null)
            b.root.isClickable = row.enabled && row.group.status == MatchStatus.ERROR
        }
    }

    private inner class CardHolder(private val b: ItemLyricMatchCandidateBinding) : RecyclerView.ViewHolder(b.root) {
        private var downY = 0f
        init {
            b.previewScroll.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = event.y
                        view.parent.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val direction = if (event.y < downY) 1 else -1
                        view.parent.requestDisallowInterceptTouchEvent(view.canScrollVertically(direction))
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.parent.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
        fun bind(row: Row.Card) {
            val item = row.candidate
            val ctx = b.root.context
            b.songTitle.text = item.row.title
            b.songArtist.text = item.row.artist
            b.songDuration.text = item.row.durationSec?.takeIf { it > 0 }?.let {
                String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60)
            } ?: "--:--"
            val content = item.preview
            b.formatLabel.text = if (content == null) "" else buildList {
                add(content.format.name)
                add(ctx.getString(if (content.hasWordTiming) R.string.lyric_match_word else R.string.lyric_match_line))
                if (content.hasTranslation) add(ctx.getString(R.string.lyric_match_translation))
                if (content.hasRomanization) add(ctx.getString(R.string.lyric_match_roman))
            }.joinToString(" · ")
            b.previewText.text = when (item.status) {
                MatchStatus.READY -> content?.lines.orEmpty().map { it.lineText }.filter { it.isNotBlank() }.joinToString("\n")
                MatchStatus.LOADING -> ctx.getString(R.string.lyric_match_loading)
                MatchStatus.EMPTY -> ctx.getString(R.string.lyric_match_empty)
                MatchStatus.ERROR -> ctx.getString(R.string.lyric_match_failed)
            }
            b.previewScroll.scrollTo(0, 0)
            val ready = row.enabled && item.status == MatchStatus.READY
            val retry = row.enabled && item.status == MatchStatus.ERROR
            b.actionText.text = when {
                ready -> ctx.getString(R.string.lyric_match_use)
                retry -> ctx.getString(R.string.lyric_match_retry)
                else -> ""
            }
            val click = when {
                ready -> android.view.View.OnClickListener { onUse(row.group, item) }
                retry -> android.view.View.OnClickListener { onRetryCandidate(row.group, item) }
                else -> null
            }
            b.root.setOnClickListener(click)
            b.previewText.setOnClickListener(click)
            b.actionText.setOnClickListener(click)
            b.root.isClickable = click != null
            b.previewText.isClickable = click != null
            b.actionText.isClickable = click != null
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Row>() {
            override fun areItemsTheSame(oldItem: Row, newItem: Row) = oldItem.key == newItem.key
            override fun areContentsTheSame(oldItem: Row, newItem: Row) = oldItem == newItem
        }
    }
}
