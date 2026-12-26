package cn.partialy.pm.ui.dialog

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetSleepTimerBinding
import cn.partialy.pm.databinding.DialogSleepTimerAddPresetBinding
import cn.partialy.pm.databinding.ItemSleepTimerPresetBinding
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.player.SleepTimerRules
import cn.partialy.pm.player.SleepTimerState
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

object SleepTimerBottomSheet {

    private val GRADIENT_PALETTES: List<IntArray> = listOf(
        intArrayOf(Color.parseColor("#56CCF2"), Color.parseColor("#2F80ED")), // 晴空蓝
        intArrayOf(Color.parseColor("#A18CD1"), Color.parseColor("#6E72FC")), // 薰衣草紫
        intArrayOf(Color.parseColor("#FF8A80"), Color.parseColor("#FF5E7E")), // 珊瑚蜜桃
        intArrayOf(Color.parseColor("#38D39F"), Color.parseColor("#11998E")), // 薄荷青翠
        intArrayOf(Color.parseColor("#FFB75E"), Color.parseColor("#F2994A")), // 落日琥珀
        intArrayOf(Color.parseColor("#F093FB"), Color.parseColor("#F5576C")), // 樱花粉紫
        intArrayOf(Color.parseColor("#4FACFE"), Color.parseColor("#00B4DB")), // 湖光碧蓝
        intArrayOf(Color.parseColor("#667EEA"), Color.parseColor("#764BA2")), // 暮光靛蓝
    )

    private sealed interface PresetGridItem {
        data class Preset(
            val minutes: Int,
            val selected: Boolean,
            val editing: Boolean,
        ) : PresetGridItem

        data object AddButton : PresetGridItem
    }

    private fun paletteForMinutes(minutes: Int): IntArray {
        val defaultIdx = SleepTimerRules.DEFAULT_PRESETS_MINUTES.indexOf(minutes)
        if (defaultIdx >= 0) return GRADIENT_PALETTES[defaultIdx % GRADIENT_PALETTES.size]
        val hash = ((minutes * 31 + 7) and 0x7fffffff) % GRADIENT_PALETTES.size
        return GRADIENT_PALETTES[hash]
    }

