package cn.partialy.pm.activity

import cn.partialy.pm.ui.widget.PmSegmentStyle
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.audioeffect.AudioEffectPreset
import cn.partialy.pm.audioeffect.AudioEffectState
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.audioeffect.model.AudioEffectsStateV2
import cn.partialy.pm.audioeffect.model.DspRuntimeStatus
import cn.partialy.pm.audioeffect.model.ReverbMode
import cn.partialy.pm.databinding.ActivityAudioEffectsBinding
import cn.partialy.pm.databinding.ActivityAudioEffectsRefreshedBinding
import cn.partialy.pm.ui.audioeffect.DspUiFormatters
import cn.partialy.pm.ui.audioeffect.PeqCurveMath
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt

@AndroidEntryPoint
class AudioEffectsActivity : BaseActivity() {
    @Inject lateinit var audioEffectsManager: AudioEffectsManager

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null
    private var refreshedBinding: ActivityAudioEffectsRefreshedBinding? = null
    private var classicBinding: ActivityAudioEffectsBinding? = null
    private var advancedControls: DspAdvancedControls? = null
    private val eqRows = mutableListOf<EqControlRow>()
    private var rendering = false
    private var advancedSpatialExpanded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            val rb = ActivityAudioEffectsRefreshedBinding.inflate(layoutInflater)
            refreshedBinding = rb
            setDrawerContentView(rb.root, savedInstanceState)
            super.onCreate(savedInstanceState)
            setupRefreshed(rb)
        } else {
            val cb = ActivityAudioEffectsBinding.inflate(layoutInflater)
            classicBinding = cb
            setDrawerContentView(cb.root, savedInstanceState)
            super.onCreate(savedInstanceState)
            setupClassic(cb)
        }
    }

    override fun onResume() {
        super.onResume()
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        header?.refresh()
        advancedControls?.renderCompare()
        refreshedBinding?.let { renderRefreshed(it, audioEffectsManager.stateV2.value, audioEffectsManager.runtimeStatus.value) }
    }

    override fun onStop() {
        audioEffectsManager.setAbBypass(false)
        audioEffectsManager.flushPendingSave()
        super.onStop()
    }

    override fun onDestroy() {
        header?.release()
        super.onDestroy()
    }

    // ==================== 焕新布局（方案 A 无框直铺 + 实时频响曲线） ====================

    private fun setupRefreshed(rb: ActivityAudioEffectsRefreshedBinding) {
        header = SettingsHeaderController(this, rb.root, rb.audioEffectsScroll)
        rb.toolbar.setTitle(R.string.audio_effects_title)
        rb.toolbar.setNavigationOnClickListener { finish() }

        rb.overviewCurveView.apply {
            compact = true
            interactive = false
            showNodes = true
            includeTone = true
        }
        rb.overviewStageCard.setOnClickListener {
            AudioEffectModuleActivity.start(this, DspControlPage.PEQ)
        }

        rb.masterSwitchRow.setOnClickListener { rb.masterEnableSwitch.toggle() }
        rb.masterEnableSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) audioEffectsManager.setEnabled(checked)
        }

        rb.abToggleButton.setStyle(PmSegmentStyle.Compact.copy(heightDp = 32f))
        rb.abToggleButton.onItemSelected = selection@{ item ->
            val enabled = audioEffectsManager.stateV2.value.config.enabled
            if (!enabled) {
                PmMessage.info(this, "请先开启软件 DSP 音效总开关")
                return@selection
            }
            val nextBypass = item.id == "original"
            audioEffectsManager.setAbBypass(nextBypass)
            renderRefreshed(rb, audioEffectsManager.stateV2.value, audioEffectsManager.runtimeStatus.value)
            PmMessage.info(this, if (nextBypass) "已切至 A/B 临时原声" else "已切回当前音效配置")
        }

        rb.btnSavePreset.setOnClickListener { showSavePresetDialog() }

        rb.rowBasicTuning.setOnClickListener { AudioEffectModuleActivity.start(this, DspControlPage.BASIC) }
        rb.rowModulePeq.setOnClickListener { AudioEffectModuleActivity.start(this, DspControlPage.PEQ) }
        rb.rowModuleTone.setOnClickListener { AudioEffectModuleActivity.start(this, DspControlPage.TONE) }
        rb.rowModuleSpatial.setOnClickListener { AudioEffectModuleActivity.start(this, DspControlPage.SPATIAL) }
        rb.rowModuleReverb.setOnClickListener { AudioEffectModuleActivity.start(this, DspControlPage.REVERB) }
        rb.rowModuleOutput.setOnClickListener { AudioEffectModuleActivity.start(this, DspControlPage.OUTPUT) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    audioEffectsManager.stateV2.collect { v2 ->
                        renderRefreshed(rb, v2, audioEffectsManager.runtimeStatus.value)
                    }
                }
                launch {
                    audioEffectsManager.runtimeStatus.collect { status ->
                        renderRefreshedStatus(rb, audioEffectsManager.stateV2.value, status)
                    }
                }
            }
        }
    }

    private fun renderRefreshed(
        rb: ActivityAudioEffectsRefreshedBinding,
        stateV2: AudioEffectsStateV2,
        runtimeStatus: DspRuntimeStatus,
    ) {
        rendering = true
        try {
            val cfg = stateV2.config
            val enabled = cfg.enabled
            val abBypass = audioEffectsManager.configSource.snapshot().abBypass
            val effectiveBypass = !enabled || abBypass

            rb.masterEnableSwitch.isChecked = enabled
            rb.dspBodyContainer.alpha = if (enabled) 1f else 0.48f

            renderRefreshedStatus(rb, stateV2, runtimeStatus)

            val peak = rb.overviewCurveView.setState(config = cfg, bypass = effectiveBypass, selectedBand = -1)
            val effectivePeak = if (effectiveBypass) 0.0 else peak + cfg.output.preampDb
            rb.overviewPeakBadge.text = if (effectiveBypass) {
                "原声直通 0.0 dB"
            } else {
                "峰值 ${PeqCurveMath.formatDb(effectivePeak)}"
            }
            val peakRisk = !effectiveBypass && effectivePeak > 5.5 && !cfg.output.antiClippingEnabled
            rb.overviewPeakBadge.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (peakRisk) R.color.settings_tone_rose_fg else R.color.settings_tone_sky_fg,
                ),
            )

            // 激活状态微标
            val roomMeta = DspUiFormatters.roomMeta(cfg.reverb.mode)
            val eqActive = cfg.peq.bands.any { it.enabled && abs(it.gainDb) > 0.05 } ||
                cfg.peq.hpfEnabled || cfg.peq.lpfEnabled
            val toneActive = cfg.tone.bassBoost > 0 || cfg.tone.vocalClarity > 0 ||
                cfg.tone.trebleAir > 0 || cfg.tone.analogWarmth > 0 ||
                cfg.tone.bassPunch > 0 || cfg.tone.deEsser > 0 || cfg.tone.transientAttack > 0
            val spatialActive = cfg.spatial.width > 0 || cfg.spatial.crossfeed > 0 ||
                cfg.spatial.depth > 0 || cfg.spatial.spatialDelayUs > 0 || cfg.spatial.rotation > 0
            val reverbActive = cfg.reverb.mode != ReverbMode.NONE && cfg.reverb.wet > 0
            val widthPct = (100 + cfg.spatial.width / 12.5).roundToInt()

            renderActiveTags(
                rb.activeTagsContainer,
                listOf(
                    (if (eqActive) "PEQ 均衡" else "PEQ 平直") to (eqActive && !effectiveBypass),
                    (if (toneActive) "音色增强" else "音色原态") to (toneActive && !effectiveBypass),
                    (if (spatialActive) "声场 $widthPct%" else "声场标准") to (spatialActive && !effectiveBypass),
                    (if (reverbActive) "${roomMeta.label} ${(cfg.reverb.wet / 10.0).roundToInt()}%" else "无混响") to (reverbActive && !effectiveBypass),
                ),
            )

            // 预设横滑条
            renderRefreshedPresets(rb.presetChipsContainer, stateV2)

            // 模块实时摘要
            val bassPct = (cfg.tone.bassBoost / 10.0).roundToInt()
            val vocalPct = (cfg.tone.vocalClarity / 10.0).roundToInt()
            rb.subBasicTuning.text = "10 段推子 · 低音 $bassPct% · 人声 $vocalPct% · 声场 $widthPct%"

            val enabledBands = cfg.peq.bands.count { it.enabled }
            val fltNote = listOfNotNull(
                if (cfg.peq.hpfEnabled) "HPF ${cfg.peq.hpfHz.roundToInt()}Hz" else null,
                if (cfg.peq.lpfEnabled) "LPF ${PeqCurveMath.formatHzShort(cfg.peq.lpfHz)}" else null,
            ).joinToString(" / ")
            rb.subModulePeq.text = if (fltNote.isNotEmpty()) {
                "$enabledBands 段启用 · $fltNote"
            } else {
                "$enabledBands 段启用 · 支持 5 种滤波类型与 A/B/C 槽位"
            }
            bindModuleValue(rb.valModulePeq, if (eqActive) "已调校" else "平直", eqActive)

            rb.subModuleTone.text =
                "低音中心 ${cfg.tone.bassFrequencyHz} Hz · 空气感 ${(cfg.tone.trebleAir / 10.0).roundToInt()}% · 暖度 ${(cfg.tone.analogWarmth / 10.0).roundToInt()}%"
            bindModuleValue(rb.valModuleTone, if (toneActive) "已增强" else "原态", toneActive)

            rb.subModuleSpatial.text =
                "中心保留 ${cfg.spatial.centerRetention}% · 交叉馈送 ${(cfg.spatial.crossfeed / 10.0).roundToInt()}% · 纵深 ${(cfg.spatial.depth / 10.0).roundToInt()}%"
            bindModuleValue(rb.valModuleSpatial, if (spatialActive) "宽 $widthPct%" else "默认", spatialActive)

            rb.subModuleReverb.text = if (reverbActive) {
                "${roomMeta.desc} · 预延迟 ${cfg.reverb.preDelayMs} ms · 阻尼 ${(cfg.reverb.damping / 10.0).roundToInt()}%"
            } else {
                "7 种建筑声学房型 · 干湿比 / 预延迟 / 高频阻尼"
            }
            bindModuleValue(
                rb.valModuleReverb,
                if (reverbActive) "${roomMeta.label} ${(cfg.reverb.wet / 10.0).roundToInt()}%" else "关闭",
                reverbActive,
            )

            rb.subModuleOutput.text = String.format(
                Locale.US,
                "前级 %s · 响度 +%.1f dB · 平衡 %s",
                PeqCurveMath.formatDb(cfg.output.preampDb),
                cfg.output.loudnessGainDb,
                DspUiFormatters.formatBalanceShort(cfg.output.balance),
            )
            bindModuleValue(
                rb.valModuleOutput,
                if (cfg.output.antiClippingEnabled) "防削波开" else "已关闭",
                cfg.output.antiClippingEnabled,
            )
        } finally {
            rendering = false
        }
    }

    private fun renderRefreshedStatus(
        rb: ActivityAudioEffectsRefreshedBinding,
        stateV2: AudioEffectsStateV2,
        status: DspRuntimeStatus,
    ) {
        val enabled = stateV2.config.enabled
        val abBypass = audioEffectsManager.configSource.snapshot().abBypass
        DspUiFormatters.bindAbSegments(rb.abToggleButton, enabled, abBypass)
        rb.runtimeStatusText.text = DspUiFormatters.formatRuntimeStatus(status, enabled, abBypass)
        val dotColor = when {
            !enabled -> ContextCompat.getColor(this, R.color.search_text_tertiary)
            abBypass -> ContextCompat.getColor(this, R.color.settings_storage_seg_request)
            else -> ContextCompat.getColor(this, R.color.settings_refreshed_live_dot)
        }
        rb.runtimeDot.backgroundTintList = ColorStateList.valueOf(dotColor)
    }

    private fun renderActiveTags(container: LinearLayout, tags: List<Pair<String, Boolean>>) {
        container.removeAllViews()
        tags.forEachIndexed { idx, (label, on) ->
            val tv = TextView(this).apply {
                text = label
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setBackgroundResource(R.drawable.bg_settings_badge_pill)
                setTextColor(
                    ContextCompat.getColor(
                        this@AudioEffectsActivity,
                        if (on) R.color.search_brand else R.color.search_text_secondary,
                    ),
                )
            }
            container.addView(
                tv,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (idx > 0) marginStart = dp(6) },
            )
        }
    }

    private fun renderRefreshedPresets(container: LinearLayout, stateV2: AudioEffectsStateV2) {
        container.removeAllViews()
        val presets = audioEffectsManager.availablePresets(audioEffectsManager.state.value)
        presets.forEach { preset ->
            val selected = preset.id == stateV2.selectedPresetId
            val chip = DspUiFormatters.createChip(this, preset.name, selected) {
                audioEffectsManager.selectPreset(preset.id)
            }
            if (!preset.builtIn && preset.id != AudioEffectPreset.ID_MANUAL) {
                chip.setOnLongClickListener {
                    confirmDeletePreset(preset.id, preset.name)
                    true
                }
            }
            container.addView(chip)
        }
    }

    private fun confirmDeletePreset(id: String, name: String) {
        PmMinimalDialog.show(
            context = this,
            title = "删除自定义预设",
            message = "确定删除自定义音效预设「$name」吗？",
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.dialog_ok),
            confirmColor = ContextCompat.getColor(this, R.color.red),
            onConfirm = {
                audioEffectsManager.deleteCustomPreset(id)
                PmMessage.success(this, "已删除预设「$name」")
            },
        )
    }

    private fun bindModuleValue(tv: TextView, text: CharSequence, accent: Boolean) {
        tv.text = text
        tv.setTextColor(
            ContextCompat.getColor(
                this,
                if (accent) R.color.search_brand else R.color.search_text_secondary,
            ),
        )
        tv.setTypeface(null, if (accent) Typeface.BOLD else Typeface.NORMAL)
    }

    // ==================== 经典布局（保持原有实现零回归） ====================

    private fun setupClassic(cb: ActivityAudioEffectsBinding) {
        setSupportActionBar(cb.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowTitleEnabled(false)
        cb.toolbar.title = getString(R.string.audio_effects_title)
        cb.toolbar.setNavigationOnClickListener { finish() }

        setupEqRows(cb)
        setupClassicListeners(cb)
        val content = cb.effectsContent
        for (index in 2 until content.childCount) content.getChildAt(index).visibility = View.GONE
        val parent = cb.savePresetButton.parent as LinearLayout
        fun addPage(title: Int, open: () -> Unit) {
            val row = layoutInflater.inflate(R.layout.item_settings_row, parent, false)
            row.findViewById<TextView>(R.id.titleTextView).setText(title)
            row.findViewById<android.widget.ImageView>(R.id.iconImageView).setImageResource(R.drawable.ic_equalizer_24)
            row.setOnClickListener { open() }
            parent.addView(row, parent.indexOfChild(cb.savePresetButton))
        }
        addPage(R.string.settings_basic_tuning) { AudioEffectModuleActivity.start(this, DspControlPage.BASIC) }
        addPage(R.string.settings_advanced_tuning) { AudioEffectAdvancedActivity.start(this) }
        val controls = DspAdvancedControls(this, audioEffectsManager, parent).also { advancedControls = it }

        lifecycleScope.launch { audioEffectsManager.stateV2.collect { controls.render(it) } }
        lifecycleScope.launch { audioEffectsManager.runtimeStatus.collect { controls.renderStatus(it) } }
        lifecycleScope.launch { audioEffectsManager.state.collect { renderClassicState(cb, it) } }
    }

    private fun setupClassicListeners(cb: ActivityAudioEffectsBinding) {
        cb.audioEffectEnabledSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) audioEffectsManager.setEnabled(checked)
        }
        cb.bassSeekBar.setOnSeekBarChangeListener(simpleSeekListener { value ->
            audioEffectsManager.updateBass(value)
        })
        cb.vocalSeekBar.setOnSeekBarChangeListener(simpleSeekListener { value ->
            audioEffectsManager.updateVocal(value)
        })
        cb.stereoWidthSeekBar.setOnSeekBarChangeListener(simpleSeekListener { value ->
            audioEffectsManager.updateStereoWidth(value + AudioEffectState.STEREO_WIDTH_MIN)
        })
        cb.centerRetentionSeekBar.setOnSeekBarChangeListener(simpleSeekListener { value ->
            audioEffectsManager.updateCenterRetention(value + AudioEffectState.CENTER_RETENTION_MIN)
        })
        cb.spatialDelaySeekBar.setOnSeekBarChangeListener(simpleSeekListener { value ->
            audioEffectsManager.updateSpatialDelayUs(value)
        })
        cb.bassMonoProtectSeekBar.setOnSeekBarChangeListener(simpleSeekListener { value ->
            audioEffectsManager.updateBassMonoProtectHz(
                AudioEffectState.BASS_MONO_PROTECT_OPTIONS_HZ.getOrElse(value) {
                    AudioEffectState.BASS_MONO_PROTECT_DEFAULT_HZ
                },
            )
        })
        cb.advancedSpatialHeader.setOnClickListener {
            advancedSpatialExpanded = !advancedSpatialExpanded
            renderAdvancedSpatialVisibility(cb)
        }
        cb.savePresetButton.setOnClickListener { showSavePresetDialog() }
    }

    private fun setupEqRows(cb: ActivityAudioEffectsBinding) {
        cb.eqControlsContainer.removeAllViews()
        AudioEffectState.EQ_FREQUENCIES_HZ.forEachIndexed { index, frequency ->
            val row = createEqRow(index, frequency)
            eqRows += row
            cb.eqControlsContainer.addView(row.root)
        }
    }

    private fun createEqRow(index: Int, frequency: Int): EqControlRow {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(0, dp(4), 0, dp(4))
        }
        val label = TextView(this).apply {
            text = formatFrequency(frequency)
            setTextColor(ContextCompat.getColor(this@AudioEffectsActivity, R.color.text_secondary))
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(label, LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT))

        val seekBar = SeekBar(this).apply {
            max = AudioEffectState.EQ_MAX_DB - AudioEffectState.EQ_MIN_DB
            progress = -AudioEffectState.EQ_MIN_DB
            progressDrawable = ContextCompat.getDrawable(this@AudioEffectsActivity, R.drawable.bg_lyric_settings_seekbar_progress)
            thumb = ContextCompat.getDrawable(this@AudioEffectsActivity, R.drawable.bg_lyric_settings_seekbar_thumb)
            splitTrack = false
            thumbOffset = dp(6)
            setOnSeekBarChangeListener(simpleSeekListener { progress ->
                val gain = progress + AudioEffectState.EQ_MIN_DB
                audioEffectsManager.updateEqGain(index, gain)
            })
        }
        root.addView(seekBar, LinearLayout.LayoutParams(0, dp(36), 1f))

        val value = TextView(this).apply {
            text = formatDb(0)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setTextColor(ContextCompat.getColor(this@AudioEffectsActivity, R.color.blue_selected))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(value, LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.WRAP_CONTENT))
        return EqControlRow(root, seekBar, value)
    }

    private fun renderClassicState(cb: ActivityAudioEffectsBinding, state: AudioEffectState) {
        rendering = true
        cb.audioEffectEnabledSwitch.isChecked = state.enabled
        renderClassicPresetRow(cb, state)
        renderEqRows(state)
        renderStrengthControls(cb, state)
        renderSpatialControls(cb, state)
        renderAdvancedSpatialVisibility(cb)
        rendering = false
    }

    private fun renderClassicPresetRow(cb: ActivityAudioEffectsBinding, state: AudioEffectState) {
        cb.presetRow.removeAllViews()
        audioEffectsManager.availablePresets(state).forEach { preset ->
            val chip = TextView(this).apply {
                text = preset.name
                gravity = Gravity.CENTER
                minWidth = dp(72)
                minHeight = dp(36)
                setPadding(dp(14), 0, dp(14), 0)
                textSize = 14f
                setTextColor(
                    ContextCompat.getColor(
                        this@AudioEffectsActivity,
                        if (preset.id == state.selectedPresetId) R.color.white else R.color.text_secondary,
                    ),
                )
                setBackgroundResource(
                    if (preset.id == state.selectedPresetId) {
                        R.drawable.bg_audio_effect_preset_selected
                    } else {
                        R.drawable.bg_audio_effect_preset
                    },
                )
                setOnClickListener { audioEffectsManager.selectPreset(preset.id) }
            }
            cb.presetRow.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(36),
                ).apply { marginEnd = dp(8) },
            )
        }

        val addButton = TextView(this).apply {
            text = "+"
            gravity = Gravity.CENTER
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            contentDescription = getString(R.string.audio_effects_add_preset)
            setTextColor(ContextCompat.getColor(this@AudioEffectsActivity, R.color.blue_selected))
            setBackgroundResource(R.drawable.bg_audio_effect_preset)
            setOnClickListener { AudioEffectPresetEditActivity.start(this@AudioEffectsActivity) }
        }
        cb.presetRow.addView(addButton, LinearLayout.LayoutParams(dp(44), dp(36)))

        cb.savePresetButton.visibility =
            if (state.selectedPresetId == AudioEffectPreset.ID_MANUAL) View.VISIBLE else View.GONE
    }

    private fun showSavePresetDialog() {
        val currentState = audioEffectsManager.state.value
        PmSlotDialog.Builder(this)
            .setContentLayout(R.layout.dialog_save_audio_preset) { view, _ ->
                view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.presetNameInput)
                    .requestFocus()
            }
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(
                text = getString(R.string.listen_together_confirm),
                dismissOnConfirm = false,
            ) { dialog ->
                val input = dialog.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.presetNameInput)
                    ?: return@setConfirmButton
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isBlank()) {
                    PmMessage.warning(this@AudioEffectsActivity, getString(R.string.audio_effects_save_preset_name_required))
                    return@setConfirmButton
                }
                if (currentState.customPresets.any { it.name.equals(name, ignoreCase = true) }) {
                    PmMessage.warning(this@AudioEffectsActivity, getString(R.string.audio_effects_save_preset_name_duplicate))
                    return@setConfirmButton
                }
                audioEffectsManager.saveCustomPreset(name)
                PmMessage.success(this@AudioEffectsActivity, "已保存预设「$name」")
                dialog.dismiss()
            }
            .show()
    }

    private fun renderEqRows(state: AudioEffectState) {
        val gains = AudioEffectState.normalizeEqGains(state.eqGains)
        eqRows.forEachIndexed { index, row ->
            val gain = gains[index]
            row.seekBar.progress = gain - AudioEffectState.EQ_MIN_DB
            row.valueText.text = formatDb(gain)
        }
    }

    private fun renderStrengthControls(cb: ActivityAudioEffectsBinding, state: AudioEffectState) {
        cb.bassSeekBar.progress = state.bass
        cb.bassValueText.text = getString(R.string.common_percent_value, state.bass)
        cb.vocalSeekBar.progress = state.vocal
        cb.vocalValueText.text = getString(R.string.common_percent_value, state.vocal)
    }

    private fun renderSpatialControls(cb: ActivityAudioEffectsBinding, state: AudioEffectState) {
        cb.stereoWidthSeekBar.progress = state.stereoWidth - AudioEffectState.STEREO_WIDTH_MIN
        cb.stereoWidthValueText.text = getString(R.string.common_percent_value, state.stereoWidth)
        cb.centerRetentionSeekBar.progress = state.centerRetention - AudioEffectState.CENTER_RETENTION_MIN
        cb.centerRetentionValueText.text = getString(R.string.common_percent_value, state.centerRetention)
        cb.spatialDelaySeekBar.progress = state.spatialDelayUs
        cb.spatialDelayValueText.text = getString(R.string.common_microseconds_value, state.spatialDelayUs)
        val protectIndex = AudioEffectState.BASS_MONO_PROTECT_OPTIONS_HZ.indexOf(state.bassMonoProtectHz)
            .coerceAtLeast(0)
        cb.bassMonoProtectSeekBar.progress = protectIndex
        cb.bassMonoProtectValueText.text = formatBassProtect(this, state.bassMonoProtectHz)
    }

    private fun renderAdvancedSpatialVisibility(cb: ActivityAudioEffectsBinding) {
        cb.advancedSpatialContainer.visibility =
            if (advancedSpatialExpanded) View.VISIBLE else View.GONE
        cb.advancedSpatialToggleText.setText(
            if (advancedSpatialExpanded) R.string.audio_effects_collapse else R.string.audio_effects_expand,
        )
    }

    private fun simpleSeekListener(onChanged: (Int) -> Unit): SeekBar.OnSeekBarChangeListener =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !rendering) onChanged(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class EqControlRow(
        val root: View,
        val seekBar: SeekBar,
        val valueText: TextView,
    )

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, AudioEffectsActivity::class.java),
            )
        }
    }
}

private fun formatFrequency(frequency: Int): String =
    if (frequency >= 1000) "${frequency / 1000}k" else frequency.toString()

private fun formatDb(value: Int): String =
    if (value > 0) "+${value}dB" else "${value}dB"

private fun formatBassProtect(context: Context, value: Int): String =
    if (value <= 0) {
        context.getString(R.string.audio_effect_value_off)
    } else {
        context.getString(R.string.audio_effect_value_hz, value)
    }
