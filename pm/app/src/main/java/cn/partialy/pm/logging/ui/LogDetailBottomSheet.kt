package cn.partialy.pm.logging.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.TextPaint
import android.view.LayoutInflater
import android.view.View
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetLogDetailBinding
import cn.partialy.pm.logging.db.UnifiedLogItem
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LogDetailBottomSheet {
    private val gson = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()

    fun show(
        activity: Activity,
        item: UnifiedLogItem,
        timeline: List<UnifiedLogItem>,
        onUploadTrace: ((String) -> Unit)? = null,
    ) {
        val binding = BottomSheetLogDetailBinding.inflate(LayoutInflater.from(activity))
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        val traceId = item.traceId?.takeIf { it.isNotBlank() }
        val rows = if (traceId == null) emptyList() else (timeline + item).distinctBy { it.stableKey }
            .sortedWith(compareBy<UnifiedLogItem> { it.occurredAt }.thenBy { it.stableKey })
        var selected = item
        fun render(row: UnifiedLogItem) {
            selected = row
            binding.detailTitle.text = row.title
            binding.detailMeta.text = buildString {
                append(LogListAdapter.categoryLabel(activity, row.category))
                append(" · ").append(row.level.wireName)
                append(" · ").append(timeFmt.format(Date(row.occurredAt)))
                if (!row.source.isNullOrBlank()) append(" · ").append(row.source)
            }
            val json = parse(row)
            val payload = json.takeIf { it.isJsonObject }?.asJsonObject?.get("payload")
                ?.takeIf { it.isJsonObject }?.asJsonObject
            val summary = buildList {
                fun field(label: Int, key: String, obj: JsonObject?) {
                    val value = obj?.get(key)?.takeIf { it.isJsonPrimitive }?.asString
                    if (!value.isNullOrBlank()) add(activity.getString(label, value))
                }
                field(R.string.log_center_http_status, "status", payload)
                field(R.string.log_center_business_status, "business_code", payload)
                field(R.string.log_center_failure_stage, "failure_stage", payload)
                field(R.string.log_center_response_message, "response_message", payload)
                field(R.string.log_center_error_reason, "error_message", payload)
                field(R.string.log_center_error_reason, "errorCode", json.takeIf { it.isJsonObject }?.asJsonObject)
            }.joinToString("\n")
            binding.detailSummary.isVisible = summary.isNotBlank()
            binding.detailSummary.text = summary
            binding.detailJsonBody.text = gson.toJson(json)
            binding.timelineBody.text = SpannableStringBuilder().apply {
                rows.forEachIndexed { index, event ->
                    val start = length
                    if (index > 0) append("\n")
                    append(if (event.stableKey == selected.stableKey) "▶ " else "   ")
                    append(timeFmt.format(Date(event.occurredAt))).append(" [").append(event.category.wireName)
                        .append("/").append(event.level.wireName).append("] ").append(event.title)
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

        binding.timelineTitle.isVisible = rows.isNotEmpty()
        binding.timelineBody.isVisible = rows.isNotEmpty()
        binding.timelineTitle.text = activity.getString(R.string.log_center_trace_timeline_title, rows.size)
        binding.timelineBody.movementMethod = LinkMovementMethod.getInstance()
        render(item)

        val sheet = PmBottomSheet.createDialog(activity)
        sheet.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = 0.85f) }

        binding.copyTraceButton.isVisible = traceId != null
        binding.copyButtonsSpacer.isVisible = traceId != null
        binding.copyTraceButton.setOnClickListener {
            traceId?.let { copyToClipboard(activity, "trace_id", it) }
        }
        binding.copyJsonButton.setOnClickListener {
            copyToClipboard(activity, "log_event_json", gson.toJson(parse(selected)))
        }
        binding.copyFullTraceButton.isVisible = traceId != null
        binding.copyFullTraceButton.setOnClickListener {
            val array = JsonArray()
            rows.forEach { array.add(parse(it)) }
            copyToClipboard(activity, "log_trace_json", gson.toJson(array))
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

    private fun parse(row: UnifiedLogItem) = runCatching { JsonParser.parseString(row.detailJson) }.getOrElse {
        JsonObject().apply {
            addProperty("eventId", row.id)
            addProperty("eventName", row.title)
            addProperty("occurredAt", row.occurredAt)
            addProperty("detailUnavailable", true)
        }
    }

    private fun copyToClipboard(activity: Activity, label: String, text: String) {
        val copied = runCatching {
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            // Android's binder transaction cannot carry arbitrarily large payloads. Never silently truncate.
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        }.isSuccess
        if (!copied) PmMessage.error(activity, R.string.log_center_copy_failed)
        else if (Build.VERSION.SDK_INT < 33) PmMessage.success(activity, R.string.log_center_copied)
    }
}
