package cn.partialy.pm.ui.customsource

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import cn.partialy.pm.R
import cn.partialy.pm.databinding.SheetCustomSourceCodeBinding
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog

internal object CustomSourceCodeSheet {

    fun show(activity: Activity, sourceName: String, code: String): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = SheetCustomSourceCodeBinding.inflate(dialog.layoutInflater)

        binding.codeSheetTitle.text = if (sourceName.isNotBlank()) {
            "${activity.getString(R.string.custom_source_code_title)} · $sourceName"
        } else {
            activity.getString(R.string.custom_source_code_title)
        }

        val lines = if (code.isEmpty()) 0 else code.count { it == '\n' } + 1
        val bytes = CustomSourceDisplayMapper.formatBytes(code.toByteArray(Charsets.UTF_8).size)
        binding.codeSheetMeta.text =
            "${activity.getString(R.string.custom_source_code_readonly_hint)} · $lines 行 · $bytes"
        binding.codeContentText.text = code

        binding.codeCopyButton.setOnClickListener {
            val clipboard = activity.getSystemService(ClipboardManager::class.java)
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText(sourceName, code))
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    PmMessage.success(activity, R.string.custom_source_copied, dialog = dialog)
                }
            }
        }
        binding.codeCloseButton.setOnClickListener { dialog.dismiss() }

        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.88f)
        }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
