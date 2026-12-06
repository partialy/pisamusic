package cn.partialy.pm.ui.dialog

import android.content.Context
import cn.partialy.pm.databinding.LayoutBottomRadiusOptionsSheetBinding
import cn.partialy.pm.ui.message.PmMessage
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

data class SettingsOption(
    val id: String,
    val label: String,
    val summary: String? = null,
    val enabled: Boolean = true,
    val badge: String? = null,
)

suspend fun showSettingsOptionPicker(
    context: Context,
    title: String,
    options: List<SettingsOption>,
    selectedIndex: Int = 0,
): SettingsOption? {
    if (options.isEmpty()) return null
    return suspendCancellableCoroutine { cont ->
        val dialog = PmBottomSheet.createDialog(context)
        val binding = LayoutBottomRadiusOptionsSheetBinding.inflate(dialog.layoutInflater)
        binding.bottomRadiusOptionsSheetTitle.text = title
        var confirmed = false
        OptionPickerRows.bindOptions(
            context = context,
            container = binding.bottomRadiusOptionsSheetContainer,
            options = options,
            selectedIndex = selectedIndex,
            allowNoSelection = selectedIndex !in options.indices,
            onOptionClick = { index, alreadySelected ->
                if (alreadySelected) {
                    dialog.dismiss()
                    return@bindOptions
                }
                val selected = options.getOrNull(index)?.takeIf { it.enabled } ?: return@bindOptions
                confirmed = true
                if (cont.isActive) cont.resume(selected)
                dialog.dismiss()
            },
        )

        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.78f)
        }
        dialog.setOnDismissListener {
            if (cont.isActive && !confirmed) cont.resume(null)
        }
        cont.invokeOnCancellation { dialog.dismiss() }
        dialog.show()
        PmMessage.register(dialog)
    }
}
