package cn.partialy.pm.logging.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.LayoutInflater
import android.view.View
import androidx.core.view.isVisible
import cn.partialy.pm.BuildConfig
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
        // 发行版禁止查看日志明细
        if (!BuildConfig.DEBUG) return

        val binding = BottomSheetLogDetailBinding.inflate(LayoutInflater.from(activity))
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val shortTimeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val traceId = item.traceId?.takeIf { it.isNotBlank() }
        val rows = if (traceId == null) emptyList() else (timeline + item).distinctBy { it.stableKey }
            .sortedWith(compareBy<UnifiedLogItem> { it.occurredAt }.thenBy { it.stableKey })
        var selected = item
        var currentStack: String? = null

        fun render(row: UnifiedLogItem) {
            selected = row
            binding.detailTitle.text = LogDisplayFormatter.formatTitle(row)
            binding.detailMeta.text = buildString {
                append(LogListAdapter.categoryLabel(activity, row.category))
                append(" · ").append(row.level.wireName)
                append(" · ").append(timeFmt.format(Date(row.occurredAt)))
                if (!row.source.isNullOrBlank()) append(" · ").append(row.source.uppercase(Locale.US))
            }
            val fields = LogDisplayFormatter.formatDetailFields(row, timeFmt.format(Date(row.occurredAt)))
            binding.detailSummary.isVisible = true
            binding.detailSummary.text = fields.joinToString("\n") { (label, value) -> "$label：$value" }

            val stack = LogDisplayFormatter.extractStackTrace(row)
            currentStack = stack
            binding.detailJsonBody.isVisible = true
            if (!stack.isNullOrBlank()) {
                binding.detailJsonBody.typeface = Typeface.MONOSPACE
                binding.detailJsonBody.setTextIsSelectable(true)
                binding.detailJsonBody.setBackgroundResource(R.drawable.bg_data_stat_tile)
                val pad = (12 * activity.resources.displayMetrics.density).toInt()
                binding.detailJsonBody.setPadding(pad, pad, pad, pad)
                binding.detailJsonBody.text = "${activity.getString(R.string.log_center_stack_title)}\n\n$stack"
            } else {
                binding.detailJsonBody.typeface = Typeface.DEFAULT
                binding.detailJsonBody.setTextIsSelectable(false)
                binding.detailJsonBody.background = null
                binding.detailJsonBody.setPadding(0, 0, 0, 0)
                binding.detailJsonBody.text = activity.getString(R.string.log_center_detail_admin_hint)
            }

            val hasTrace = traceId != null
            val hasStack = !stack.isNullOrBlank()
            binding.copyTraceButton.isVisible = hasTrace
            binding.copyJsonButton.isVisible = hasStack
            binding.copyJsonButton.text = activity.getString(R.string.log_center_copy_stack)
            binding.copyButtonsSpacer.isVisible = hasTrace && hasStack
            binding.copyFullTraceButton.isVisible = false

            binding.timelineBody.text = SpannableStringBuilder().apply {
                rows.forEachIndexed { index, event ->
                    val start = length
                    if (index > 0) append("\n")
                    append(if (event.stableKey == selected.stableKey) "▶ " else "   ")
                    append(shortTimeFmt.format(Date(event.occurredAt)))
                    append(" [").append(LogListAdapter.categoryLabel(activity, event.category))
                        .append("/").append(event.level.wireName).append("] ")
                        .append(LogDisplayFormatter.formatTitle(event))
                    val summary = LogDisplayFormatter.formatSummary(event)
                    if (summary.isNotBlank()) append(" · ").append(summary)
                    setSpan(object : ClickableSpan() {
                        override fun onClick(widget: View) { render(event) }
                        override fun updateDrawState(ds: TextPaint) {
                            ds.isUnderlineText = false
                            ds.isFakeBoldText = event.stableKey == selected.stableKey
                        }
                    }, start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }

        binding.timelineTitle.isVisible = rows.size > 1
        binding.timelineBody.isVisible = rows.size > 1
        binding.timelineTitle.text = activity.getString(R.string.log_center_trace_timeline_title, rows.size)
        binding.timelineBody.movementMethod = LinkMovementMethod.getInstance()
        render(item)

        val sheet = PmBottomSheet.createDialog(activity)
        sheet.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f) }

        binding.copyTraceButton.setOnClickListener {
            traceId?.let { copyToClipboard(activity, "trace_id", it) }
        }
        binding.copyJsonButton.setOnClickListener {
            currentStack?.let { copyToClipboard(activity, "stack_trace", it) }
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

    private fun copyToClipboard(activity: Activity, label: String, text: String) {
        val copied = runCatching {
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        }.isSuccess
        if (!copied) PmMessage.error(activity, R.string.log_center_copy_failed)
        else if (Build.VERSION.SDK_INT < 33) PmMessage.success(activity, R.string.log_center_copied)
    }
}
