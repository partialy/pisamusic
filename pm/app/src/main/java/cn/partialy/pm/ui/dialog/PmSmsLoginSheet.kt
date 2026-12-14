package cn.partialy.pm.ui.dialog

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import cn.partialy.pm.databinding.IncludePmSmsLoginFieldsBinding
import com.google.android.material.bottomsheet.BottomSheetDialog

internal fun configureSmsLoginSheet(dialog: BottomSheetDialog, root: ViewGroup) {
    dialog.setContentView(root)
    dialog.window?.setSoftInputMode(
        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,
    )
    // 和兑换码弹窗一致，窗口负责避让键盘，内容只补导航栏安全区。
    PmBottomSheet.applyNavigationBarInsetPadding(root)
    dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }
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
    ViewCompat.getWindowInsetsController(focused)?.hide(WindowInsetsCompat.Type.ime())
    focused.clearFocus()
}
