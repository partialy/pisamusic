package cn.partialy.pm.ui.audioeffect

import android.app.Activity
import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.audioeffect.model.AudioEffectsStateV2
import cn.partialy.pm.audioeffect.model.FilterType
import cn.partialy.pm.audioeffect.model.PeqBand
import cn.partialy.pm.audioeffect.model.PeqConfig
import cn.partialy.pm.audioeffect.model.PeqSlot
import cn.partialy.pm.databinding.LayoutDspModulePeqRefreshedBinding
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 参数均衡器 PEQ（焕新方案 A）绑定器：
 * - 可拖拽 10 节点复频响曲线（紫虚线单段响应）
 * - 10 频段快捷切换胶囊条、5 选 1 滤波类型胶囊、频率/增益/Q 值精调
 * - 高通 HPF / 低通 LPF 折叠滑块与 A / B / C 快速对比槽位
 */
internal class DspPeqTuningBinder(
    private val activity: Activity,
    private val manager: AudioEffectsManager,
    parent: ViewGroup,
    resetActionText: TextView,
) {
    private val binding = LayoutDspModulePeqRefreshedBinding.inflate(
        LayoutInflater.from(activity),
        parent,
        true,
    )
    private val density = activity.resources.displayMetrics.density
    private var selectedBand: Int = 5
    private var rendering: Boolean = false

    init {
        resetActionText.visibility = View.VISIBLE
        resetActionText.text = "重置"
        resetActionText.setOnClickListener { confirmResetAllPeq() }

        binding.peqCurveView.apply {
            compact = false
            interactive = true
            showNodes = true
            showSelectedBandCurve = true
            includeTone = false
            onBandSelected = { idx ->
                selectedBand = idx
                render(manager.stateV2.value)
            }
            onBandDragged = { idx, hz, gainDb ->
                selectedBand = idx
                manager.updatePeqBand(idx) { it.copy(enabled = true, frequencyHz = hz, gainDb = gainDb) }
            }
            onBandDragFinished = { manager.flushPendingSave() }
        }

        binding.rowPeqBandEnable.setOnClickListener { binding.switchPeqBandEnable.toggle() }
        binding.switchPeqBandEnable.setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                manager.updatePeqBand(selectedBand) { it.copy(enabled = checked) }
                manager.flushPendingSave()
            }
        }

        binding.btnResetSingleBand.setOnClickListener {
            val defaultBand = PeqConfig.defaultBands().getOrElse(selectedBand) { PeqBand(1000.0) }
            manager.updatePeqBand(selectedBand) { defaultBand }
            manager.flushPendingSave()
            PmMessage.success(activity, "频段 ${selectedBand + 1} 已复位")
        }

        binding.sliderPeqFreq.apply {
            configure(title = "中心频率", min = 0, max = 1000, step = 1)
            onValueChanged = { progress ->
                val bounds = PeqCurveMath.bandFrequencyBounds(selectedBand)
                val hz = bounds.start + (bounds.endInclusive - bounds.start) * (progress / 1000.0)
                manager.updatePeqBand(selectedBand) { it.copy(frequencyHz = hz) }
            }
            onTrackingStopped = { manager.flushPendingSave() }
        }

        binding.sliderPeqGain.apply {
            configure(title = "增益", subtitle = "-12.0 ~ +12.0 dB", min = -120, max = 120, step = 1)
            onValueChanged = { v ->
                manager.updatePeqBand(selectedBand) { it.copy(gainDb = v / 10.0) }
            }
            onTrackingStopped = { manager.flushPendingSave() }
        }

        binding.sliderPeqQ.apply {
            configure(title = "Q 值 / Shelf 坡度", subtitle = "越大影响频带越窄", min = 6, max = 160, step = 1)
            onValueChanged = { v ->
                manager.updatePeqBand(selectedBand) { it.copy(q = v / 20.0) }
            }
            onTrackingStopped = { manager.flushPendingSave() }
        }

        binding.rowPeqHpf.setOnClickListener { binding.switchPeqHpf.toggle() }
        binding.switchPeqHpf.setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                manager.updatePeq { peq ->
                    peq.copy(
                        hpfEnabled = checked,
                        hpfHz = if (checked && peq.hpfHz <= 20.0) 35.0 else peq.hpfHz,
                    )
                }
                manager.flushPendingSave()
            }
        }
        binding.sliderPeqHpfHz.apply {
            configure(title = "高通截止频率", min = 20, max = 120, step = 1)
            onValueChanged = { v -> manager.updatePeq { it.copy(hpfHz = v.toDouble()) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }

        binding.rowPeqLpf.setOnClickListener { binding.switchPeqLpf.toggle() }
        binding.switchPeqLpf.setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                manager.updatePeq { peq ->
                    peq.copy(
                        lpfEnabled = checked,
                        lpfHz = if (checked && peq.lpfHz >= 20000.0) 16000.0 else peq.lpfHz,
                    )
                }
                manager.flushPendingSave()
            }
        }
        binding.sliderPeqLpfHz.apply {
            configure(title = "低通截止频率", min = 8000, max = 20000, step = 100)
            onValueChanged = { v -> manager.updatePeq { it.copy(lpfHz = v.toDouble()) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
    }

    fun render(state: AudioEffectsStateV2) {
        rendering = true
        try {
            val cfg = state.config
            val peq = cfg.peq
            if (selectedBand !in peq.bands.indices) selectedBand = 0
            val band = peq.bands[selectedBand]

            val peak = binding.peqCurveView.setState(
                config = cfg,
                bypass = false,
                selectedBand = selectedBand,
            )
            binding.peqBandLiveLabel.text =
                "频段 ${selectedBand + 1} · ${DspUiFormatters.filterTypeLabel(band.filterType)} · ${band.frequencyHz.roundToInt()} Hz · ${PeqCurveMath.formatDb(band.gainDb)}"
            binding.peqPeakBadge.text = "峰值 ${PeqCurveMath.formatDb(peak)}"

            renderBandStrip(peq.bands)
            binding.peqBandSectionTitle.text = "频段 ${selectedBand + 1} / ${peq.bands.size} 精调"
            binding.switchPeqBandEnable.isChecked = band.enabled

            binding.peqFilterTypeValue.text = DspUiFormatters.filterTypeLabel(band.filterType)
            binding.rowPeqFilterType.alpha = if (band.enabled) 1f else 0.42f
            renderFilterTypeChips(band)

            val bounds = PeqCurveMath.bandFrequencyBounds(selectedBand)
            binding.sliderPeqFreq.setSubtitle("${bounds.start.roundToInt()} – ${bounds.endInclusive.roundToInt()} Hz")
            val freqProgress = (((band.frequencyHz - bounds.start) / (bounds.endInclusive - bounds.start)) * 1000.0)
                .roundToInt()
                .coerceIn(0, 1000)
            binding.sliderPeqFreq.setValue(freqProgress, String.format(Locale.US, "%.1f Hz", band.frequencyHz))
            binding.sliderPeqFreq.setRowEnabled(band.enabled)

            val noGainType = band.filterType == FilterType.NOTCH || band.filterType == FilterType.BAND_PASS
            binding.sliderPeqGain.setValue(
                (band.gainDb * 10.0).roundToInt(),
                if (noGainType) "固定" else PeqCurveMath.formatDb(band.gainDb),
            )
            binding.sliderPeqGain.setRowEnabled(band.enabled && !noGainType)

            binding.sliderPeqQ.setValue((band.q * 20.0).roundToInt(), String.format(Locale.US, "%.2f", band.q))
            binding.sliderPeqQ.setRowEnabled(band.enabled)

            binding.switchPeqHpf.isChecked = peq.hpfEnabled
            binding.sliderPeqHpfHz.isVisible = peq.hpfEnabled
            binding.sliderPeqHpfHz.setValue(peq.hpfHz.roundToInt(), "${peq.hpfHz.roundToInt()} Hz")

            binding.switchPeqLpf.isChecked = peq.lpfEnabled
            binding.sliderPeqLpfHz.isVisible = peq.lpfEnabled
            binding.sliderPeqLpfHz.setValue(peq.lpfHz.roundToInt(), "${peq.lpfHz.roundToInt()} Hz")

            renderSlotCards(state)
        } finally {
            rendering = false
        }
    }

    private fun renderBandStrip(bands: List<PeqBand>) {
        val container = binding.peqBandStripContainer
        container.removeAllViews()
        bands.forEachIndexed { idx, band ->
            val active = idx == selectedBand
            val pill = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumWidth = dp(56)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setBackgroundResource(if (active) R.drawable.bg_dsp_chip_active else R.drawable.bg_dsp_chip_inactive)
                setOnClickListener {
                    selectedBand = idx
                    render(manager.stateV2.value)
                }
            }
            val topText = TextView(activity).apply {
                text = "${idx + 1}·${PeqCurveMath.formatHzShort(band.frequencyHz)}"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (active) R.color.settings_pill_brand_text else R.color.search_text_primary,
                    ),
                )
            }
            val dbText = TextView(activity).apply {
                text = if (band.enabled) PeqCurveMath.formatDb(band.gainDb, 1).replace(" dB", "") else "关"
                textSize = 9.5f
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (active) R.color.settings_pill_brand_text else R.color.search_text_secondary,
                    ),
                )
                alpha = if (band.enabled) 0.9f else 0.55f
            }
            pill.addView(topText)
            pill.addView(dbText)
            container.addView(
                pill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply {
                    marginEnd = dp(6)
                },
            )
        }
    }

    private fun renderFilterTypeChips(band: PeqBand) {
        val container = binding.peqFilterTypeChips
        container.removeAllViews()
        FilterType.entries.forEach { ft ->
            val chip = DspUiFormatters.createChip(
                context = activity,
                text = DspUiFormatters.filterTypeLabel(ft),
                active = ft == band.filterType,
            ) {
                if (!band.enabled) return@createChip
                manager.updatePeqBand(selectedBand) { it.copy(filterType = ft) }
                manager.flushPendingSave()
            }
            chip.isEnabled = band.enabled
            container.addView(chip)
        }
    }

    private fun renderSlotCards(state: AudioEffectsStateV2) {
        val container = binding.peqSlotsContainer
        container.removeAllViews()
        PeqSlot.entries.forEachIndexed { idx, slot ->
            val filled = slot in state.peqSlots
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(9))
                setBackgroundResource(if (filled) R.drawable.bg_mine_card_sky else R.drawable.bg_dsp_card_muted)
            }

            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(activity).apply {
                text = "槽位 ${slot.name}"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(activity, R.color.search_text_primary))
            }
            val status = TextView(activity).apply {
                text = if (filled) "已存储" else "空"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (filled) R.color.settings_tone_sky_fg else R.color.search_text_tertiary,
                    ),
                )
            }
            head.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(status)
            card.addView(head)

            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            }
            val loadBtn = TextView(activity).apply {
                text = "载入"
                gravity = Gravity.CENTER
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_settings_pill_btn_brand)
                setTextColor(ContextCompat.getColor(activity, R.color.settings_pill_brand_text))
                isEnabled = filled
                alpha = if (filled) 1f else 0.35f
                setOnClickListener {
                    manager.loadPeqSlot(slot)
                    PmMessage.success(activity, "已载入槽位 ${slot.name} 曲线")
                }
            }
            val saveBtn = TextView(activity).apply {
                text = "保存"
                gravity = Gravity.CENTER
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_settings_badge_pill)
                setTextColor(ContextCompat.getColor(activity, R.color.search_text_primary))
                setOnClickListener {
                    manager.savePeqSlot(slot)
                    PmMessage.success(activity, "当前 PEQ 曲线已保存到槽位 ${slot.name}")
                }
            }
            actions.addView(loadBtn, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(5) })
            actions.addView(saveBtn, LinearLayout.LayoutParams(0, dp(26), 1f))
            card.addView(actions)

            container.addView(
                card,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                },
            )
        }
    }

    private fun confirmResetAllPeq() {
        PmMinimalDialog.show(
            context = activity,
            title = "重置参数均衡器",
            message = "将恢复全部 10 个频段为默认频率与 0.0 dB，并关闭高通与低通滤波。已保存的 A/B/C 槽位不受影响。",
            cancelText = activity.getString(R.string.cancel),
            confirmText = "确认重置",
            confirmColor = ContextCompat.getColor(activity, R.color.red),
            onConfirm = {
                manager.resetPeq()
                manager.flushPendingSave()
                PmMessage.success(activity, "PEQ 参数已全部重置")
            },
        )
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()
}
