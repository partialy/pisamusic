package cn.partialy.pm.ui.local.cloud

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLocalCloudUploadTaskBinding
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.network.personalcloud.PersonalCloudFormatters
import cn.partialy.pm.ui.download.DownloadProgressBackgroundDrawable
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.widget.PmLocalBadgeBinder
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import kotlinx.coroutines.Job
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal class LocalCloudUploadTaskAdapter(
    private val coverLoader: LocalCoverLoader,
    private val onActionClick: (View, PersonalCloudUploadTask) -> Unit,
) : ListAdapter<PersonalCloudUploadTask, LocalCloudUploadTaskAdapter.ViewHolder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemLocalCloudUploadTaskBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.recycle()
    }

    inner class ViewHolder(
        private val binding: ItemLocalCloudUploadTaskBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private val bgDrawable = DownloadProgressBackgroundDrawable(binding.root.context)
        private var coverJob: Job? = null
        private var boundCoverRef: String? = null

        init {
            binding.uploadTaskRoot.background = bgDrawable
            AnchoredPressHelper.attach(binding.uploadTaskActionBtn, pressedScale = 0.90f, pressedAlpha = 0.78f)
        }

        fun bind(task: PersonalCloudUploadTask) = with(binding) {
            val ctx = root.context
            uploadTaskTitle.text = task.title
            SongSourceTagBinder.bind(
                uploadTaskSourceTag,
                task.platform.songType,
                personalCloud = true,
            )
            PmLocalBadgeBinder.bindGrade(uploadTaskGradeTag, task.audioGrade)

            val sizeText = PersonalCloudFormatters.formatBinarySize(task.sizeBytes)
            val artistBase = task.artist.ifBlank { ctx.getString(R.string.local_music_scan_unknown_artist) }
            val terminal = task.status.isTerminal
            val finishedText = if (terminal && task.finishedAtMs > 0L) {
                " · ${formatFinishedTime(task.finishedAtMs)}"
            } else {
                ""
            }
            uploadTaskSubtitle.text = "$artistBase · $sizeText$finishedText"

            if (terminal) {
                uploadTaskStatusBadge.isVisible = true
                uploadTaskProgressText.isVisible = false
                bindTerminalBadge(task)
                uploadTaskActionBtn.setImageResource(R.drawable.ic_more_vert_24)
                uploadTaskActionBtn.contentDescription = ctx.getString(R.string.more)
            } else {
                uploadTaskStatusBadge.isVisible = false
                uploadTaskProgressText.isVisible = true
                uploadTaskProgressText.text = when (task.status) {
                    UploadTaskStatus.UPLOADING -> "${task.progress.coerceIn(0, 100)}%"
                    UploadTaskStatus.QUEUED -> ctx.getString(R.string.personal_cloud_upload_queued)
                    UploadTaskStatus.PAUSED -> ctx.getString(R.string.personal_cloud_upload_paused, task.progress.coerceIn(0, 100))
                    else -> ""
                }
                uploadTaskProgressText.setTextColor(
                    ContextCompat.getColor(
                        ctx,
                        if (task.status == UploadTaskStatus.UPLOADING) R.color.blue_selected else R.color.text_secondary,
                    ),
                )
                uploadTaskActionBtn.setImageResource(R.drawable.ic_close_24dp)
                uploadTaskActionBtn.contentDescription = ctx.getString(R.string.cancel)
            }

            val dlStatus = when (task.status) {
                UploadTaskStatus.UPLOADING -> DownloadTaskStatus.DOWNLOADING
                UploadTaskStatus.QUEUED -> DownloadTaskStatus.QUEUED
                UploadTaskStatus.PAUSED -> DownloadTaskStatus.PAUSED
                UploadTaskStatus.COMPLETED -> DownloadTaskStatus.COMPLETED
                UploadTaskStatus.FAILED -> DownloadTaskStatus.FAILED
                UploadTaskStatus.CANCELLED -> DownloadTaskStatus.CANCELLED
            }
            bgDrawable.setActive(!terminal)
            bgDrawable.update(
                progressPercent = task.progress,
                unknownLength = false,
                status = dlStatus,
                isPlayingRow = false,
            )

            uploadTaskActionBtn.setOnClickListener { onActionClick(it, task) }

            val coverRef = task.localCoverRef
            if (boundCoverRef != coverRef) {
                boundCoverRef = coverRef
                coverJob?.cancel()
                coverJob = if (!coverRef.isNullOrBlank()) {
                    coverLoader.bind(uploadTaskCover, coverRef)
                } else {
                    uploadTaskCover.setImageResource(R.drawable.default_music_cover)
                    null
                }
            }
        }

        private fun bindTerminalBadge(task: PersonalCloudUploadTask) = with(binding.uploadTaskStatusBadge) {
            val ctx = context
            val (textRes, bgColorRes, textColorRes) = when (task.status) {
                UploadTaskStatus.COMPLETED -> Triple(
                    R.string.personal_cloud_upload_done,
                    R.color.personal_cloud_status_done_bg,
                    R.color.personal_cloud_status_done_text,
                )
                UploadTaskStatus.FAILED -> Triple(
                    R.string.personal_cloud_upload_failed,
                    R.color.personal_cloud_status_failed_bg,
                    R.color.personal_cloud_status_failed_text,
                )
                else -> Triple(
                    R.string.personal_cloud_upload_cancelled,
                    R.color.personal_cloud_status_cancelled_bg,
                    R.color.personal_cloud_status_cancelled_text,
                )
            }
            setText(textRes)
            setTextColor(ContextCompat.getColor(ctx, textColorRes))
            background = GradientDrawable().apply {
                cornerRadius = 4f * resources.displayMetrics.density
                setColor(ContextCompat.getColor(ctx, bgColorRes))
            }
        }

        fun recycle() {
            bgDrawable.setActive(false)
            coverJob?.cancel()
            coverJob = null
            boundCoverRef = null
        }

        private fun formatFinishedTime(timeMs: Long): String {
            val cal = Calendar.getInstance()
            val todayYear = cal.get(Calendar.YEAR)
            val todayDay = cal.get(Calendar.DAY_OF_YEAR)
            cal.timeInMillis = timeMs
            val isToday = cal.get(Calendar.YEAR) == todayYear && cal.get(Calendar.DAY_OF_YEAR) == todayDay
            val pattern = if (isToday) "'今天' HH:mm" else "MM-dd HH:mm"
            return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timeMs))
        }
    }

    private object Diff : DiffUtil.ItemCallback<PersonalCloudUploadTask>() {
        override fun areItemsTheSame(oldItem: PersonalCloudUploadTask, newItem: PersonalCloudUploadTask) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: PersonalCloudUploadTask, newItem: PersonalCloudUploadTask) =
            oldItem == newItem
    }
}
