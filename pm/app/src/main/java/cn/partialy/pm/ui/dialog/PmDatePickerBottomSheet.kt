package cn.partialy.pm.ui.dialog

import android.content.Context
import android.widget.LinearLayout
import android.widget.NumberPicker
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutPmDatePickerSheetBinding
import cn.partialy.pm.ui.message.PmMessage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 通用三列（年/月/日）日期滚轮底部弹窗，复刻 PmBottomSheet 容器规范。
 */
object PmDatePickerBottomSheet {

    private val isoFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun show(
        context: Context,
        title: String,
        initialDate: LocalDate? = null,
        minDate: LocalDate = LocalDate.of(1900, 1, 1),
        maxDate: LocalDate = LocalDate.now(),
        defaultDate: LocalDate = PmDateWheelState.DEFAULT_BIRTHDAY,
        showClearButton: Boolean = false,
        clearButtonText: String = context.getString(R.string.account_profile_clear_birthday),
        onClear: (() -> Unit)? = null,
        onConfirm: (LocalDate) -> Unit,
    ) {
        val limits = PmDateWheelLimits(minDate = minDate, maxDate = maxDate)
        var state = PmDateWheelState.initial(
            initialDate = initialDate,
            defaultDate = defaultDate,
            limits = limits,
        )

        val dialog = PmBottomSheet.createDialog(context)
        val binding = LayoutPmDatePickerSheetBinding.inflate(dialog.layoutInflater)
        binding.pmDatePickerSheetTitle.text = title

        val yearPicker = binding.pmDatePickerYear
        val monthPicker = binding.pmDatePickerMonth
        val dayPicker = binding.pmDatePickerDay
        listOf(yearPicker, monthPicker, dayPicker).forEach { picker ->
            picker.wrapSelectorWheel = false
        }

        fun renderPickers() {
            applyRange(yearPicker, state.yearRange(), state.year) { "${it}年" }
            applyRange(monthPicker, state.monthRange(), state.month) {
                String.format(Locale.US, "%02d月", it)
            }
            applyRange(dayPicker, state.dayRange(), state.day) {
                String.format(Locale.US, "%02d日", it)
            }
            binding.pmDatePickerPreviewText.text = state.toLocalDate().format(isoFormatter)
        }

        renderPickers()

        yearPicker.setOnValueChangedListener { _, _, newVal ->
            state = state.withYear(newVal)
            renderPickers()
        }
        monthPicker.setOnValueChangedListener { _, _, newVal ->
            state = state.withMonth(newVal)
            renderPickers()
        }
        dayPicker.setOnValueChangedListener { _, _, newVal ->
            state = state.withDay(newVal)
            binding.pmDatePickerPreviewText.text = state.toLocalDate().format(isoFormatter)
        }

        val density = context.resources.displayMetrics.density
        val gapPx = (10f * density).roundToInt()
        val actionRow = binding.pmDatePickerActionRow

        if (showClearButton && onClear != null) {
            val clearButton = PmBottomSheet.createActionButton(
                context = context,
                text = clearButtonText,
                style = PmBottomSheet.ButtonStyle.WEAK,
            ) {
                dialog.dismiss()
                onClear()
            }
            clearButton.layoutParams = LinearLayout.LayoutParams(
                0,
                clearButton.layoutParams.height,
                1f,
            ).apply { marginEnd = gapPx }
            actionRow.addView(clearButton)
        }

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
            val chosen = state.toLocalDate()
            dialog.dismiss()
            onConfirm(chosen)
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
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.78f)
        }
        dialog.show()
        PmMessage.register(dialog)
    }

    private fun applyRange(
        picker: NumberPicker,
        range: IntRange,
        selectedValue: Int,
        labelOf: (Int) -> String,
    ) {
        val labels = range.map(labelOf).toTypedArray()
        if (picker.minValue != range.first || picker.maxValue != range.last) {
            picker.displayedValues = null
            picker.minValue = range.first
            picker.maxValue = range.last
            picker.displayedValues = labels
        } else if (picker.displayedValues == null || picker.displayedValues.size != labels.size) {
            picker.displayedValues = labels
        }
        val target = selectedValue.coerceIn(range)
        if (picker.value != target) {
            picker.value = target
        }
    }
}
