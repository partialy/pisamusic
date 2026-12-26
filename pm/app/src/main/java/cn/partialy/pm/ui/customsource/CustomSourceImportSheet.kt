package cn.partialy.pm.ui.customsource

import android.app.Activity
import android.view.inputmethod.EditorInfo
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import cn.partialy.pm.R
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.databinding.SheetCustomSourceImportBinding
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmSheetImeConfig
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import com.google.android.material.bottomsheet.BottomSheetDialog

internal class CustomSourceImportSheet(
    private val activity: Activity,
    private val initialMethod: Method,
    private val lockMethod: Boolean,
    private val updateTarget: CustomSourceRecord?,
    private val onPickSafFile: (CustomSourceRecord?) -> Unit,
    private val onPreviewUrl: (String, CustomSourceRecord?) -> Unit,
    private val onInputError: (String) -> Unit,
    private val onConfirmImport: () -> Unit,
    private val onCancelPreview: () -> Unit,
    private val onDismissed: () -> Unit,
) {
    enum class Method(val id: String) {
        FILE("file"),
        URL("url"),
    }

    private var currentMethod: Method = initialMethod
    private var dialog: BottomSheetDialog? = null
    private var binding: SheetCustomSourceImportBinding? = null
    private var lastState: CustomSourceUiState? = null

    fun show(state: CustomSourceUiState) {
        val sheetDialog = PmBottomSheet.createDialog(
            context = activity,
            imeConfig = PmSheetImeConfig(
                mode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
                maxHeightFraction = 0.88f,
            ),
        )
        val viewBinding = SheetCustomSourceImportBinding.inflate(sheetDialog.layoutInflater)
        dialog = sheetDialog
        binding = viewBinding

        viewBinding.importMethodSegment.setStyle(PmSegmentStyle.Large)
        viewBinding.importMethodSegment.submitItems(
            value = listOf(
                PmSegmentItem(Method.FILE.id, activity.getString(R.string.custom_source_import_tab_file)),
                PmSegmentItem(Method.URL.id, activity.getString(R.string.custom_source_import_tab_url)),
            ),
            selectedId = currentMethod.id,
            animate = false,
        )
        viewBinding.importMethodSegment.isVisible = !lockMethod
        viewBinding.importMethodSegment.autoSelect = false
        viewBinding.importMethodSegment.onItemSelected = onSelect@{ item ->
            val ui = lastState ?: return@onSelect
            if (lockMethod || ui.previewLoading || ui.confirming || ui.activePreview != null) return@onSelect
            currentMethod = if (item.id == Method.URL.id) Method.URL else Method.FILE
            viewBinding.importMethodSegment.setSelectedId(currentMethod.id, animate = true)
            if (currentMethod == Method.FILE) {
                PmImeActions.hide(viewBinding.urlEditText, clearFocus = true)
            }
            render(ui)
        }

        if (updateTarget != null) {
            val targetName = updateTarget.metadata.name.ifBlank {
                activity.getString(R.string.custom_source_unnamed)
            }
            viewBinding.fileMethodTitle.text = "选择本地 JS 文件以更新「$targetName」"
            if (!updateTarget.importUrl.isNullOrBlank()) {
                viewBinding.urlEditText.setText(updateTarget.importUrl)
            }
        }

        viewBinding.urlEditText.doAfterTextChanged {
            viewBinding.urlInputLayout.error = null
        }
        viewBinding.urlEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitUrl(viewBinding)
                true
            } else {
                false
            }
        }

        viewBinding.importCancelButton.setOnClickListener {
            if (lastState?.confirming == true || lastState?.previewLoading == true) return@setOnClickListener
            onCancelPreview()
            sheetDialog.dismiss()
        }

        viewBinding.importPrimaryButton.setOnClickListener {
            val ui = lastState ?: return@setOnClickListener
            if (ui.previewLoading || ui.confirming) return@setOnClickListener
            if (ui.activePreview != null) {
                onConfirmImport()
            } else if (currentMethod == Method.FILE) {
                onPickSafFile(updateTarget)
            } else {
                submitUrl(viewBinding)
            }
        }

        sheetDialog.setContentView(viewBinding.root)
        PmBottomSheet.bindIme(
            dialog = sheetDialog,
            contentRoot = viewBinding.root,
            mode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
            maxHeightFraction = 0.88f,
        )
        sheetDialog.setOnDismissListener {
            if (lastState?.activePreview != null) {
                onCancelPreview()
            }
            dialog = null
            binding = null
            onDismissed()
        }

        render(state)
        sheetDialog.show()
        PmMessage.register(sheetDialog)
    }

    fun render(state: CustomSourceUiState) {
        lastState = state
        val b = binding ?: return
        val d = dialog ?: return
        val busy = state.previewLoading || state.confirming
        val previewState = state.activePreview

        d.setCancelable(!busy)
        d.setCanceledOnTouchOutside(!busy)
        d.behavior.isDraggable = !busy

        b.importLoadingView.isVisible = busy
        if (busy) b.importLoadingView.start()

        b.inputStageContainer.isVisible = previewState == null
        b.previewStageContainer.isVisible = previewState != null

        if (previewState == null) {
            b.importSheetTitle.text = when {
                updateTarget != null && currentMethod == Method.URL ->
                    activity.getString(R.string.custom_source_action_update_url)
                updateTarget != null ->
                    activity.getString(R.string.custom_source_action_update_file)
                else ->
                    activity.getString(R.string.custom_source_import_title)
            }
            b.importMethodSegment.isEnabled = !busy
            b.importMethodSegment.setSelectedId(currentMethod.id, animate = true)
            b.fileMethodContainer.isVisible = currentMethod == Method.FILE
            b.urlMethodContainer.isVisible = currentMethod == Method.URL
            b.urlEditText.isEnabled = !busy

            b.importPrimaryButton.text = if (currentMethod == Method.FILE) {
                activity.getString(R.string.custom_source_import_pick_file)
            } else {
                activity.getString(R.string.custom_source_import_fetch_preview)
            }
            b.importPrimaryButton.isEnabled = !busy
            b.importPrimaryButton.alpha = if (busy) 0.55f else 1f
        } else {
            val preview = previewState.preview
            b.importSheetTitle.text = when (previewState.intent) {
                CustomSourcePreviewIntent.ROLLBACK ->
                    activity.getString(R.string.custom_source_rollback_confirm_title)
                CustomSourcePreviewIntent.CHECK_UPDATE,
                CustomSourcePreviewIntent.UPDATE_FILE,
                CustomSourcePreviewIntent.UPDATE_URL ->
                    activity.getString(R.string.custom_source_update_confirm_title)
                else ->
                    activity.getString(R.string.custom_source_import_confirm_title)
            }
            b.previewNameText.text = preview.metadata.name.ifBlank {
                activity.getString(R.string.custom_source_unnamed)
            }
            b.previewVersionText.text = preview.metadata.version.ifBlank { "-" }

            val author = preview.metadata.author.trim()
            b.previewAuthorRow.isVisible = author.isNotEmpty()
            b.previewAuthorText.text = author

            b.previewSizeText.text = CustomSourceDisplayMapper.formatBytes(preview.bytes)

            val url = previewState.sourceUrl.orEmpty().trim()
            b.previewUrlRow.isVisible = url.isNotEmpty()
            b.previewUrlText.text = url

            b.previewShaText.text = preview.sha256

            val desc = preview.metadata.description.trim()
            b.previewDescRow.isVisible = desc.isNotEmpty()
            b.previewDescText.text = desc

            val runtimeReady = state.capabilities.isolatedRuntimeReady
            b.runtimePendingBanner.isVisible = !runtimeReady

            b.importPrimaryButton.text = if (!runtimeReady) {
                activity.getString(R.string.custom_source_confirm_pending)
            } else {
                when (previewState.intent) {
                    CustomSourcePreviewIntent.ROLLBACK ->
                        activity.getString(R.string.custom_source_confirm_rollback)
                    CustomSourcePreviewIntent.CHECK_UPDATE,
                    CustomSourcePreviewIntent.UPDATE_FILE,
                    CustomSourcePreviewIntent.UPDATE_URL ->
                        activity.getString(R.string.custom_source_confirm_update)
                    else ->
                        activity.getString(R.string.custom_source_confirm_import)
                }
            }
            b.importPrimaryButton.isEnabled = !busy
            b.importPrimaryButton.alpha = if (busy || !runtimeReady) 0.6f else 1f
        }

        b.importCancelButton.isEnabled = !busy
        b.importCancelButton.alpha = if (busy) 0.55f else 1f
    }

    private fun submitUrl(b: SheetCustomSourceImportBinding) {
        val state = lastState ?: return
        if (currentMethod != Method.URL || state.previewLoading || state.confirming || state.activePreview != null) return
        val raw = b.urlEditText.text?.toString().orEmpty()
        val error = CustomSourceDisplayMapper.validateHttpsUrl(raw)
        if (error != null) {
            onInputError(error)
            return
        }
        b.urlInputLayout.error = null
        onPreviewUrl(raw, updateTarget)
    }

    fun isShowing(): Boolean = dialog?.isShowing == true

    fun dismiss() {
        dialog?.dismiss()
    }
}
