package cn.partialy.pm.ui.customsource

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.model.CustomSourceTestSummary
import cn.partialy.pm.databinding.SheetCustomSourceDetailBinding
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors

internal class CustomSourceDetailSheet(
    private val activity: Activity,
    val scriptId: String,
    private val onToggleEnabled: (String, Boolean) -> Unit,
    private val onTest: (CustomSourceRecord) -> Unit,
    private val onCheckUpdate: (CustomSourceRecord) -> Unit,
    private val onUpdateFile: (CustomSourceRecord) -> Unit,
    private val onUpdateUrl: (CustomSourceRecord) -> Unit,
    private val onRollback: (CustomSourceRecord) -> Unit,
    private val onViewCode: (CustomSourceRecord) -> Unit,
    private val onExport: (CustomSourceRecord) -> Unit,
    private val onDelete: (CustomSourceRecord) -> Unit,
    private val onDismissed: () -> Unit,
) {
    private data class DetailAction(
        @DrawableRes val iconRes: Int,
        val title: String,
        @ColorRes val colorRes: Int? = null,
        val dimmed: Boolean = false,
        val dismissFirst: Boolean = false,
        val onClick: () -> Unit,
    )

    private var dialog: BottomSheetDialog? = null
    private var binding: SheetCustomSourceDetailBinding? = null
    private var pendingAfterDismiss: (() -> Unit)? = null

    fun show(state: CustomSourceUiState) {
        val record = state.findScript(scriptId) ?: return
        val sheetDialog = PmBottomSheet.createDialog(activity)
        val viewBinding = SheetCustomSourceDetailBinding.inflate(sheetDialog.layoutInflater)
        dialog = sheetDialog
        binding = viewBinding

        viewBinding.detailCloseButton.setOnClickListener { sheetDialog.dismiss() }

        sheetDialog.setContentView(viewBinding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(viewBinding.root)
        sheetDialog.setOnShowListener {
            PmBottomSheet.configureExpanded(sheetDialog, maxHeightFraction = 0.88f)
        }
        sheetDialog.setOnDismissListener {
            val deferred = pendingAfterDismiss
            pendingAfterDismiss = null
            dialog = null
            binding = null
            onDismissed()
            deferred?.invoke()
        }

        render(state, record)
        sheetDialog.show()
        PmMessage.register(sheetDialog)
    }

    fun render(state: CustomSourceUiState) {
        val record = state.findScript(scriptId)
        if (record == null) {
            dismiss()
            return
        }
        render(state, record)
    }

    private fun render(state: CustomSourceUiState, record: CustomSourceRecord) {
        val b = binding ?: return
        val busy = state.busyScriptId != null || state.previewLoading || state.confirming

        b.detailNameText.text = record.metadata.name.ifBlank {
            activity.getString(R.string.custom_source_unnamed)
        }

        val subParts = mutableListOf<String>()
        if (record.metadata.version.isNotBlank()) {
            val v = record.metadata.version.trim()
            subParts += if (v.startsWith("v", true)) v else "v$v"
        }
        if (record.metadata.author.isNotBlank()) {
            subParts += record.metadata.author.trim()
        }
        subParts += activity.getString(R.string.custom_source_priority_label, record.priority + 1)
        subParts += if (record.enabled) {
            activity.getString(R.string.custom_source_status_enabled)
        } else {
            activity.getString(R.string.custom_source_status_disabled)
        }
        b.detailSubMetaText.text = subParts.joinToString(" · ")

        b.detailEnableSwitch.setOnCheckedChangeListener(null)
        b.detailEnableSwitch.isChecked = record.enabled
        b.detailEnableSwitch.isEnabled = !busy
        b.detailEnableSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked != record.enabled) onToggleEnabled(record.id, checked)
        }

        val desc = record.metadata.description.trim()
        b.detailDescText.isVisible = desc.isNotEmpty()
        b.detailDescText.text = desc

        bindCapabilities(b.detailCapabilitiesContainer, record)

        b.detailImportedAtText.text = CustomSourceDisplayMapper.formatTimestamp(record.importedAt)
        b.detailUpdatedAtText.text = CustomSourceDisplayMapper.formatTimestamp(record.updatedAt)

        val importUrl = record.importUrl.orEmpty().trim()
        b.detailImportUrlRow.isVisible = importUrl.isNotEmpty()
        b.detailImportUrlText.text = importUrl
        b.detailImportUrlRow.setOnClickListener {
            if (importUrl.isNotEmpty()) copyText("导入地址", importUrl)
        }

        b.detailShaText.text = record.sha256
        b.detailShaRow.setOnClickListener {
            copyText("SHA-256", record.sha256)
        }

        val test = state.testFor(record)
        bindTestResults(b.detailTestResultBox, test?.summary, test?.running == true)

        bindActions(b.detailActionsContainer, state, record, busy)
    }

    private fun bindTestResults(container: LinearLayout, summary: CustomSourceTestSummary?, running: Boolean) {
        container.removeAllViews()
        fun resultText(value: String) = TextView(activity).apply {
            text = value
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.search_text_secondary))
        }
        val status = when {
            running -> activity.getString(R.string.custom_source_test_running)
            summary == null -> activity.getString(R.string.custom_source_test_empty)
            else -> summary.error
        }
        if (status != null) {
            container.addView(resultText(status))
            return
        }
        summary?.platforms?.forEachIndexed { index, result ->
            val attempts = result.attempts
            val last = attempts.last()
            val description = if (last.failure == null) {
                val seconds = CustomSourceDisplayMapper.formatProbeSeconds(last.elapsedMs)
                buildList {
                    add(activity.getString(R.string.custom_source_test_success, attempts.size))
                    attempts.first().failure?.let {
                        add(activity.getString(R.string.custom_source_test_first_failure, it))
                    }
                    add(activity.getString(R.string.custom_source_test_time, seconds))
                }.joinToString(" · ")
            } else {
                val reasons = attempts.mapNotNull { it.failure }.distinct().joinToString("、")
                activity.getString(R.string.custom_source_test_failure, attempts.size, reasons)
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val badge = TextView(activity)
            CustomSourceDisplayMapper.bindPlatformBadge(badge, result.source)
            row.addView(badge, LinearLayout.LayoutParams(-2, -2))
            row.addView(resultText(description), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8f) })
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (index > 0) topMargin = dp(8f) })
        }
    }

    private fun bindCapabilities(container: LinearLayout, record: CustomSourceRecord) {
        container.removeAllViews()
        val gapPx = dp(6f)
        val rowGapPx = dp(8f)
        CustomSourceDisplayMapper.sortCapabilities(record.capabilities).forEachIndexed { index, cap ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val badge = TextView(activity)
            CustomSourceDisplayMapper.bindPlatformBadge(badge, cap.source)
            row.addView(
                badge,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            cap.qualities.forEach { quality ->
                val pill = CustomSourceDisplayMapper.createQualityPill(activity, quality, detailed = true)
                row.addView(
                    pill,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = gapPx },
                )
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { if (index > 0) topMargin = rowGapPx },
            )
        }
    }

    private fun bindActions(
        container: LinearLayout,
        state: CustomSourceUiState,
        record: CustomSourceRecord,
        busy: Boolean,
    ) {
        container.removeAllViews()
        val actions = mutableListOf<DetailAction>()
        val testing = state.testFor(record)?.running == true

        actions += DetailAction(
            iconRes = R.drawable.ic_equalizer_24,
            title = if (state.capabilities.testSupported) {
                activity.getString(R.string.custom_source_action_test)
            } else {
                activity.getString(R.string.custom_source_action_test_pending)
            },
            dimmed = !state.capabilities.testSupported || busy || testing,
            dismissFirst = false,
            onClick = { if (!testing) onTest(record) },
        )

        if (!record.importUrl.isNullOrBlank()) {
            actions += DetailAction(
                iconRes = R.drawable.ic_restart_24,
                title = activity.getString(R.string.custom_source_action_check_update),
                dimmed = busy,
                dismissFirst = true,
                onClick = { onCheckUpdate(record) },
            )
        }

        actions += DetailAction(
            iconRes = R.drawable.ic_local_music_folder,
            title = activity.getString(R.string.custom_source_action_update_file),
            dimmed = busy,
            dismissFirst = true,
            onClick = { onUpdateFile(record) },
        )

        actions += DetailAction(
            iconRes = R.drawable.ic_link_24,
            title = activity.getString(R.string.custom_source_action_update_url),
            dimmed = busy,
            dismissFirst = true,
            onClick = { onUpdateUrl(record) },
        )

        if (!record.previousSha256.isNullOrBlank()) {
            actions += DetailAction(
                iconRes = R.drawable.ic_restart_24,
                title = activity.getString(R.string.custom_source_action_rollback),
                dimmed = busy,
                dismissFirst = true,
                onClick = { onRollback(record) },
            )
        }

        actions += DetailAction(
            iconRes = R.drawable.ic_detail_24,
            title = activity.getString(R.string.custom_source_action_view_code),
            dimmed = busy,
            dismissFirst = true,
            onClick = { onViewCode(record) },
        )

        actions += DetailAction(
            iconRes = R.drawable.ic_download_24,
            title = activity.getString(R.string.custom_source_action_export),
            dimmed = busy,
            dismissFirst = false,
            onClick = { onExport(record) },
        )

        actions += DetailAction(
            iconRes = R.drawable.ic_delete_24,
            title = activity.getString(R.string.custom_source_action_delete),
            colorRes = R.color.pm_dialog_danger,
            dimmed = busy,
            dismissFirst = false,
            onClick = { onDelete(record) },
        )

        val inflater = LayoutInflater.from(activity)
        actions.forEach { action ->
            val row = inflater.inflate(R.layout.item_action_menu_row, container, false)
            val icon = row.findViewById<ImageView>(R.id.actionMenuItemIcon)
            val text = row.findViewById<TextView>(R.id.actionMenuItemText)
            val color = action.colorRes?.let { ContextCompat.getColor(activity, it) }
                ?: MaterialColors.getColor(row, com.google.android.material.R.attr.colorOnSurface)
            icon.setImageResource(action.iconRes)
            icon.setColorFilter(color)
            text.text = action.title
            text.setTextColor(color)
            val alpha = if (action.dimmed) 0.45f else 1f
            icon.alpha = alpha
            text.alpha = alpha
            row.setOnClickListener {
                if (busy) return@setOnClickListener
                if (action.dismissFirst) {
                    pendingAfterDismiss = action.onClick
                    dialog?.dismiss()
                } else {
                    action.onClick()
                }
            }
            container.addView(row)
        }
    }

    private fun copyText(label: String, text: String) {
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            PmMessage.success(activity, R.string.custom_source_copied, dialog = dialog)
        }
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, activity.resources.displayMetrics)
            .toInt()

    fun isShowing(): Boolean = dialog?.isShowing == true

    fun dismiss() {
        dialog?.dismiss()
    }
}
