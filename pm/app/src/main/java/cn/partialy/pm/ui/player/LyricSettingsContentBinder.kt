package cn.partialy.pm.ui.player

import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.google.android.material.bottomsheet.BottomSheetDialog
import cn.partialy.pm.R
import cn.partialy.pm.activity.LyricColorPresetsActivity
import cn.partialy.pm.activity.LyricFontPickerActivity
import cn.partialy.pm.activity.StatusBarLyricSettingsActivity
import cn.partialy.pm.databinding.BottomSheetLyricSettingsBinding
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.statusbarlyric.StatusBarLyricPrefs
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.lyricstyle.LyricColorPresetRegistry
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfigRepository
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.player.lyricstyle.LyricRenderFps
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsBottomSheet
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsMeta
import cn.partialy.pm.utils.LyricDisplayPrefs
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Shared controls for the standalone lyric settings page and player Sheet. */
internal class LyricSettingsContent(
    val preview: LyricPreviewController,
    val steppers: List<LyricSettingsStepper>,
    val reload: () -> Unit,
) {
    fun resume() { reload(); preview.setVisible(true) }
    fun stop() { steppers.forEach { it.stop(); it.commit() }; preview.setVisible(false) }
    fun release() { stop(); preview.release() }
}

internal object LyricSettingsContentBinder {
    fun bind(
        activity: ComponentActivity,
        binding: BottomSheetLyricSettingsBinding,
        isHostVisible: () -> Boolean,
        onChanged: () -> Unit,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ): LyricSettingsContent {
        val preview = LyricPreviewController(
            binding.lyricSettingsPreview.previewNormalLyrics,
            binding.lyricSettingsPreview.previewKaraokeLyrics,
            binding.lyricSettingsPreview.previewAccompanistLyrics,
        )
        fun notifyChanged() {
            preview.applyStyle(
                style = LyricDisplayPrefs.readStyle(activity, scope),
                useWordLyrics = LyricDisplayPrefs.isUseWordLyricEnabled(activity, scope),
                effectConfig = LyricEffectConfigRepository.read(activity, scope),
                secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(activity, scope),
            )
            onChanged()
        }

        fun secondaryModeLabel(mode: SecondaryLyricMode): String = when (mode) {
            SecondaryLyricMode.TRANSLATION -> activity.getString(R.string.lyric_settings_secondary_translation)
            SecondaryLyricMode.ROMANIZATION -> activity.getString(R.string.lyric_settings_secondary_romanization)
            SecondaryLyricMode.OFF -> activity.getString(R.string.lyric_settings_secondary_off)
        }

        val dm = activity.resources.displayMetrics.density
        val selectedChipSize = (22 * dm).toInt().coerceAtLeast(1)
        val normalChipSize = (28 * dm).toInt().coerceAtLeast(1)
        val chipMargin = (6 * dm).toInt()
        val selectedStroke = (2.5f * dm).roundToInt().coerceAtLeast(2)
        val selectedStrokeColor = ContextCompat.getColor(activity, R.color.blue_selected)

        var syncing = true

        fun ovalDrawable(fillColor: Int, selected: Boolean): GradientDrawable {
            return GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fillColor)
                val stroke = if (selected) selectedStroke else 0
                val strokeColor = if (selected) selectedStrokeColor else Color.TRANSPARENT
                setStroke(stroke, strokeColor)
            }
        }

        fun addColorChip(
            row: LinearLayout,
            fillColor: Int,
            selected: Boolean,
            onClick: () -> Unit,
        ) {
            val v = View(activity).apply {
                val chipSize = if (selected) selectedChipSize else normalChipSize
                layoutParams = LinearLayout.LayoutParams(chipSize, chipSize).apply {
                    marginStart = chipMargin
                    marginEnd = chipMargin
                }
                background = ovalDrawable(fillColor, selected)
                setOnClickListener {
                    if (syncing) return@setOnClickListener
                    onClick()
                }
            }
            row.addView(v)
        }

        fun rebuildNormalChips(selectedRgb: Int) {
            val row = binding.lyricSettingsNormalColorRow
            row.removeAllViews()
            val presets = LyricDisplayPrefs.getNormalColorRgbPresets(activity)
            presets.forEach { rgb ->
                addColorChip(row, rgb, selected = rgb == selectedRgb) {
                    val s = LyricDisplayPrefs.readStyle(activity, scope).copy(
                        normalColorArgb = Color.rgb(Color.red(rgb), Color.green(rgb), Color.blue(rgb)),
                    )
                    LyricDisplayPrefs.writeStyle(activity, s, scope)
                    rebuildNormalChips(rgb)
                    notifyChanged()
                }
            }
        }

        fun rebuildCurrentChips(selectedArgb: Int) {
            val row = binding.lyricSettingsCurrentColorRow
            row.removeAllViews()
            val presets = LyricDisplayPrefs.getCurrentColorArgbPresets(activity)
            presets.forEach { argb ->
                addColorChip(row, argb, selected = argb == selectedArgb) {
                    val s = LyricDisplayPrefs.readStyle(activity, scope).copy(currentColorArgb = argb)
                    LyricDisplayPrefs.writeStyle(activity, s, scope)
                    rebuildCurrentChips(argb)
                    notifyChanged()
                }
            }
        }

        fun updateIntInput(view: TextView, value: Int) {
            val text = value.toString()
            if (view.text?.toString() != text) view.text = text
        }

        fun updateOpacityUi(value: Int) {
            val clamped = value.coerceIn(0, 100)
            binding.lyricSettingsOpacityValueText.text = binding.root.context.getString(
                R.string.common_percent_value,
                clamped,
            )
            if (binding.lyricSettingsOpacitySlider.progress != clamped) {
                binding.lyricSettingsOpacitySlider.progress = clamped
            }
        }

        fun applyFontSizeFromUser(value: Int) {
            val clamped = value.coerceIn(12, 70)
            updateIntInput(binding.lyricSettingsFontSizeInput, clamped)
            if (syncing) return
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(textSizeSp = clamped.toFloat())
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        fun applyOpacityFromUser(value: Int) {
            val clamped = value.coerceIn(0, 100)
            updateOpacityUi(clamped)
            if (syncing) return
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(inactiveOpacityPercent = clamped)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        fun updateBlurStrengthUi(strength: Int, enabled: Boolean) {
            val clamped = strength.coerceIn(LyricDisplayStyle.MIN_BLUR_STRENGTH, LyricDisplayStyle.MAX_BLUR_STRENGTH)
            binding.lyricSettingsBlurStrengthValueText.text = clamped.toString()
            val progress = clamped - LyricDisplayStyle.MIN_BLUR_STRENGTH
            if (binding.lyricSettingsBlurStrengthSlider.progress != progress) {
                binding.lyricSettingsBlurStrengthSlider.progress = progress
            }
            binding.lyricSettingsBlurStrengthContainer.visibility = if (enabled) View.VISIBLE else View.GONE
        }

        fun applyBlurStrengthFromUser(progress: Int) {
            val strength = (progress + LyricDisplayStyle.MIN_BLUR_STRENGTH)
                .coerceIn(LyricDisplayStyle.MIN_BLUR_STRENGTH, LyricDisplayStyle.MAX_BLUR_STRENGTH)
            updateBlurStrengthUi(strength, binding.lyricSettingsInactiveBlurSwitch.isChecked)
            if (syncing) return
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(inactiveLineBlurStrength = strength)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        fun applyCurrentEnlargedDxFromUser(value: Int) {
            val clamped = value.coerceIn(2, 8)
            updateIntInput(binding.lyricSettingsCurrentEnlargedDxInput, clamped)
            if (syncing) return
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(currentLineEnlargedDxSp = clamped)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        val fontStepper = LyricSettingsStepper(
            binding.lyricSettingsFontSizeInput,
            binding.lyricSettingsFontSizeMinus,
            binding.lyricSettingsFontSizePlus,
            12..70,
            LyricDisplayPrefs.readStyle(activity, scope).textSizeSp.roundToInt(),
            ::applyFontSizeFromUser,
        )
        val enlargedStepper = LyricSettingsStepper(
            binding.lyricSettingsCurrentEnlargedDxInput,
            binding.lyricSettingsCurrentEnlargedDxMinus,
            binding.lyricSettingsCurrentEnlargedDxPlus,
            2..8,
            LyricDisplayPrefs.readStyle(activity, scope).currentLineEnlargedDxSp,
            ::applyCurrentEnlargedDxFromUser,
        )

        fun loadUiFromPrefs() {
            syncing = true
            LyricDisplayPrefs.ensureStyleColorsMatchPresets(activity, scope)
            val style = LyricDisplayPrefs.readStyle(activity, scope)
            val nr = Color.rgb(
                Color.red(style.normalColorArgb),
                Color.green(style.normalColorArgb),
                Color.blue(style.normalColorArgb),
            )

            fontStepper.setValue(style.textSizeSp.roundToInt())
            updateOpacityUi(style.inactiveOpacityPercent.coerceIn(0, 100))
            binding.lyricSettingsInactiveBlurSwitch.isChecked = style.inactiveLineBlurEnabled
            updateBlurStrengthUi(style.inactiveLineBlurStrength, style.inactiveLineBlurEnabled)
            enlargedStepper.setValue(style.currentLineEnlargedDxSp)
            binding.lyricSettingsBoldSwitch.isChecked = style.currentLineBold
            binding.lyricSettingsAllBoldSwitch.isChecked = style.allLinesBold
            binding.lyricSettingsCurrentEnlargedSwitch.isChecked = style.currentLineEnlarged
            binding.lyricSettingsWordScaleSwitch.isChecked = style.wordScaleEnabled
            binding.lyricSettingsCoverParticleSwitch.isChecked =
                LyricDisplayPrefs.isCoverLyricParticleEnabled(activity, scope)
            binding.lyricSettingsOutroEffectSwitch.isChecked =
                LyricDisplayPrefs.isOutroEffectEnabled(activity, scope)
            binding.lyricSettingsUseWordLyricSwitch.isChecked =
                LyricDisplayPrefs.isUseWordLyricEnabled(activity, scope)
            binding.lyricSettingsSecondaryValue.text =
                secondaryModeLabel(LyricDisplayPrefs.getSecondaryLyricMode(activity, scope))
            binding.lyricSettingsStatusBarSwitch.isChecked = StatusBarLyricPrefs.isEnabled(activity)
            binding.lyricSettingsFontValue.text =
                LyricFontManager.getInstance(activity).currentActiveTypeface().displayName

            val effectConfig = LyricEffectConfigRepository.read(activity, scope)
            binding.lyricSettingsStyleValue.text =
                LyricStyleParamsMeta.styleLabel(activity, effectConfig.styleId)
            binding.lyricSettingsStyleParamsRow.visibility =
                if (effectConfig.styleId.hasParameters) View.VISIBLE else View.GONE
            binding.lyricSettingsFpsRow.visibility =
                if (effectConfig.styleId == LyricEffectStyleId.ACCOMPANIST) View.GONE else View.VISIBLE
            binding.lyricSettingsFpsValue.text =
                LyricStyleParamsMeta.fpsShortLabel(activity, effectConfig.fps)

            when (style.alignment) {
                LyricAlignment.START -> binding.lyricSettingsAlignGroup.setSelectedId("lyricSettingsAlignStart")
                LyricAlignment.CENTER -> binding.lyricSettingsAlignGroup.setSelectedId("lyricSettingsAlignCenter")
                LyricAlignment.END -> binding.lyricSettingsAlignGroup.setSelectedId("lyricSettingsAlignEnd")
            }

            rebuildNormalChips(nr)
            rebuildCurrentChips(style.currentColorArgb)
            syncing = false
            notifyChanged()
        }

        binding.lyricSettingsBoldSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(currentLineBold = isChecked)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        binding.lyricSettingsAllBoldSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(allLinesBold = isChecked)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        binding.lyricSettingsStatusBarSettingsButton.setOnClickListener {
            preview.setVisible(false)
            fontStepper.stop()
            enlargedStepper.stop()
            StatusBarLyricSettingsActivity.start(activity)
        }

        binding.lyricSettingsFontRow.setOnClickListener {
            preview.setVisible(false)
            fontStepper.stop()
            enlargedStepper.stop()
            LyricFontPickerActivity.start(activity)
        }

        binding.lyricSettingsStyleRow.setOnClickListener {
            fontStepper.stop()
            enlargedStepper.stop()
            val current = LyricEffectConfigRepository.read(activity, scope)
            val options = LyricStyleParamsMeta.styleOptions(activity)
            val selectedIndex = options.indexOfFirst { it.id == current.styleId.id }.coerceAtLeast(0)
            activity.lifecycleScope.launch {
                val picked = showSettingsOptionPicker(
                    context = activity,
                    title = activity.getString(R.string.lyric_settings_style_picker_title),
                    options = options,
                    selectedIndex = selectedIndex,
                ) ?: return@launch
                val nextStyle = LyricEffectStyleId.fromId(picked.id)
                LyricEffectConfigRepository.update(activity, scope) { it.withStyle(nextStyle) }
                loadUiFromPrefs()
            }
        }

        binding.lyricSettingsStyleParamsRow.setOnClickListener {
            val current = LyricEffectConfigRepository.read(activity, scope)
            if (!current.styleId.hasParameters) return@setOnClickListener
            preview.setVisible(false)
            fontStepper.stop()
            enlargedStepper.stop()
            LyricStyleParamsBottomSheet.show(
                activity = activity,
                styleId = current.styleId,
                onChanged = onChanged,
                onDismissed = {
                    if (isHostVisible()) {
                        loadUiFromPrefs()
                        preview.setVisible(true)
                    }
                },
                scope = scope,
            )
        }

        binding.lyricSettingsFpsRow.setOnClickListener {
            fontStepper.stop()
            enlargedStepper.stop()
            val current = LyricEffectConfigRepository.read(activity, scope)
            val options = LyricStyleParamsMeta.fpsOptions(activity)
            val selectedIndex = options.indexOfFirst { it.id == current.fps.toString() }.coerceAtLeast(0)
            activity.lifecycleScope.launch {
                val picked = showSettingsOptionPicker(
                    context = activity,
                    title = activity.getString(R.string.lyric_settings_fps_picker_title),
                    options = options,
                    selectedIndex = selectedIndex,
                ) ?: return@launch
                val nextFps = LyricRenderFps.normalize(picked.id.toIntOrNull() ?: LyricRenderFps.DEFAULT)
                LyricEffectConfigRepository.update(activity, scope) { it.copy(fps = nextFps) }
                loadUiFromPrefs()
            }
        }

        fun openDefaultColorPresets(slotKey: String) {
            preview.setVisible(false)
            fontStepper.stop()
            enlargedStepper.stop()
            LyricColorPresetsActivity.start(
                activity,
                styleId = LyricEffectStyleId.DEFAULT,
                focusSlotKey = slotKey,
            )
        }
        binding.lyricSettingsNormalColorPresetsButton.setOnClickListener {
            openDefaultColorPresets(LyricColorPresetRegistry.SLOT_DEFAULT_NORMAL)
        }
        binding.lyricSettingsCurrentColorPresetsButton.setOnClickListener {
            openDefaultColorPresets(LyricColorPresetRegistry.SLOT_DEFAULT_CURRENT)
        }

        binding.lyricSettingsStatusBarSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            if (isChecked && !Settings.canDrawOverlays(activity)) {
                syncing = true
                binding.lyricSettingsStatusBarSwitch.isChecked = false
                syncing = false
                preview.setVisible(false)
                fontStepper.stop()
                enlargedStepper.stop()
                StatusBarLyricSettingsActivity.start(activity)
                return@setOnCheckedChangeListener
            }
            val current = StatusBarLyricPrefs.read(activity)
            StatusBarLyricPrefs.write(activity, current.copy(enabled = isChecked))
        }

        binding.lyricSettingsUseWordLyricSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            LyricDisplayPrefs.setUseWordLyricEnabled(activity, isChecked, scope)
            notifyChanged()
        }

        binding.lyricSettingsSecondaryRow.setOnClickListener {
            fontStepper.stop()
            enlargedStepper.stop()
            val modes = listOf(
                SecondaryLyricMode.TRANSLATION,
                SecondaryLyricMode.ROMANIZATION,
                SecondaryLyricMode.OFF,
            )
            val options = modes.map { mode ->
                SettingsOption(id = mode.prefValue, label = secondaryModeLabel(mode))
            }
            val current = LyricDisplayPrefs.getSecondaryLyricMode(activity, scope)
            val selectedIndex = modes.indexOf(current).coerceAtLeast(0)
            activity.lifecycleScope.launch {
                val picked = showSettingsOptionPicker(
                    context = activity,
                    title = activity.getString(R.string.lyric_settings_secondary_picker_title),
                    options = options,
                    selectedIndex = selectedIndex,
                ) ?: return@launch
                val nextMode = SecondaryLyricMode.fromPref(picked.id)
                LyricDisplayPrefs.setSecondaryLyricMode(activity, nextMode, scope)
                loadUiFromPrefs()
            }
        }

        binding.lyricSettingsCurrentEnlargedSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(currentLineEnlarged = isChecked)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        binding.lyricSettingsWordScaleSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(wordScaleEnabled = isChecked)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        binding.lyricSettingsCoverParticleSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            LyricDisplayPrefs.setCoverLyricParticleEnabled(activity, isChecked, scope)
            notifyChanged()
        }

        binding.lyricSettingsOutroEffectSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            LyricDisplayPrefs.setOutroEffectEnabled(activity, isChecked, scope)
            notifyChanged()
        }

        binding.lyricSettingsOpacitySlider.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) applyOpacityFromUser(progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    seekBar?.let { applyOpacityFromUser(it.progress) }
                }
            },
        )

        binding.lyricSettingsInactiveBlurSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (syncing) return@setOnCheckedChangeListener
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(inactiveLineBlurEnabled = isChecked)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            updateBlurStrengthUi(s.inactiveLineBlurStrength, isChecked)
            notifyChanged()
        }

        binding.lyricSettingsBlurStrengthSlider.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) applyBlurStrengthFromUser(progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    seekBar?.let { applyBlurStrengthFromUser(it.progress) }
                }
            },
        )

        binding.lyricSettingsAlignGroup.setStyle(PmSegmentStyle.Large)
        binding.lyricSettingsAlignGroup.submitItems(listOf(
            PmSegmentItem("lyricSettingsAlignStart", binding.root.context.getString(R.string.lyric_settings_align_start)),
            PmSegmentItem("lyricSettingsAlignCenter", binding.root.context.getString(R.string.lyric_settings_align_center)),
            PmSegmentItem("lyricSettingsAlignEnd", binding.root.context.getString(R.string.lyric_settings_align_end)),
        ), null, animate = false)
        binding.lyricSettingsAlignGroup.onItemSelected = selection@{ item ->
            if (syncing) return@selection
            val checkedId = item.id
            binding.lyricSettingsAlignGroup.setSelectedId(checkedId)
            if (syncing) return@selection
            val align = when (checkedId) {
                "lyricSettingsAlignStart" -> LyricAlignment.START
                "lyricSettingsAlignEnd" -> LyricAlignment.END
                else -> LyricAlignment.CENTER
            }
            val s = LyricDisplayPrefs.readStyle(activity, scope).copy(alignment = align)
            LyricDisplayPrefs.writeStyle(activity, s, scope)
            notifyChanged()
        }

        loadUiFromPrefs()
        return LyricSettingsContent(preview, listOf(fontStepper, enlargedStepper), ::loadUiFromPrefs)
    }
}
