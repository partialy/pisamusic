package cn.partialy.pm.logging.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.LayoutInflater
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetLogDetailBinding
import cn.partialy.pm.logging.db.UnifiedLogItem
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LogDetailBottomSheet {

    fun show(
        activity: Activity,
        item: UnifiedLogItem,
        timeline: List<UnifiedLogItem>,
        onUploadTrace: ((String) -> Unit)? = null,
    ) {
        val binding = BottomSheetLogDetailBinding.inflate(LayoutInflater.from(activity))
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

        binding.detailTitle.text = item.title
        binding.detailMeta.text = buildString {
            append(LogListAdapter.categoryLabel(activity, item.category))
            append(" · ").append(item.level.wireName)
            append(" · ").append(timeFmt.format(Date(item.occurredAt)))
            if (!item.source.isNullOrBlank()) append(" · ").append(item.source)
        }

        if (timeline.isNotEmpty() && !item.traceId.isNullOrBlank()) {
            binding.timelineTitle.isVisible = true
            binding.timelineBody.isVisible = true
            binding.timelineTitle.text = activity.getString(R.string.log_center_trace_timeline_title, timeline.size)
            binding.timelineBody.text = timeline.joinToString("\n") { row ->
                "${timeFmt.format(Date(row.occurredAt))} [${row.category.wireName}/${row.level.wireName}] ${row.title}"
            }
        } else {
            binding.timelineTitle.isVisible = false
            binding.timelineBody.isVisible = false
        }

        binding.detailJsonBody.text = item.detailJson

        val sheet = PmBottomSheet.createDialog(activity)
        sheet.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        sheet.setOnShowListener {
            PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f)
        }

        val traceId = item.traceId?.takeIf { it.isNotBlank() }
        binding.copyTraceButton.isVisible = traceId != null
        binding.copyButtonsSpacer.isVisible = traceId != null
        binding.copyTraceButton.setOnClickListener {
            val id = traceId ?: return@setOnClickListener
            copyToClipboard(activity, "trace_id", id)
            PmMessage.success(activity, R.string.log_center_copied)
            sheet.dismiss()
        }
        binding.copyJsonButton.setOnClickListener {
            copyToClipboard(activity, "log_detail_json", item.detailJson)
            PmMessage.success(activity, R.string.log_center_copied)
            sheet.dismiss()
        }
        binding.uploadTraceButton.isVisible = traceId != null && onUploadTrace != null
        binding.uploadTraceButton.setOnClickListener {
            val id = traceId ?: return@setOnClickListener
            sheet.dismiss()
            onUploadTrace?.invoke(id)
        }

        sheet.show()
        PmMessage.register(sheet)
    }

    private fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
