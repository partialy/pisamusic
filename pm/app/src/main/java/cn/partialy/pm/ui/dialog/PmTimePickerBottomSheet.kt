package cn.partialy.pm.ui.dialog

import android.content.Context
import android.widget.LinearLayout
import android.widget.NumberPicker
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutPmTimePickerSheetBinding
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 通用双列（时/分）时间滚轮底部弹窗，复刻 PmBottomSheet 与 PmDatePickerBottomSheet 容器规范。
 */
object PmTimePickerBottomSheet {

    fun show(
        context: Context,
        title: String,
        initialHour: Int,
        initialMinute: Int,
        onConfirm: (hour: Int, minute: Int) -> Unit,
    ): BottomSheetDialog {
        var selectedHour = initialHour.coerceIn(0, 23)
        var selectedMinute = initialMinute.coerceIn(0, 59)

        val dialog = PmBottomSheet.createDialog(context)
        val binding = LayoutPmTimePickerSheetBinding.inflate(dialog.layoutInflater)
        binding.pmTimePickerSheetTitle.text = title

        fun updatePreview() {
            binding.pmTimePickerPreviewText.text = String.format(
                Locale.US,
                "%02d:%02d",
                selectedHour,
                selectedMinute,
            )
        }

        val hourPicker = binding.pmTimePickerHour.apply {
            wrapSelectorWheel = true
            applyRange(this, 0..23, selectedHour) { String.format(Locale.US, "%02d时", it) }
            setOnValueChangedListener { _, _, newVal ->
                selectedHour = newVal.coerceIn(0, 23)
                updatePreview()
            }
        }
        val minutePicker = binding.pmTimePickerMinute.apply {
            wrapSelectorWheel = true
            applyRange(this, 0..59, selectedMinute) { String.format(Locale.US, "%02d分", it) }
            setOnValueChangedListener { _, _, newVal ->
                selectedMinute = newVal.coerceIn(0, 59)
                updatePreview()
            }
        }
        updatePreview()

        val gapPx = (10f * context.resources.displayMetrics.density).roundToInt()
        val actionRow = binding.pmTimePickerActionRow

        val cancelButton = PmBottomSheet.createActionButton(
            context = context,
            text = context.getString(R.string.account_profile_edit_cancel),
            style = PmBottomSheet.ButtonStyle.SECONDARY,
        ) {
            dialog.dismiss()
        }
        cancelButton.layoutParams = LinearLayout.LayoutParams(
            0,
            cancelButton.layoutParams.height,
            1f,
        ).apply { marginEnd = gapPx }
        actionRow.addView(cancelButton)

        val confirmButton = PmBottomSheet.createActionButton(
            context = context,
            text = context.getString(R.string.account_profile_edit_confirm),
            style = PmBottomSheet.ButtonStyle.PRIMARY,
        ) {
            val h = hourPicker.value.coerceIn(0, 23)
            val m = minutePicker.value.coerceIn(0, 59)
            dialog.dismiss()
            onConfirm(h, m)
        }
        confirmButton.layoutParams = LinearLayout.LayoutParams(
            0,
            confirmButton.layoutParams.height,
            1f,
        )
        actionRow.addView(confirmButton)

        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.72f)
        }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }

    private fun applyRange(
        picker: NumberPicker,
        range: IntRange,
        selectedValue: Int,
        labelOf: (Int) -> String,
    ) {
        val labels = range.map(labelOf).toTypedArray()
        picker.displayedValues = null
        picker.minValue = range.first
        picker.maxValue = range.last
        picker.displayedValues = labels
        picker.value = selectedValue.coerceIn(range)
    }
}