    fun show(
        activity: AppCompatActivity,
        sleepTimerManager: SleepTimerManager,
        onDismiss: (() -> Unit)? = null,
    ) {
        val dialog = PmBottomSheet.createAdaptiveDialog(activity)
        val binding = BottomSheetSleepTimerBinding.inflate(dialog.layoutInflater)
        var updatingInputs = false
        var editingPresets = false

        fun inputValue(text: CharSequence?, maxValue: Int): Int =
            text?.toString()?.toIntOrNull()?.coerceIn(0, maxValue) ?: 0

        fun selectedMinutes(): Int = SleepTimerRules.toMinutes(
            hours = inputValue(binding.sleepTimerHoursInput.text, 23),
            minutes = inputValue(binding.sleepTimerMinutesInput.text, 59),
        )

        lateinit var presetAdapter: PresetGridAdapter

        fun submitPresetGrid() {
            val presets = sleepTimerManager.presets.value
            if (presets.isEmpty() && editingPresets) {
                editingPresets = false
            }
            binding.sleepTimerEditDone.isVisible = editingPresets && presets.isNotEmpty()
            val totalMinutes = selectedMinutes()
            val activeState = sleepTimerManager.state.value
            val highlightedMinutes = if (activeState.active) activeState.durationMinutes else totalMinutes
            val items = buildList<PresetGridItem> {
                presets.forEach { minutes ->
                    add(
                        PresetGridItem.Preset(
                            minutes = minutes,
                            selected = minutes == highlightedMinutes,
                            editing = editingPresets,
                        ),
                    )
                }
                if (presets.size < SleepTimerRules.MAX_PRESET_SLOTS) {
                    add(PresetGridItem.AddButton)
                }
            }
            presetAdapter.submitList(items)
        }

        fun exitEditMode() {
            if (!editingPresets) return
            editingPresets = false
            submitPresetGrid()
        }

        fun renderSelection() {
            if (updatingInputs) return
            val totalMinutes = selectedMinutes()
            val (hours, minutes) = SleepTimerRules.splitMinutes(totalMinutes)
            binding.sleepTimerSelectionSummary.text =
                activity.getString(R.string.sleep_timer_selection_minutes, totalMinutes)
            binding.sleepTimerWaitCurrentSongNote.visibility =
                if (binding.sleepTimerWaitCurrentSongSwitch.isChecked) View.VISIBLE else View.GONE
            fun updateButton(view: View, enabled: Boolean) {
                view.isEnabled = enabled
                view.alpha = if (enabled) 1f else 0.38f
            }
            updateButton(binding.sleepTimerHoursMinus, hours > 0)
            updateButton(binding.sleepTimerHoursPlus, hours < 23)
            updateButton(binding.sleepTimerMinutesMinus, minutes > 0 && totalMinutes > 1)
            updateButton(binding.sleepTimerMinutesPlus, minutes < 59)
            submitPresetGrid()
        }

        fun setSelection(totalMinutes: Int) {
            val (hours, minutes) = SleepTimerRules.splitMinutes(totalMinutes)
            updatingInputs = true
            binding.sleepTimerHoursInput.setText(hours.toString())
            binding.sleepTimerMinutesInput.setText(minutes.toString())
            updatingInputs = false
            renderSelection()
        }

        fun showAddPresetDialog() {
            exitEditMode()
            var addBinding: DialogSleepTimerAddPresetBinding? = null
            fun submitAdd(addDialog: Dialog) {
                val b = addBinding ?: return
                val raw = b.sleepTimerAddInput.text?.toString()?.trim()
                val value = raw?.toIntOrNull()
                if (value == null || value !in SleepTimerRules.MIN_MINUTES..SleepTimerRules.MAX_MINUTES) {
                    b.sleepTimerAddInputLayout.error =
                        activity.getString(R.string.sleep_timer_preset_invalid)
                    return
                }
                b.sleepTimerAddInputLayout.error = null
                PmImeActions.hide(b.sleepTimerAddInput, clearFocus = true)
                // 已存在时直接关闭对话框且无其他反应；不存在时添加并自动从小到大排序
                if (value !in sleepTimerManager.presets.value) {
                    presetAdapter.markPopIn(value)
                    sleepTimerManager.addPreset(value)
                }
                addDialog.dismiss()
            }

            PmSlotDialog.Builder(activity)
                .setContentLayout(R.layout.dialog_sleep_timer_add_preset) { contentView, addDialog ->
                    val b = DialogSleepTimerAddPresetBinding.bind(contentView)
                    addBinding = b
                    b.sleepTimerAddInput.doAfterTextChanged {
                        if (b.sleepTimerAddInputLayout.error != null) {
                            b.sleepTimerAddInputLayout.error = null
                        }
                    }
                    b.sleepTimerAddInput.setOnEditorActionListener { _, actionId, _ ->
                        if (actionId == EditorInfo.IME_ACTION_DONE) {
                            submitAdd(addDialog)
                            true
                        } else {
                            false
                        }
                    }
                    b.sleepTimerAddInput.post {
                        b.sleepTimerAddInput.requestFocus()
                        PmImeActions.show(b.sleepTimerAddInput)
                    }
                }
                .setCancelButton(activity.getString(R.string.cancel)) { addDialog ->
                    addBinding?.sleepTimerAddInput?.let { PmImeActions.hide(it, clearFocus = true) }
                    addDialog.dismiss()
                }
                .setConfirmButton(
                    text = activity.getString(R.string.dialog_ok),
                    dismissOnConfirm = false,
                ) { addDialog ->
                    submitAdd(addDialog)
                }
                .show()
        }

        presetAdapter = PresetGridAdapter(
            activity = activity,
            onPresetClick = { minutes ->
                if (editingPresets) {
                    exitEditMode()
                } else {
                    setSelection(minutes)
                    sleepTimerManager.startTimer(
                        minutes = minutes,
                        waitCurrentSong = binding.sleepTimerWaitCurrentSongSwitch.isChecked,
                    )
                }
            },
            onPresetLongClick = { view ->
                if (!editingPresets && sleepTimerManager.presets.value.isNotEmpty()) {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    editingPresets = true
                    submitPresetGrid()
                }
            },
            onDeleteClick = { view, minutes ->
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sleepTimerManager.removePreset(minutes)
            },
            onAddClick = { showAddPresetDialog() },
        )

        binding.sleepTimerPresetGrid.apply {
            layoutManager = GridLayoutManager(activity, 4)
            adapter = presetAdapter
            itemAnimator = DefaultItemAnimator().apply {
                supportsChangeAnimations = false
                removeDuration = 180L
                moveDuration = 220L
                addDuration = 200L
            }
        }

        binding.sleepTimerEditDone.setOnClickListener { exitEditMode() }
        binding.sleepTimerBodyContainer.setOnClickListener { exitEditMode() }

        fun adjustHours(delta: Int) {
            exitEditMode()
            val hours = (inputValue(binding.sleepTimerHoursInput.text, 23) + delta).coerceIn(0, 23)
            val minutes = inputValue(binding.sleepTimerMinutesInput.text, 59)
            setSelection(SleepTimerRules.toMinutes(hours, minutes))
        }

        fun adjustMinutes(delta: Int) {
            exitEditMode()
            val hours = inputValue(binding.sleepTimerHoursInput.text, 23)
            val minutes = (inputValue(binding.sleepTimerMinutesInput.text, 59) + delta)
                .coerceIn(0, 59)
            setSelection(SleepTimerRules.toMinutes(hours, minutes))
        }

        val initialState = sleepTimerManager.state.value
        val initialMinutes = if (initialState.active) {
            initialState.durationMinutes
        } else {
            sleepTimerManager.presets.value.getOrElse(1) {
                sleepTimerManager.presets.value.firstOrNull() ?: 15
            }
        }
        setSelection(initialMinutes)
        binding.sleepTimerWaitCurrentSongSwitch.isChecked =
            initialState.active && initialState.waitCurrentSong
        binding.sleepTimerHoursInput.doAfterTextChanged { renderSelection() }
        binding.sleepTimerMinutesInput.doAfterTextChanged { renderSelection() }
        // 允许编辑期间的中间状态，失焦/确认后规范化至 1..1439 分钟。
        fun normalizeInputs() = setSelection(selectedMinutes())
        binding.sleepTimerHoursInput.setOnFocusChangeListener { _, focused ->
            if (focused) exitEditMode() else normalizeInputs()
        }
        binding.sleepTimerMinutesInput.setOnFocusChangeListener { _, focused ->
            if (focused) exitEditMode() else normalizeInputs()
        }
        binding.sleepTimerMinutesInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                normalizeInputs()
                PmImeActions.hide(binding.sleepTimerMinutesInput, clearFocus = true)
                true
            } else {
                false
            }
        }
        binding.sleepTimerWaitCurrentSongSwitch.setOnCheckedChangeListener { _, _ -> renderSelection() }
        renderSelection()
        binding.sleepTimerHoursMinus.setOnClickListener { adjustHours(-1) }
        binding.sleepTimerHoursPlus.setOnClickListener { adjustHours(1) }
        binding.sleepTimerMinutesMinus.setOnClickListener { adjustMinutes(-1) }
        binding.sleepTimerMinutesPlus.setOnClickListener { adjustMinutes(1) }
        binding.sleepTimerSaveCustomPreset.setOnClickListener { view ->
            exitEditMode()
            normalizeInputs()
            val minutes = selectedMinutes()
            val current = sleepTimerManager.presets.value
            when {
                minutes in current -> {
                    PmMessage.info(activity, R.string.sleep_timer_preset_duplicate, dialog = dialog)
                }
                current.size >= SleepTimerRules.MAX_PRESET_SLOTS -> {
                    PmMessage.info(activity, R.string.sleep_timer_preset_limit_reached, dialog = dialog)
                }
                else -> {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    presetAdapter.markPopIn(minutes)
                    sleepTimerManager.addPreset(minutes)
                }
            }
        }

        binding.sleepTimerDismiss.setOnClickListener { dialog.dismiss() }
        binding.sleepTimerCancelActive.setOnClickListener {
            exitEditMode()
            sleepTimerManager.cancelTimer()
        }
        binding.sleepTimerConfirm.setOnClickListener {
            exitEditMode()
            normalizeInputs()
            sleepTimerManager.startTimer(
                minutes = selectedMinutes(),
                waitCurrentSong = binding.sleepTimerWaitCurrentSongSwitch.isChecked,
            )
            dialog.dismiss()
        }

        fun renderState(state: SleepTimerState) {
            binding.sleepTimerActiveCard.visibility = if (state.active) View.VISIBLE else View.GONE
            binding.sleepTimerConfirm.setText(
                if (state.active) R.string.sleep_timer_update else R.string.sleep_timer_start,
            )
            if (state.waitingForSongEnd) {
                binding.sleepTimerActiveTitle.setText(R.string.sleep_timer_waiting_title)
                binding.sleepTimerRemaining.setText(R.string.sleep_timer_waiting_status)
            } else if (state.enabled) {
                binding.sleepTimerActiveTitle.setText(R.string.sleep_timer_active_title)
                val remaining = SleepTimerRules.formatRemaining(state.remainingSeconds)
                binding.sleepTimerRemaining.text = activity.getString(
                    R.string.sleep_timer_remaining_format,
                    remaining,
                )
            }
            submitPresetGrid()
        }

        renderState(initialState)
        val observationJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { sleepTimerManager.state.collect(::renderState) }
                launch { sleepTimerManager.presets.collect { submitPresetGrid() } }
            }
        }

        dialog.setContentView(binding.root)
        PmBottomSheet.bindAdaptiveIme(
            dialog = dialog,
            contentRoot = binding.root,
            mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            maxHeightFraction = 0.82f,
            alwaysHiddenOnShow = true,
        )
        dialog.setOnShowListener {
            PmBottomSheet.configureAdaptiveExpanded(dialog, maxHeightFraction = 0.82f)
        }
        dialog.setOnDismissListener {
            observationJob.cancel()
            onDismiss?.invoke()
        }
        dialog.setCancelable(true)
        dialog.show()
        PmMessage.register(dialog)
    }

    private class PresetGridAdapter(
        private val activity: AppCompatActivity,
        private val onPresetClick: (Int) -> Unit,
        private val onPresetLongClick: (View) -> Unit,
        private val onDeleteClick: (View, Int) -> Unit,
        private val onAddClick: () -> Unit,
    ) : ListAdapter<PresetGridItem, PresetGridAdapter.ViewHolder>(DIFF_CALLBACK) {

        private val density = activity.resources.displayMetrics.density
        private var pendingPopInMinutes: Int? = null
        private val popInInterpolator = OvershootInterpolator(1.35f)
        private val dashedBorderColor = ColorUtils.setAlphaComponent(
            MaterialColors.getColor(
                activity,
                com.google.android.material.R.attr.colorOnSurfaceVariant,
                Color.GRAY,
            ),
            128,
        )

        fun markPopIn(minutes: Int) {
            pendingPopInMinutes = minutes
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemSleepTimerPresetBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class ViewHolder(
            private val binding: ItemSleepTimerPresetBinding,
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(item: PresetGridItem) {
                when (item) {
                    is PresetGridItem.Preset -> bindPreset(item)
                    PresetGridItem.AddButton -> bindAddButton()
                }
            }

            private fun bindPreset(item: PresetGridItem.Preset) {
                binding.sleepTimerAddCircle.isVisible = false
                binding.sleepTimerPresetCircle.isVisible = true
                binding.sleepTimerPresetNumber.text = item.minutes.toString()
                binding.sleepTimerPresetCircle.contentDescription =
                    activity.getString(R.string.sleep_timer_preset_minutes, item.minutes)

                // 无边框渐变圆形背景
                binding.sleepTimerPresetCircle.background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    paletteForMinutes(item.minutes),
                ).apply {
                    shape = GradientDrawable.OVAL
                }

                val targetScale = if (item.selected && !item.editing) 1.07f else 1f
                binding.sleepTimerPresetCircle.animate().cancel()
                if (pendingPopInMinutes == item.minutes) {
                    pendingPopInMinutes = null
                    binding.sleepTimerPresetCircle.scaleX = 0.35f
                    binding.sleepTimerPresetCircle.scaleY = 0.35f
                    binding.sleepTimerPresetCircle.alpha = 0f
                    binding.sleepTimerPresetCircle.animate()
                        .scaleX(targetScale)
                        .scaleY(targetScale)
                        .alpha(1f)
                        .setDuration(260L)
                        .setInterpolator(popInInterpolator)
                        .start()
                } else {
                    binding.sleepTimerPresetCircle.scaleX = targetScale
                    binding.sleepTimerPresetCircle.scaleY = targetScale
                    binding.sleepTimerPresetCircle.alpha = 1f
                }
                binding.sleepTimerPresetCircle.elevation = (if (item.selected) 6f else 2f) * density

                binding.sleepTimerPresetCircle.setOnClickListener {
                    onPresetClick(item.minutes)
                }
                binding.sleepTimerPresetCircle.setOnLongClickListener { view ->
                    onPresetLongClick(view)
                    true
                }

                val badge = binding.sleepTimerDeleteBadge
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#FF4D4F"))
                }
                badge.contentDescription =
                    activity.getString(R.string.sleep_timer_delete_preset_cd, item.minutes)
                badge.setOnClickListener { view ->
                    onDeleteClick(view, item.minutes)
                }

                if (item.editing) {
                    if (!badge.isVisible) {
                        badge.visibility = View.VISIBLE
                        badge.scaleX = 0.2f
                        badge.scaleY = 0.2f
                        badge.alpha = 0f
                        badge.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(160L)
                            .start()
                    } else {
                        badge.animate().cancel()
                        badge.scaleX = 1f
                        badge.scaleY = 1f
                        badge.alpha = 1f
                    }
                } else {
                    badge.animate().cancel()
                    badge.visibility = View.GONE
                }
            }

            private fun bindAddButton() {
                binding.sleepTimerPresetCircle.isVisible = false
                binding.sleepTimerDeleteBadge.animate().cancel()
                binding.sleepTimerDeleteBadge.isVisible = false
                binding.sleepTimerAddCircle.isVisible = true
                binding.sleepTimerAddCircle.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(
                        (1.5f * density).roundToInt().coerceAtLeast(1),
                        dashedBorderColor,
                        5f * density,
                        4f * density,
                    )
                }
                binding.sleepTimerAddCircle.setOnClickListener { onAddClick() }
            }
        }

        private companion object {
            val DIFF_CALLBACK = object : DiffUtil.ItemCallback<PresetGridItem>() {
                override fun areItemsTheSame(
                    oldItem: PresetGridItem,
                    newItem: PresetGridItem,
                ): Boolean = when {
                    oldItem is PresetGridItem.Preset && newItem is PresetGridItem.Preset ->
                        oldItem.minutes == newItem.minutes
                    oldItem is PresetGridItem.AddButton && newItem is PresetGridItem.AddButton -> true
                    else -> false
                }

                override fun areContentsTheSame(
                    oldItem: PresetGridItem,
                    newItem: PresetGridItem,
                ): Boolean = oldItem == newItem
            }
        }
    }
}
