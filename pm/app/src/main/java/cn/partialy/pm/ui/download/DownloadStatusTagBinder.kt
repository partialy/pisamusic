package cn.partialy.pm.ui.download

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.download.MetadataWriteStatus
import cn.partialy.pm.download.storage.DownloadArtifactAvailability
import cn.partialy.pm.download.task.DownloadTask
import cn.partialy.pm.download.task.DownloadTaskStatus
import cn.partialy.pm.ui.widget.PmLocalBadgeBinder

object DownloadStatusTagBinder {

    private val REPAIRABLE_METADATA_STATES = setOf(
        MetadataWriteStatus.PARTIAL,
        MetadataWriteStatus.FAILED,
        MetadataWriteStatus.PENDING,
        MetadataWriteStatus.INTERRUPTED,
    )

    /**
     * 终态减噪策略（对齐 D5）：
     * - 正常 COMPLETED（无可用性异常、无待修复元数据）不外显状态微标；
     * - 仅异常终态（待修复 / 文件丢失 / 权限不足 / 存储不可用 / 文件不可访问 / 失败 / 已取消）显示微标。
     */
    fun shouldShowBadge(
        task: DownloadTask,
        availability: DownloadArtifactAvailability? = null,
    ): Boolean {
        if (!task.status.isTerminal) return false
        return labelRes(task, availability) != R.string.download_management_status_completed
    }

    @StringRes
    fun labelRes(
        task: DownloadTask,
        availability: DownloadArtifactAvailability? = null,
    ): Int = when {
        task.status == DownloadTaskStatus.COMPLETED && availability == DownloadArtifactAvailability.MISSING ->
            R.string.download_row_missing
        task.status == DownloadTaskStatus.COMPLETED && availability == DownloadArtifactAvailability.PERMISSION_REQUIRED ->
            R.string.download_row_permission
        task.status == DownloadTaskStatus.COMPLETED && availability == DownloadArtifactAvailability.VOLUME_UNAVAILABLE ->
            R.string.download_row_volume_unavailable
        task.status == DownloadTaskStatus.COMPLETED &&
            availability in setOf(DownloadArtifactAvailability.UNKNOWN, DownloadArtifactAvailability.UNREADABLE) ->
            R.string.download_row_unavailable
        task.status == DownloadTaskStatus.COMPLETED && task.metadataStatus in REPAIRABLE_METADATA_STATES ->
            R.string.download_row_repair
        task.status == DownloadTaskStatus.FAILED ->
            R.string.download_management_status_failed
        task.status == DownloadTaskStatus.CANCELLED ->
            R.string.download_management_status_cancelled
        else ->
            R.string.download_management_status_completed
    }

    fun bind(
        view: TextView,
        task: DownloadTask,
        availability: DownloadArtifactAvailability? = null,
    ) {
        if (!shouldShowBadge(task, availability)) {
            view.isVisible = false
            return
        }
        val label = labelRes(task, availability)
        val colorRes = badgeColorRes(label)
        view.isVisible = true
        view.setText(label)
        bindStyle(view, ContextCompat.getColor(view.context, colorRes))
    }

    fun bindQuality(view: TextView, qualityKey: String) {
        val label = DownloadQualityLabelFormatter.format(view.context, qualityKey)
        PmLocalBadgeBinder.bindTag(view, label, qualityColorRes(label))
    }

    @ColorRes
    internal fun badgeColorRes(@StringRes labelRes: Int): Int = when (labelRes) {
        R.string.download_row_missing,
        R.string.download_management_status_failed,
        -> R.color.download_status_error
        R.string.download_row_repair,
        R.string.download_row_permission,
        R.string.download_row_volume_unavailable,
        R.string.download_row_unavailable,
        -> R.color.download_status_warn
        R.string.download_management_status_cancelled -> R.color.search_text_secondary
        else -> R.color.search_brand
    }

    @ColorRes
    internal fun qualityColorRes(formattedLabel: String): Int {
        val upper = formattedLabel.uppercase()
        return when {
            upper.contains("MASTER") || upper.contains("ATMOS") || upper.contains("DOLBY") || upper.contains("32BIT") ->
                R.color.pm_local_badge_32bit
            upper.contains("HI-RES") || upper.contains("HR") || upper.contains("SKY") || upper.contains("SURROUND") ->
                R.color.pm_local_badge_hires
            upper.contains("FLAC") || upper.contains("LOSSLESS") || upper.contains("SQ") || upper.contains("HIGH") ->
                R.color.pm_local_badge_flac
            else ->
                R.color.pm_local_badge_mp3
        }
    }

    private fun bindStyle(view: TextView, color: Int) {
        val density = view.resources.displayMetrics.density
        view.includeFontPadding = false
        view.gravity = Gravity.CENTER
        view.setTextColor(color)
        view.textSize = 9f
        view.minimumHeight = (16 * density).toInt()
        view.setPadding((4 * density).toInt(), 0, (4 * density).toInt(), 0)
        view.background = GradientDrawable().apply {
            cornerRadius = 3 * density
            setColor(ColorUtils.setAlphaComponent(color, 24))
            setStroke((0.5f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(color, 102))
        }
    }
}
