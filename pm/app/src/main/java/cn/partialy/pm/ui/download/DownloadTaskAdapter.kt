package cn.partialy.pm.ui.download

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemDownloadTaskBinding
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class DownloadTaskAdapter(
    private val scope: CoroutineScope,
    private val onTaskClick: (View, DownloadTask) -> Unit,
    private val onTaskLongClick: (DownloadTask) -> Unit,
    private val onTrailingClick: (View, DownloadTask) -> Unit,
    private val onToggleSelection: (String) -> Unit,
) : ListAdapter<DownloadTask, DownloadTaskAdapter.TaskViewHolder>(TaskDiffCallback) {
    private var editing = false
    private var selected = emptySet<String>()
    private var currentLocalPath: String? = null
    private var playing = false
    private var pageActive = false
    private val attached = mutableSetOf<TaskViewHolder>()
    private val stableIds = mutableMapOf<String, Long>()
    private var nextStableId = 0L
    private val availabilityCache = mutableMapOf<String, Pair<Long, DownloadArtifactAvailability>>()

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = stableIds.getOrPut(getItem(position).id) { nextStableId++ }

    fun submitTasks(tasks: List<DownloadTask>) {
        submitList(tasks)
    }

    fun renderState(editing: Boolean, selected: Set<String>, currentLocalPath: String?, playing: Boolean) {
        if (this.editing == editing && this.selected == selected && this.currentLocalPath == currentLocalPath && this.playing == playing) return
        this.editing = editing
        this.selected = selected.toSet()
        this.currentLocalPath = currentLocalPath
        this.playing = playing
        notifyItemRangeChanged(0, itemCount, LIVE_PAYLOAD)
    }

    fun setPageActive(active: Boolean) {
        pageActive = active
        attached.forEach { it.updateActivity() }
    }

    /** 外部页面返回时清空派生文件可用性缓存，重新探测丢失/权限变化而不闪烁。 */
    fun invalidateFileStatusCache() {
        availabilityCache.clear()
        attached.forEach { it.refreshFileStatus(force = true) }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TaskViewHolder =
        TaskViewHolder(ItemDownloadTaskBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: TaskViewHolder, position: Int) {
        holder.bind(getItem(position), true)
    }

    override fun onBindViewHolder(holder: TaskViewHolder, position: Int, payloads: MutableList<Any>) {
        holder.bind(getItem(position), payloads.isEmpty())
    }

    override fun onViewAttachedToWindow(holder: TaskViewHolder) {
        super.onViewAttachedToWindow(holder)
        attached += holder
        holder.refreshFileStatus(force = false)
        holder.updateActivity()
    }

    override fun onViewDetachedFromWindow(holder: TaskViewHolder) {
        holder.stopActivity()
        attached -= holder
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewRecycled(holder: TaskViewHolder) {
        holder.stopActivity()
        attached -= holder
        super.onViewRecycled(holder)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        attached.forEach { it.stopActivity() }
        attached.clear()
        super.onDetachedFromRecyclerView(recyclerView)
    }

    inner class TaskViewHolder(private val binding: ItemDownloadTaskBinding) : RecyclerView.ViewHolder(binding.root) {
        private var task: DownloadTask? = null
        private var fileProbe: Job? = null
        private var current = false
        private val progressBackground = DownloadProgressBackgroundDrawable(binding.root.context)

        init {
            binding.root.background = progressBackground
            binding.root.setOnClickListener {
                task?.let { value ->
                    if (editing) onToggleSelection(value.id)
                    else onTaskClick(binding.btnMore, value)
                }
            }
            binding.root.setOnLongClickListener {
                task?.let(onTaskLongClick)
                true
            }
            binding.btnMore.setOnClickListener { view ->
                task?.let { onTrailingClick(view, it) }
            }
        }

        fun bind(value: DownloadTask, bindCover: Boolean) = with(binding) {
            val ctx = root.context
            val changedTask = task?.id != value.id
            task = value
            btnMore.setTag(R.id.tag_download_task_id, value.id)

            if (bindCover || changedTask) {
                coverImageView.load(
                    SongCoverUrl.getRemoteCover(value.source.name.lowercase(), value.coverUrl, SongCoverUrl.SIZE_SMALL)
                        .takeIf { it.isNotBlank() },
                ) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                }
                titleTextView.text = value.title.ifBlank {
                    value.fileName.orEmpty().ifBlank { ctx.getString(R.string.download_management_unknown_song) }
                }
                subtitleTextView.text = value.artist.ifBlank { ctx.getString(R.string.download_management_unknown_artist) }
                SongSourceTagBinder.bind(sourceTagTextView, value.source)
            }

            DownloadStatusTagBinder.bindQuality(qualityTagTextView, value.qualityKey)

            val isSelected = editing && value.id in selected
            checkboxBox.isVisible = editing
            if (editing) {
                PmBatchSelectionController.bindCheckboxVisual(
                    box = checkboxBox,
                    tick = checkboxTick,
                    selected = isSelected,
                    enabled = true,
                )
            }
            root.isActivated = isSelected

            btnMore.isVisible = !editing
            when {
                value.status.isTerminal -> {
                    btnMore.setImageResource(R.drawable.ic_more_vert_24)
                    btnMore.contentDescription = ctx.getString(R.string.more)
                    btnMore.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.search_text_tertiary))
                    btnMore.isEnabled = true
                    btnMore.alpha = 1f
                }
                value.status == DownloadTaskStatus.SAVE_FAILED -> {
                    btnMore.setImageResource(R.drawable.ic_msg_warning_24)
                    btnMore.contentDescription = ctx.getString(R.string.download_ui_save_failed_action_cd)
                    btnMore.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.download_status_error))
                    btnMore.isEnabled = true
                    btnMore.alpha = 1f
                }
                else -> {
                    btnMore.setImageResource(R.drawable.ic_close_24dp)
                    btnMore.contentDescription = ctx.getString(R.string.download_row_cancel)
                    btnMore.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.search_text_tertiary))
                    btnMore.isEnabled = value.status != DownloadTaskStatus.PROCESSING
                    btnMore.alpha = if (btnMore.isEnabled) 1f else 0.34f
                }
            }

            if (value.status.isTerminal) {
                val cached = availabilityCache[value.id]
                    ?.takeIf { it.first == value.rowRevision }
                    ?.second
                DownloadStatusTagBinder.bind(statusTagTextView, value, cached)
                coverContainer.alpha = if (DownloadStatusTagBinder.shouldShowBadge(value, cached)) 0.80f else 1f
                refreshFileStatus(force = cached == null && value.status == DownloadTaskStatus.COMPLETED)
            } else {
                fileProbe?.cancel()
                statusTagTextView.isVisible = false
                coverContainer.alpha = 1f
            }

            statusTextView.isVisible = !value.status.isTerminal
            if (!value.status.isTerminal) {
                statusTextView.text = statusText(value)
                statusTextView.setTextColor(ContextCompat.getColor(ctx, liveStatusColorRes(value.status)))
            }

            current = !editing &&
                value.status == DownloadTaskStatus.COMPLETED &&
                value.finalReference != null &&
                currentLocalPath != null &&
                sameReference(value.finalReference!!, currentLocalPath!!)
            currentSongCoverMask.isVisible = current
            val primaryColor = ContextCompat.getColor(ctx, R.color.search_brand)
            titleTextView.setTextColor(
                if (current) primaryColor else ContextCompat.getColor(ctx, R.color.search_text_primary),
            )
            subtitleTextView.setTextColor(
                if (current) primaryColor else ContextCompat.getColor(ctx, R.color.search_text_secondary),
            )
            subtitleTextView.alpha = if (current) 0.86f else 1f

            progressBackground.update(
                progressPercent = value.progress,
                unknownLength = value.totalBytes <= 0,
                status = value.status,
                isPlayingRow = current,
            )
            updateActivity()
        }

        fun updateActivity() {
            val active = pageActive && this in attached && binding.root.isShown
            progressBackground.setActive(active)
            binding.playingSpectrumView.setPlaybackState(current, playing && active && ValueAnimator.areAnimatorsEnabled())
        }

        fun stopActivity() {
            fileProbe?.cancel()
            progressBackground.setActive(false)
            binding.playingSpectrumView.setPlaybackState(current, false)
        }

        fun refreshFileStatus(force: Boolean) {
            val snapshot = task ?: return
            if (snapshot.status != DownloadTaskStatus.COMPLETED) return
            if (!force) {
                val cached = availabilityCache[snapshot.id]
                if (cached != null && cached.first == snapshot.rowRevision) return
            }
            fileProbe?.cancel()
            val context = binding.root.context.applicationContext
            fileProbe = scope.launch {
                val availability = withContext(Dispatchers.IO) { DownloadTaskFileReader.availability(context, snapshot) }
                availabilityCache[snapshot.id] = snapshot.rowRevision to availability
                if (task?.id == snapshot.id && task?.rowRevision == snapshot.rowRevision) {
                    DownloadStatusTagBinder.bind(binding.statusTagTextView, snapshot, availability)
                    binding.coverContainer.alpha =
                        if (DownloadStatusTagBinder.shouldShowBadge(snapshot, availability)) 0.80f else 1f
                }
            }
        }

        private fun liveStatusColorRes(status: DownloadTaskStatus): Int = when (status) {
            DownloadTaskStatus.DOWNLOADING,
            DownloadTaskStatus.PREPARING,
            -> R.color.search_brand
            DownloadTaskStatus.PROCESSING,
            DownloadTaskStatus.SAVE_QUEUED,
            DownloadTaskStatus.SAVING,
            -> R.color.download_status_processing
            DownloadTaskStatus.SAVE_FAILED -> R.color.download_status_error
            else -> R.color.search_text_secondary
        }

        private fun statusText(task: DownloadTask): String = binding.root.context.getString(
            when (task.status) {
                DownloadTaskStatus.QUEUED -> R.string.download_management_status_queued
                DownloadTaskStatus.PREPARING -> R.string.download_management_status_preparing
                DownloadTaskStatus.PAUSING -> R.string.download_row_pausing
                DownloadTaskStatus.PAUSED -> R.string.download_row_paused
                DownloadTaskStatus.PROCESSING -> R.string.download_management_status_processing
                DownloadTaskStatus.SAVE_QUEUED -> R.string.download_management_status_save_queued
                DownloadTaskStatus.SAVING -> R.string.download_management_status_saving
                DownloadTaskStatus.SAVE_FAILED -> R.string.download_management_status_save_failed
                else -> R.string.download_row_unknown_progress
            },
        ).let { label ->
            if (task.status == DownloadTaskStatus.DOWNLOADING && task.totalBytes > 0) {
                binding.root.context.getString(R.string.download_row_progress, task.progress.coerceIn(0, 100))
            } else {
                label
            }
        }
    }

    private fun sameReference(first: String, second: String): Boolean =
        first == second || (
            !DownloadReadAccess.isContent(first) && !DownloadReadAccess.isContent(second) &&
                runCatching { File(first).absolutePath == File(second).absolutePath }.getOrDefault(false)
            )

    private object TaskDiffCallback : DiffUtil.ItemCallback<DownloadTask>() {
        override fun areItemsTheSame(oldItem: DownloadTask, newItem: DownloadTask) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: DownloadTask, newItem: DownloadTask) = oldItem == newItem
        override fun getChangePayload(oldItem: DownloadTask, newItem: DownloadTask): Any? =
            if (
                oldItem.title == newItem.title &&
                oldItem.artist == newItem.artist &&
                oldItem.coverUrl == newItem.coverUrl &&
                oldItem.source == newItem.source &&
                oldItem.fileName == newItem.fileName
            ) LIVE_PAYLOAD else null
    }

    private companion object {
        const val LIVE_PAYLOAD = "live"
    }
}
