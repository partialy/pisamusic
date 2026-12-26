package cn.partialy.pm.ui.audioeffect

import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmSegmentStyle
import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import cn.partialy.pm.R
import cn.partialy.pm.activity.AudioEffectModuleActivity
import cn.partialy.pm.activity.DspControlPage
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.audioeffect.model.AudioEffectsStateV2
import cn.partialy.pm.databinding.LayoutDspModuleBasicRefreshedBinding
import cn.partialy.pm.ui.message.PmMessage
import kotlin.math.roundToInt

/**
 * 基础调音（焕新方案 A）绑定器：
 * - 顶部实时综合频响曲线（联动推子高亮）
 * - 一屏 10 段垂直推子阵列（0.5 dB 步进 + 双击归零 + 全部归零）
 * - 基础修饰 3 项直铺滑块（低音增强 / 人声清晰 / 声场宽度）与快捷跳转 PEQ
 */
internal class DspBasicTuningBinder(
    private val activity: Activity,
    private val manager: AudioEffectsManager,
    parent: ViewGroup,
    private val abButton: PmSegmentedControl,
) {
    private val binding = LayoutDspModuleBasicRefreshedBinding.inflate(
        LayoutInflater.from(activity),
        parent,
        true,
    )
    private var activeBand: Int = -1

    init {
        abButton.visibility = View.VISIBLE
        abButton.setStyle(PmSegmentStyle.Compact.copy(heightDp = 32f))
        abButton.autoSelect = false
        abButton.onItemSelected = selection@{ item ->
            val enabled = manager.stateV2.value.config.enabled
            if (!enabled) {
                PmMessage.info(activity, "请先开启软件 DSP 音效总开关")
                return@selection
            }
            val next = item.id == "original"
            manager.setAbBypass(next)
            render(manager.stateV2.value)
        }

        binding.basicCurveView.apply {
            compact = false
            interactive = false
            showNodes = true
            includeTone = true
        }

        binding.tenBandEqView.apply {
            gainStepDb = 0.5
            onActiveBandChanged = { idx ->
                activeBand = idx
                renderCurveOnly(manager.stateV2.value)
            }
            onBandGainChanged = { idx, gainDb ->
                manager.updatePeqBand(idx) { it.copy(enabled = true, gainDb = gainDb) }
            }
            onBandReset = { idx ->
                val hz = manager.stateV2.value.config.peq.bands.getOrNull(idx)?.frequencyHz ?: 1000.0
                PmMessage.info(activity, "${PeqCurveMath.formatHzShort(hz)} Hz 已归零")
            }
            onDragFinished = { manager.flushPendingSave() }
        }

        binding.btnResetBasicEq.setOnClickListener {
            manager.updatePeq { peq ->
                peq.copy(bands = peq.bands.map { it.copy(gainDb = 0.0) })
            }
            manager.flushPendingSave()
            PmMessage.success(activity, "10 段均衡器已全部归零")
        }

        binding.btnJumpToPeq.setOnClickListener {
            AudioEffectModuleActivity.start(activity, DspControlPage.PEQ)
        }

        binding.sliderBasicBass.apply {
            configure(title = "低音增强", subtitle = "下潜与氛围厚度", min = 0, max = 100, step = 1)
            onValueChanged = { manager.updateBass(it) }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderBasicVocal.apply {
            configure(title = "人声清晰", subtitle = "中频口型与细节凸显", min = 0, max = 100, step = 1)
            onValueChanged = { manager.updateVocal(it) }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderBasicWidth.apply {
            configure(title = "声场宽度", subtitle = "立体声横向延展", min = 100, max = 180, step = 1)
            onValueChanged = { manager.updateStereoWidth(it) }
            onTrackingStopped = { manager.flushPendingSave() }
        }
    }

    fun render(state: AudioEffectsStateV2) {
        val cfg = state.config
        val abBypass = manager.configSource.snapshot().abBypass
        DspUiFormatters.bindAbSegments(abButton, cfg.enabled, abBypass)

        renderCurveOnly(state)
        binding.tenBandEqView.setGains(cfg.peq.bands.map { it.gainDb })

        val bassPct = (cfg.tone.bassBoost / 10.0).roundToInt().coerceIn(0, 100)
        val vocalPct = (cfg.tone.vocalClarity / 10.0).roundToInt().coerceIn(0, 100)
        val widthPct = (100 + cfg.spatial.width / 12.5).roundToInt().coerceIn(100, 180)

        binding.sliderBasicBass.setValue(bassPct, "$bassPct%")
        binding.sliderBasicVocal.setValue(vocalPct, "$vocalPct%")
        binding.sliderBasicWidth.setValue(widthPct, "$widthPct%")
    }

    private fun renderCurveOnly(state: AudioEffectsStateV2) {
        val cfg = state.config
        val bypass = !cfg.enabled || manager.configSource.snapshot().abBypass
        val peak = binding.basicCurveView.setState(
            config = cfg,
            bypass = bypass,
            selectedBand = activeBand,
        )
        binding.basicPeakBadge.text = if (bypass) {
            "原声直通 0.0 dB"
        } else {
            "峰值 ${PeqCurveMath.formatDb(peak)}"
        }
    }
}
