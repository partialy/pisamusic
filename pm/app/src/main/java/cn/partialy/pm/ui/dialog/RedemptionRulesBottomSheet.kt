package cn.partialy.pm.ui.dialog

import android.view.View
import android.widget.TextView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.core.text.HtmlCompat
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.network.redemption.RedemptionRepository
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal object RedemptionRulesBottomSheet {
    fun show(activity: ComponentActivity, repository: RedemptionRepository, onClosed: () -> Unit): BottomSheetDialog {
        val sheet = PmBottomSheet.createDialog(activity)
        val root = activity.layoutInflater.inflate(R.layout.layout_announcement_bottom_sheet, null)
        val container = root.findViewById<LinearLayout>(R.id.announcementContentContainer)
        val text = TextView(activity).apply {
            textSize = 14f
            setTextColor(ContextCompat.getColor(activity, R.color.pm_dialog_message))
            setLineSpacing(4f * resources.displayMetrics.density, 1.2f)
            setTextIsSelectable(true)
        }
        val loading = PmLoadingAnimationView(activity)
        val retry = PmBottomSheet.createActionButton(activity, activity.getString(R.string.redemption_rules_failed),
            PmBottomSheet.ButtonStyle.SECONDARY) {}
        // 重试复用本 Sheet 的加载逻辑。
        var job: Job? = null
        fun load() {
            job?.cancel()
            retry.isVisible = false
            loading.isVisible = true
            text.setText(R.string.redemption_rules_loading)
            job = activity.lifecycleScope.launch {
                try {
                    val html = repository.getRules().take(100_000)
                        .replace(Regex("(?is)<(script|style|iframe|object|svg|math|template)\\b[^>]*>.*?(</\\1\\s*>|$)"), "")
                        .replace(Regex("(?is)<img\\b[^>]*>"), "")
                        .replace(Regex("(?i)<li\\b[^>]*>"), "<p>• ")
                        .replace(Regex("(?i)</li\\s*>"), "</p>")
                    text.text = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
                        .ifBlank { activity.getString(R.string.redemption_rules_empty) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    text.text = ""
                    retry.isVisible = true
                } finally {
                    loading.isVisible = false
                }
            }
        }
        retry.setOnClickListener { load() }
        root.findViewById<TextView>(R.id.announcementTitle).setText(R.string.redemption_rules_title)
        listOf(R.id.announcementMeta, R.id.gotoButton, R.id.buttonSpacer).forEach {
            root.findViewById<View>(it).isVisible = false
        }
        root.findViewById<TextView>(R.id.confirmButton).apply {
            setText(R.string.announcement_confirm_default)
            setOnClickListener { sheet.dismiss() }
        }
        val size = (40 * activity.resources.displayMetrics.density).toInt()
        container.addView(loading, LinearLayout.LayoutParams(size, size).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL })
        container.addView(text, LinearLayout.LayoutParams(-1, -2))
        container.addView(retry, LinearLayout.LayoutParams(-1, -2))
        sheet.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        sheet.setOnShowListener { PmBottomSheet.configureExpanded(sheet, maxHeightFraction = .85f) }
        sheet.setOnDismissListener {
            job?.cancel()
            PmMessage.unregister(sheet)
            onClosed()
        }
        sheet.show()
        PmMessage.register(sheet)
        load()
        return sheet
    }
}
