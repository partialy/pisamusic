package cn.partialy.pm.ui.dialog

import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import cn.partialy.pm.databinding.IncludePmSmsLoginFieldsBinding
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import com.google.android.material.bottomsheet.BottomSheetDialog

internal fun configureSmsLoginSheet(dialog: BottomSheetDialog, root: ViewGroup) {
    dialog.setContentView(root)
    PmBottomSheet.bindIme(
        dialog = dialog,
        contentRoot = root,
        mode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
        maxHeightFraction = 0.85f,
        alwaysHiddenOnShow = true,
    )
    dialog.setOnShowListener {
        PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f)
    }
    root.requestFocus()
}

internal fun IncludePmSmsLoginFieldsBinding.bindEditorActions(confirmButton: View) {
    phoneInput.setOnEditorActionListener { _, actionId, _ ->
        if (actionId != EditorInfo.IME_ACTION_NEXT) return@setOnEditorActionListener false
        if (codeInput.isEnabled) codeInput.requestFocus()
        true
    }
    codeInput.setOnEditorActionListener { _, actionId, _ ->
        if (actionId != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
        if (confirmButton.isShown && confirmButton.isEnabled) confirmButton.performClick()
        true
    }
}

internal fun IncludePmSmsLoginFieldsBinding.hideKeyboard() {
    val focused = root.findFocus() ?: return
    PmImeActions.hide(focused, clearFocus = true)
}
