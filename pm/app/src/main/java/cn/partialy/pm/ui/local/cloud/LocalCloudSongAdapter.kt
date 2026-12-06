package cn.partialy.pm.ui.local.cloud

import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLocalCloudCapacityHeaderBinding
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.personalcloud.PersonalCloudCapacity
import cn.partialy.pm.network.personalcloud.PersonalCloudFormatters
import cn.partialy.pm.network.personalcloud.PersonalCloudTrack
import cn.partialy.pm.ui.local.LocalTrackBadges
import cn.partialy.pm.ui.widget.PmStateIllustrationView
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateDelegate
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper

internal sealed interface LocalCloudRow {
    val itemId: String

    data class CapacityHeader(
        val capacity: PersonalCloudCapacity?,
        val uploadEnabled: Boolean,
    ) : LocalCloudRow {
        override val itemId: String = "cloud_header"
    }

    data class ToolbarSpacer(val heightPx: Int) : LocalCloudRow {
        override val itemId: String = "cloud_toolbar_spacer"
    }

    data class SongItem(val track: PersonalCloudTrack) : LocalCloudRow {
        override val itemId: String = track.stableKey
    }

    data class StateMessage(
        val kind: PmStateKind,
        val title: String,
        val hint: String?,
        val showRetry: Boolean,
    ) : LocalCloudRow {
        override val itemId: String = "cloud_state"
    }

    data class Footer(val loadingMore: Boolean, val text: String) : LocalCloudRow {
        override val itemId: String = "cloud_footer"
    }
}

