package cn.partialy.pm.ui.dialog

import androidx.appcompat.app.AppCompatActivity
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetSleepTimerPresetsBinding
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.player.SleepTimerRules
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

object SleepTimerPresetSettingsBottomSheet {
    fun show(
        activity: AppCompatActivity,
        sleepTimerManager: SleepTimerManager,
        onSaved: () -> Unit,
        onDismiss: (() -> Unit)? = null,
    ) {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetSleepTimerPresetsBinding.inflate(dialog.layoutInflater)
        val inputLayouts: List<TextInputLayout> = listOf(
            binding.sleepTimerPresetSlot1Layout,
            binding.sleepTimerPresetSlot2Layout,
            binding.sleepTimerPresetSlot3Layout,
            binding.sleepTimerPresetSlot4Layout,
        )
        val inputs: List<TextInputEditText> = listOf(
            binding.sleepTimerPresetSlot1Input,
            binding.sleepTimerPresetSlot2Input,
            binding.sleepTimerPresetSlot3Input,
            binding.sleepTimerPresetSlot4Input,
        )

        sleepTimerManager.presets.value.forEachIndexed { index, minutes ->
            inputs[index].setText(minutes.toString())
            inputs[index].setSelectAllOnFocus(true)
        }

        binding.sleepTimerPresetCancel.setOnClickListener {
            PmImeActions.hide(dialog, clearFocus = true)
            dialog.dismiss()
        }
        binding.sleepTimerPresetSave.setOnClickListener {
            val values = inputs.map { it.text?.toString()?.toIntOrNull() }
            var valid = true
            values.forEachIndexed { index, value ->
                val inRange = value != null &&
                    value in SleepTimerRules.MIN_MINUTES..SleepTimerRules.MAX_MINUTES
                inputLayouts[index].error = if (inRange) {
                    null
                } else {
                    activity.getString(R.string.sleep_timer_preset_invalid)
                }
                if (!inRange) valid = false
            }
            if (!valid) return@setOnClickListener
            sleepTimerManager.setPresets(values.filterNotNull())
            onSaved()
            PmImeActions.hide(dialog, clearFocus = true)
            dialog.dismiss()
        }

        dialog.setContentView(binding.root)
        PmBottomSheet.bindIme(
            dialog = dialog,
            contentRoot = binding.root,
            mode = PmImeWindowMode.SHEET_WHOLE_TRANSLATE,
            maxHeightFraction = 0.78f,
            alwaysHiddenOnShow = true,
        )
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.78f)
        }
        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.setCancelable(true)
        dialog.show()
        PmMessage.register(dialog)
    }
}
