package cn.partialy.pm.ui.audioeffect

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import cn.partialy.pm.R
import cn.partialy.pm.activity.DspControlPage
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.audioeffect.model.AudioEffectsStateV2
import cn.partialy.pm.audioeffect.model.OutputConfig
import cn.partialy.pm.audioeffect.model.ReverbConfig
import cn.partialy.pm.audioeffect.model.ReverbMode
import cn.partialy.pm.audioeffect.model.SpatialConfig
import cn.partialy.pm.audioeffect.model.ToneConfig
import cn.partialy.pm.databinding.ActivityAudioEffectAdvancedTabsRefreshedBinding
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import java.util.Locale
import kotlin.math.roundToInt

/**
 * DSP 高级调音 4-Tab 宿主（范式二：固定透明顶栏 + 4-Tab 胶囊 + PmTopFadingNestedScrollView）：
 * - 环境混响（7 种建筑声学房型视觉网格 + 3 项精调滑块）
 * - 空间音效（SpatialStageView 拓扑舞台 + 5 项滑块 + 4 档低频保护胶囊）
 * - 音色增强（6 档低音中心频率胶囊 + 5 项精调滑块）
 * - 输出保护（动态余量警示卡 + 3 项滑块 + 3 项动态保护开关）
 */
internal class DspAdvancedTabsHost(
    private val activity: ComponentActivity,
    private val manager: AudioEffectsManager,
    private val binding: ActivityAudioEffectAdvancedTabsRefreshedBinding,
    initialPage: DspControlPage,
) {
    private val density = activity.resources.displayMetrics.density
    private val baseScrollBottomPadding = binding.advScrollView.paddingBottom
    private var activeTab: DspControlPage = normalizeTab(initialPage)
    private var rendering: Boolean = false

    init {
        val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        activity.enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
        binding.dspAdvancedTabsRoot.applySystemBarsInsets { insets ->
            binding.advStatusBarSpacer.updateLayoutParams { height = insets.top }
            binding.advScrollView.updatePadding(bottom = baseScrollBottomPadding + insets.bottom)
        }

        binding.toolbar.setNavigationOnClickListener { activity.finish() }
        binding.btnResetCurrentTab.setOnClickListener { resetCurrentTab() }

        binding.tabReverb.setOnClickListener { switchTab(DspControlPage.REVERB) }
        binding.tabSpatial.setOnClickListener { switchTab(DspControlPage.SPATIAL) }
        binding.tabTone.setOnClickListener { switchTab(DspControlPage.TONE) }
        binding.tabOutput.setOnClickListener { switchTab(DspControlPage.OUTPUT) }

        setupReverbControls()
        setupSpatialControls()
        setupToneControls()
        setupOutputControls()

        switchTab(activeTab)
    }

    fun onResume() {
        binding.advScrollView.applyAppearanceFromPrefs()
    }

    fun render(state: AudioEffectsStateV2) {
        rendering = true
        try {
            val cfg = state.config
            renderReverb(cfg.reverb)
            renderSpatial(cfg.spatial)
            renderTone(cfg.tone)
            renderOutput(cfg.output)
        } finally {
            rendering = false
        }
    }

    private fun switchTab(tab: DspControlPage) {
        activeTab = normalizeTab(tab)
        binding.toolbar.title = activeTab.label

        bindTabChip(binding.tabReverb, activeTab == DspControlPage.REVERB)
        bindTabChip(binding.tabSpatial, activeTab == DspControlPage.SPATIAL)
        bindTabChip(binding.tabTone, activeTab == DspControlPage.TONE)
        bindTabChip(binding.tabOutput, activeTab == DspControlPage.OUTPUT)

        binding.paneReverb.isVisible = activeTab == DspControlPage.REVERB
        binding.paneSpatial.isVisible = activeTab == DspControlPage.SPATIAL
        binding.paneTone.isVisible = activeTab == DspControlPage.TONE
        binding.paneOutput.isVisible = activeTab == DspControlPage.OUTPUT

        binding.advScrollView.scrollTo(0, 0)
    }

    private fun bindTabChip(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_dsp_chip_active else R.drawable.bg_dsp_chip_inactive)
        view.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        view.setTextColor(
            ContextCompat.getColor(
                activity,
                if (active) R.color.settings_pill_brand_text else R.color.search_text_secondary,
            ),
        )
    }

    private fun resetCurrentTab() {
        when (activeTab) {
            DspControlPage.REVERB -> manager.updateReverb { ReverbConfig() }
            DspControlPage.SPATIAL -> manager.updateSpatial { SpatialConfig() }
            DspControlPage.TONE -> manager.updateTone { ToneConfig() }
            DspControlPage.OUTPUT -> manager.updateOutput { OutputConfig() }
            else -> return
        }
        manager.flushPendingSave()
        PmMessage.success(activity, "${activeTab.label}已重置为默认")
    }

    // ==================== TAB 1：环境混响 ====================

    private fun setupReverbControls() {
        binding.sliderReverbWet.apply {
            configure(title = "干湿比", subtitle = "混响信号混合比例", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateReverb { it.copy(wet = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderReverbPreDelay.apply {
            configure(title = "预延迟", subtitle = "直达声到早期反射间隔", min = 0, max = 80, step = 1)
            onValueChanged = { v -> manager.updateReverb { it.copy(preDelayMs = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderReverbDamping.apply {
            configure(title = "高频阻尼", subtitle = "墙面吸收衰减高频尾音", min = 50, max = 900, step = 10)
            onValueChanged = { v -> manager.updateReverb { it.copy(damping = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
    }

    private fun renderReverb(rev: ReverbConfig) {
        val currentMeta = DspUiFormatters.roomMeta(rev.mode)
        binding.reverbCurrentTag.text = "当前：${currentMeta.label}"
        renderRoomGrid(rev.mode)

        val enabled = rev.mode != ReverbMode.NONE
        binding.sliderReverbWet.setValue(rev.wet, "${(rev.wet / 10.0).roundToInt()}%")
        binding.sliderReverbPreDelay.setValue(rev.preDelayMs, "${rev.preDelayMs} ms")
        binding.sliderReverbDamping.setValue(rev.damping, "${(rev.damping / 10.0).roundToInt()}%")

        binding.sliderReverbWet.setRowEnabled(enabled)
        binding.sliderReverbPreDelay.setRowEnabled(enabled)
        binding.sliderReverbDamping.setRowEnabled(enabled)
    }

    private fun renderRoomGrid(selectedMode: ReverbMode) {
        val container = binding.roomGridContainer
        container.removeAllViews()
        val rooms = DspUiFormatters.ROOMS
        // 首行通栏：「关闭」
        val noneRoom = rooms.first()
        container.addView(
            createRoomCard(noneRoom, active = selectedMode == noneRoom.mode, isNone = true),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(9) },
        )
        // 其余 6 种按 2×3 网格排列
        val rest = rooms.drop(1)
        var i = 0
        while (i < rest.size) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            val left = rest[i]
            row.addView(
                createRoomCard(left, active = selectedMode == left.mode, isNone = false),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(9)
                },
            )
            if (i + 1 < rest.size) {
                val right = rest[i + 1]
                row.addView(
                    createRoomCard(right, active = selectedMode == right.mode, isNone = false),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
            } else {
                row.addView(View(activity), LinearLayout.LayoutParams(0, 0, 1f))
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (i + 2 < rest.size) bottomMargin = dp(9) },
            )
            i += 2
        }
    }

    private fun createRoomCard(
        room: DspUiFormatters.RoomMeta,
        active: Boolean,
        isNone: Boolean,
    ): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            setBackgroundResource(
                when {
                    active && isNone -> R.drawable.bg_mine_card_sky
                    active -> R.drawable.bg_home_card_violet
                    else -> R.drawable.bg_dsp_card_muted
                },
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                manager.updateReverb { old ->
                    old.copy(
                        mode = room.mode,
                        wet = if (room.mode != ReverbMode.NONE && old.wet == 0) 350 else old.wet,
                        preDelayMs = if (room.mode == ReverbMode.HALL && old.preDelayMs == 0) 24 else old.preDelayMs,
                    )
                }
                manager.flushPendingSave()
            }
        }

        val iconBox = ImageView(activity).apply {
            setImageResource(room.iconRes)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundResource(
                when {
                    active && isNone -> R.drawable.bg_mine_icon_sky
                    active -> R.drawable.bg_home_icon_violet
                    else -> R.drawable.bg_settings_badge_pill
                },
            )
            ImageViewCompat.setImageTintList(
                this,
                ColorStateList.valueOf(
                    ContextCompat.getColor(
                        activity,
                        if (active) android.R.color.white else R.color.search_text_secondary,
                    ),
                ),
            )
        }
        card.addView(iconBox, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })

        val meta = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val nameTv = TextView(activity).apply {
            text = room.label
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ContextCompat.getColor(activity, R.color.search_text_primary))
        }
        val rtTv = TextView(activity).apply {
            text = room.rt60
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(5), dp(1), dp(5), dp(1))
            setBackgroundResource(R.drawable.bg_settings_badge_pill)
            setTextColor(
                ContextCompat.getColor(
                    activity,
                    when {
                        active && isNone -> R.color.settings_tone_sky_fg
                        active -> R.color.settings_tone_violet_fg
                        else -> R.color.search_text_tertiary
                    },
                ),
            )
        }
        titleRow.addView(nameTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4)
        })
        titleRow.addView(rtTv)

        val descTv = TextView(activity).apply {
            text = room.desc
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ContextCompat.getColor(activity, R.color.search_text_secondary))
        }
        meta.addView(titleRow)
        meta.addView(descTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(2) })

        card.addView(meta, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return card
    }

    // ==================== TAB 2：空间音效 ====================

    private fun setupSpatialControls() {
        binding.sliderSpatialCenter.apply {
            configure(title = "中心保留", subtitle = "稳定人声与底鼓结像", min = 70, max = 100, step = 1)
            onValueChanged = { manager.updateCenterRetention(it) }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderSpatialDelay.apply {
            configure(title = "空间延迟", subtitle = "哈斯效应微延迟", min = 0, max = 1200, step = 20)
            onValueChanged = { manager.updateSpatialDelayUs(it) }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderSpatialCrossfeed.apply {
            configure(title = "耳机交叉馈送", subtitle = "模拟近场音箱自然听感", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateSpatial { it.copy(crossfeed = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderSpatialDepth.apply {
            configure(title = "纵深", subtitle = "声场前后层次距离", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateSpatial { it.copy(depth = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderSpatialRotation.apply {
            configure(title = "声像旋转", subtitle = "环绕方位角偏移", min = 0, max = 100, step = 1)
            onValueChanged = { v -> manager.updateSpatial { it.copy(rotation = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
    }

    private fun renderSpatial(sp: SpatialConfig) {
        val widthPct = (100 + sp.width / 12.5).roundToInt()
        binding.spatialStageBadge.text = if (sp.width > 0) {
            "宽声场 $widthPct% · 纵深 ${(sp.depth / 10.0).roundToInt()}%"
        } else {
            "标准声场 · 100%"
        }
        binding.spatialStageView.setSpatialConfig(sp)

        binding.sliderSpatialCenter.setValue(sp.centerRetention, "${sp.centerRetention}%")
        binding.sliderSpatialDelay.setValue(sp.spatialDelayUs, "${sp.spatialDelayUs} μs")
        binding.sliderSpatialCrossfeed.setValue(sp.crossfeed, "${(sp.crossfeed / 10.0).roundToInt()}%")
        binding.sliderSpatialDepth.setValue(sp.depth, "${(sp.depth / 10.0).roundToInt()}%")
        binding.sliderSpatialRotation.setValue(sp.rotation, "${sp.rotation}%")

        binding.spatialProtectValue.text = if (sp.bassProtectHz <= 0) "关闭" else "${sp.bassProtectHz} Hz"
        val container = binding.spatialProtectChips
        container.removeAllViews()
        PROTECT_HZ_OPTIONS.forEach { hz ->
            container.addView(
                DspUiFormatters.createChip(
                    context = activity,
                    text = if (hz == 0) "关闭" else "$hz Hz",
                    active = sp.bassProtectHz == hz,
                ) {
                    manager.updateBassMonoProtectHz(hz)
                    manager.flushPendingSave()
                },
            )
        }
    }

    // ==================== TAB 3：音色增强 ====================

    private fun setupToneControls() {
        binding.sliderToneBassPunch.apply {
            configure(title = "低音冲击", subtitle = "强化底鼓弹性与下潜力度", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateTone { it.copy(bassPunch = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderToneTransient.apply {
            configure(title = "瞬态增强", subtitle = "静态 EQ 提亮拨弦与敲击起音", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateTone { it.copy(transientAttack = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderToneDeEsser.apply {
            configure(title = "齿音衰减", subtitle = "静态 EQ 柔和抑制 6–8 kHz 齿音", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateTone { it.copy(deEsser = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderToneAir.apply {
            configure(title = "空气感", subtitle = "延展 10 kHz 以上清透泛音", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateTone { it.copy(trebleAir = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderToneWarmth.apply {
            configure(title = "暖度", subtitle = "模拟电子管温润中低频厚度", min = 0, max = 1000, step = 10)
            onValueChanged = { v -> manager.updateTone { it.copy(analogWarmth = v) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
    }

    private fun renderTone(tone: ToneConfig) {
        binding.toneBassFreqValue.text = "${tone.bassFrequencyHz} Hz"
        val container = binding.toneBassFreqChips
        container.removeAllViews()
        BASS_FREQ_OPTIONS.forEach { hz ->
            container.addView(
                DspUiFormatters.createChip(
                    context = activity,
                    text = "$hz Hz",
                    active = tone.bassFrequencyHz == hz,
                ) {
                    manager.updateTone { it.copy(bassFrequencyHz = hz) }
                    manager.flushPendingSave()
                },
            )
        }
        binding.sliderToneBassPunch.setValue(tone.bassPunch, "${(tone.bassPunch / 10.0).roundToInt()}%")
        binding.sliderToneTransient.setValue(tone.transientAttack, "${(tone.transientAttack / 10.0).roundToInt()}%")
        binding.sliderToneDeEsser.setValue(tone.deEsser, "${(tone.deEsser / 10.0).roundToInt()}%")
        binding.sliderToneAir.setValue(tone.trebleAir, "${(tone.trebleAir / 10.0).roundToInt()}%")
        binding.sliderToneWarmth.setValue(tone.analogWarmth, "${(tone.analogWarmth / 10.0).roundToInt()}%")
    }

    // ==================== TAB 4：输出与保护 ====================

    private fun setupOutputControls() {
        binding.sliderOutputPreamp.apply {
            configure(title = "前级增益", subtitle = "EQ 抬升过多时适当回拉防爆音", min = -120, max = 120, step = 1)
            onValueChanged = { v -> manager.updateOutput { it.copy(preampDb = v / 10.0) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderOutputLoudness.apply {
            configure(title = "响度增益", subtitle = "小音量推力补偿", min = 0, max = 150, step = 1)
            onValueChanged = { v -> manager.updateOutput { it.copy(loudnessGainDb = v / 10.0) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }
        binding.sliderOutputBalance.apply {
            configure(title = "左右平衡", subtitle = "L / R 声道补偿", min = -100, max = 100, step = 1)
            onValueChanged = { v -> manager.updateOutput { it.copy(balance = v / 100.0) } }
            onTrackingStopped = { manager.flushPendingSave() }
        }

        binding.rowOutputEqLoud.setOnClickListener { binding.switchOutputEqLoud.toggle() }
        binding.switchOutputEqLoud.setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                manager.updateOutput { it.copy(equalLoudnessEnabled = checked) }
                manager.flushPendingSave()
            }
        }
        binding.rowOutputNorm.setOnClickListener { binding.switchOutputNorm.toggle() }
        binding.switchOutputNorm.setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                manager.updateOutput { it.copy(normalizationEnabled = checked) }
                manager.flushPendingSave()
            }
        }
        binding.rowOutputAntiClip.setOnClickListener { binding.switchOutputAntiClip.toggle() }
        binding.switchOutputAntiClip.setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                manager.updateOutput { it.copy(antiClippingEnabled = checked) }
                manager.flushPendingSave()
            }
        }
    }

    private fun renderOutput(out: OutputConfig) {
        binding.sliderOutputPreamp.setValue(
            (out.preampDb * 10.0).roundToInt(),
            PeqCurveMath.formatDb(out.preampDb),
        )
        binding.sliderOutputLoudness.setValue(
            (out.loudnessGainDb * 10.0).roundToInt(),
            String.format(Locale.US, "+%.1f dB", out.loudnessGainDb),
        )
        binding.sliderOutputBalance.setValue(
            (out.balance * 100.0).roundToInt(),
            DspUiFormatters.formatBalance(out.balance),
        )

        binding.switchOutputEqLoud.isChecked = out.equalLoudnessEnabled
        binding.switchOutputNorm.isChecked = out.normalizationEnabled
        binding.switchOutputAntiClip.isChecked = out.antiClippingEnabled

        val loadLevel = (40.0 + out.preampDb * 3.5 + out.loudnessGainDb * 3.2).roundToInt().coerceIn(12, 100)
        val risk = loadLevel > 78 && !out.antiClippingEnabled
        binding.headroomCard.setBackgroundResource(
            if (risk) R.drawable.bg_mine_card_rose else R.drawable.bg_mine_card_emerald,
        )
        binding.headroomTitle.text = if (risk) "高电平削波风险" else "输出余量安全"
        binding.headroomBadge.text = when {
            out.antiClippingEnabled -> "防削波守护中"
            risk -> "建议开启限幅"
            else -> "直通模式"
        }
        binding.headroomBadge.setTextColor(
            ContextCompat.getColor(
                activity,
                if (risk) R.color.settings_tone_rose_fg else R.color.settings_tone_emerald_fg,
            ),
        )
        binding.headroomSubtitle.text = if (risk) {
            "当前前级/响度增益较高且防削波已关闭，大动态段落可能出现破音"
        } else {
            "总输出余量负载约 $loadLevel% · ${if (out.antiClippingEnabled) "软限幅实时护航" else "未启用软限幅"}"
        }
        (binding.headroomMeterFill.layoutParams as LinearLayout.LayoutParams).weight = loadLevel.toFloat()
        (binding.headroomMeterRemain.layoutParams as LinearLayout.LayoutParams).weight = (100 - loadLevel).coerceAtLeast(0).toFloat()
        binding.headroomMeterFill.requestLayout()
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    private companion object {
        val PROTECT_HZ_OPTIONS = listOf(0, 120, 180, 250)
        val BASS_FREQ_OPTIONS = listOf(40, 55, 60, 75, 95, 110)

        fun normalizeTab(page: DspControlPage): DspControlPage = when (page) {
            DspControlPage.REVERB,
            DspControlPage.SPATIAL,
            DspControlPage.TONE,
            DspControlPage.OUTPUT,
            -> page
            else -> DspControlPage.REVERB
        }
    }
}