internal class LocalCloudSongAdapter(
    private val onUploadClick: (View) -> Unit,
    private val onSongClick: (PersonalCloudTrack) -> Unit,
    private val onSongMoreClick: (View, PersonalCloudTrack) -> Unit,
    private val onSongLongClick: (PersonalCloudTrack) -> Unit,
    private val onRetryClick: () -> Unit,
) : ListAdapter<LocalCloudRow, RecyclerView.ViewHolder>(Diff), SongListPlaybackStateTarget {

    private val playback = SongListPlaybackStateDelegate(
        indexOfSong = { song: SongInfo ->
            currentList.indexOfFirst { row ->
                row is LocalCloudRow.SongItem &&
                    row.track.song.id == song.id &&
                    row.track.song.type == song.type
            }
        },
        notifyItemChanged = ::notifyItemChanged,
    )

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is LocalCloudRow.CapacityHeader -> TYPE_HEADER
        is LocalCloudRow.ToolbarSpacer -> TYPE_SPACER
        is LocalCloudRow.SongItem -> TYPE_SONG
        is LocalCloudRow.StateMessage -> TYPE_STATE
        is LocalCloudRow.Footer -> TYPE_FOOTER
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderVH(ItemLocalCloudCapacityHeaderBinding.inflate(inflater, parent, false))
            TYPE_SPACER -> SpacerVH(View(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
            })
            TYPE_SONG -> {
                val binding = ItemSongListBinding.inflate(inflater, parent, false)
                val density = parent.resources.displayMetrics.density
                binding.root.updateLayoutParams { height = (60 * density + 0.5f).toInt() }
                binding.root.foreground = null
                binding.root.background = null
                binding.btnMore.background = null
                val coverSize = (46 * density + 0.5f).toInt()
                (binding.coverImageView.parent as View).updateLayoutParams {
                    width = coverSize
                    height = coverSize
                }
                binding.songNameTextView.textSize = 15f
                binding.songNameTextView.typeface = Typeface.create(binding.songNameTextView.typeface, 600, false)
                SongVH(binding)
            }
            TYPE_STATE -> StateVH(parent)
            TYPE_FOOTER -> FooterVH(parent)
            else -> error("Unsupported viewType: $viewType")
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is LocalCloudRow.CapacityHeader -> (holder as HeaderVH).bind(row)
            is LocalCloudRow.ToolbarSpacer -> (holder as SpacerVH).bind(row.heightPx)
            is LocalCloudRow.SongItem -> (holder as SongVH).bind(row)
            is LocalCloudRow.StateMessage -> (holder as StateVH).bind(row)
            is LocalCloudRow.Footer -> (holder as FooterVH).bind(row)
        }
    }

    override fun updatePlaybackState(state: SongListPlaybackState) = playback.updatePlaybackState(state)

    private inner class HeaderVH(
        private val binding: ItemLocalCloudCapacityHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            AnchoredPressHelper.attach(binding.cloudUploadButton, pressedScale = 0.94f, pressedAlpha = 0.86f) {
                if (binding.cloudUploadButton.isEnabled) 1f else 0.48f
            }
        }

        fun bind(row: LocalCloudRow.CapacityHeader) = with(binding) {
            val ctx = root.context
            val cap = row.capacity
            if (cap == null) {
                cloudCapacityRing.setProgress(0f, ctx.getString(R.string.local_music_cloud_percent_unknown), animate = false)
                cloudSongCountText.text = ctx.getString(R.string.local_music_cloud_count_unknown)
                cloudQuotaText.text = ctx.getString(R.string.local_music_cloud_quota_unknown)
            } else {
                val ratio = PersonalCloudFormatters.resolveProgressRatio(cap.usedBytes, cap.maxBytes)
                val pctText = PersonalCloudFormatters.formatPercentText(cap.usedBytes, cap.maxBytes)
                cloudCapacityRing.setProgress(ratio, pctText, animate = true)
                cloudSongCountText.text = ctx.getString(R.string.personal_cloud_song_count, cap.totalSongs)
                cloudQuotaText.text = PersonalCloudFormatters.formatQuotaText(cap.usedBytes, cap.maxBytes)
            }
            cloudUploadButton.isEnabled = row.uploadEnabled
            cloudUploadButton.alpha = if (row.uploadEnabled) 1f else 0.48f
            cloudUploadButton.setOnClickListener {
                if (row.uploadEnabled) onUploadClick(it)
            }
        }
    }

    private class SpacerVH(private val spacer: View) : RecyclerView.ViewHolder(spacer) {
        fun bind(heightPx: Int) {
            if (spacer.layoutParams?.height != heightPx) {
                spacer.updateLayoutParams { height = heightPx }
            }
        }
    }

    private inner class SongVH(
        private val binding: ItemSongListBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val binder = SongListItemBinder(binding)
        private var rowBaseAlpha = 1f

        init {
            AnchoredPressHelper.attach(binding.root, pressedScale = 0.985f, pressedAlpha = 0.86f) { rowBaseAlpha }
            AnchoredPressHelper.attach(binding.btnMore, pressedScale = 0.90f, pressedAlpha = 0.78f) {
                if (binding.btnMore.isEnabled) 1f else 0.4f
            }
        }

        fun bind(row: LocalCloudRow.SongItem) {
            val track = row.track
            binder.bind(
                song = track.song,
                options = SongListItemOptions(
                    showLove = false,
                    showDownload = false,
                    localPresentation = true,
                    localBadges = LocalTrackBadges(
                        grade = track.audioGrade,
                        hasLyrics = false,
                        readable = track.song.playable,
                    ),
                ),
                playbackState = playback.state,
                actions = SongListItemActions(
                    onClick = { onSongClick(track) },
                    onMoreAnchorClick = { anchor, _ -> onSongMoreClick(anchor, track) },
                    onLongClick = { onSongLongClick(track) },
                ),
            )
            rowBaseAlpha = binding.root.alpha
        }
    }

    private inner class StateVH(parent: ViewGroup) : RecyclerView.ViewHolder(
        LinearLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val d = resources.displayMetrics.density
            setPadding((24 * d).toInt(), (42 * d).toInt(), (24 * d).toInt(), (36 * d).toInt())
        },
    ) {
        private val container = itemView as LinearLayout
        private val density = container.resources.displayMetrics.density
        private val illustration = PmStateIllustrationView(container.context).apply {
            val size = container.resources.getDimensionPixelSize(R.dimen.pm_state_illustration_size)
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
        private val titleView = TextView(container.context).apply {
            gravity = Gravity.CENTER
            textSize = 15.5f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.search_text_primary))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (10 * density).toInt() }
        }
        private val hintView = TextView(container.context).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (4 * density).toInt() }
        }
        private val retryButton = TextView(container.context).apply {
            setBackgroundResource(R.drawable.bg_pm_local_music_gradient_pill)
            setTextColor(android.graphics.Color.WHITE)
            textSize = 13f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setText(R.string.personal_cloud_retry)
            val padH = (22 * density).toInt()
            setPadding(padH, 0, padH, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                (36 * density).toInt(),
            ).apply { topMargin = (14 * density).toInt() }
            setOnClickListener { onRetryClick() }
        }

        init {
            container.addView(illustration)
            container.addView(titleView)
            container.addView(hintView)
            container.addView(retryButton)
        }

        fun bind(row: LocalCloudRow.StateMessage) {
            illustration.stateKind = row.kind
            titleView.text = row.title
            hintView.text = row.hint.orEmpty()
            hintView.isVisible = !row.hint.isNullOrBlank()
            retryButton.isVisible = row.showRetry
        }
    }

    private class FooterVH(parent: ViewGroup) : RecyclerView.ViewHolder(
        LinearLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val d = resources.displayMetrics.density
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (18 * d).toInt())
        },
    ) {
        private val container = itemView as LinearLayout
        private val density = container.resources.displayMetrics.density
        private val progress = ProgressBar(container.context).apply {
            val size = (16 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (8 * density).toInt()
            }
        }
        private val label = TextView(container.context).apply {
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        }

        init {
            container.addView(progress)
            container.addView(label)
        }

        fun bind(row: LocalCloudRow.Footer) {
            progress.isVisible = row.loadingMore
            label.text = row.text
        }
    }

    private object Diff : DiffUtil.ItemCallback<LocalCloudRow>() {
        override fun areItemsTheSame(oldItem: LocalCloudRow, newItem: LocalCloudRow) =
            oldItem.itemId == newItem.itemId

        override fun areContentsTheSame(oldItem: LocalCloudRow, newItem: LocalCloudRow) =
            oldItem == newItem
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_SPACER = 1
        private const val TYPE_SONG = 2
        private const val TYPE_STATE = 3
        private const val TYPE_FOOTER = 4
    }
}
