package cn.partialy.pm.ui.settings

import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutStatusBarLyricControlsBinding
import cn.partialy.pm.lyric.SecondaryLyricMode
import cn.partialy.pm.statusbarlyric.StatusBarLyricEffectConfigRepository
import cn.partialy.pm.statusbarlyric.StatusBarLyricConfig
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsMeta
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsBottomSheet
import cn.partialy.pm.ui.player.lyricstyle.LyricStyleParamsMode
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import kotlinx.coroutines.launch
import cn.partialy.pm.statusbarlyric.StatusBarLyricPrefs
import cn.partialy.pm.ui.dialog.ColorPickerBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.colorpicker.CheckerboardDrawable
import kotlin.math.roundToInt

/** 保持原 H5 的配置、控件顺序、五档字号与十套配色；悬浮窗仍由原控制器管理。 */
internal class StatusBarLyricControls(
    private val activity: ComponentActivity,
    private val binding: LayoutStatusBarLyricControlsBinding,
    refreshed: Boolean,
    private val openPermission: () -> Unit,
    private val showWidthBounds: () -> Unit,
) {
    private val brand = ContextCompat.getColor(activity, R.color.search_brand)
    private val secondary = ContextCompat.getColor(activity, R.color.search_text_secondary)
    private val surface = ContextCompat.getColor(activity, R.color.pm_glass_fallback_surface)
    private val density = activity.resources.displayMetrics.density
    private val levels = mutableListOf<Pair<TextView, View>>()
    private val swatches = mutableListOf<FrameLayout>()
    private var rendering = false
    var isPresetTab: Boolean = false
        private set

    init {
        if (!refreshed) {
            listOf(binding.statusLyricEnabled, binding.statusLyricGeometry, binding.statusLyricStyleCard, binding.statusLyricColors)
                .forEach { it.setBackgroundResource(R.drawable.bg_listen_together_create_card) }
        }
        buildFontLevels()
        buildPresets()
        binding.statusLyricTabs.setStyle(PmSegmentStyle.Standard)
        binding.statusLyricTabs.submitItems(listOf(
            PmSegmentItem("preset", activity.getString(R.string.status_lyric_preset)),
            PmSegmentItem("custom", activity.getString(R.string.status_lyric_custom)),
        ), if (isPresetTab) "preset" else "custom", animate = false)
        binding.statusLyricTabs.onItemSelected = { restoreTab(it.id == "preset") }
        binding.statusLyricEnabled.setOnCheckedChangeListener { _, enabled ->
            if (!rendering) {
                if (enabled && !Settings.canDrawOverlays(activity)) {
                    refresh()
                    PmMessage.warning(activity, R.string.status_lyric_overlay_permission_required)
                    openPermission()
                } else {
                    update { it.copy(enabled = enabled) }
                }
            }
        }
        bindSlider(binding.statusLyricX, R.string.status_lyric_x) { value ->
            update { it.copy(xPercent = value) }
        }
        bindSlider(binding.statusLyricY, R.string.status_lyric_y) { value ->
            update { it.copy(yDp = value) }
        }
        bindSlider(binding.statusLyricWidth, R.string.status_lyric_width, offset = 30) { value ->
            update { it.copy(widthPercent = value) }
            showWidthBounds()
        }
        binding.statusLyricStyleRow.setOnClickListener {
            val options = LyricStyleParamsMeta.statusBarStyleOptions(activity)
            val current = StatusBarLyricEffectConfigRepository.read(activity)
            activity.lifecycleScope.launch {
                val picked = showSettingsOptionPicker(activity, activity.getString(R.string.lyric_settings_style_picker_title),
                    options, options.indexOfFirst { it.id == current.style }.coerceAtLeast(0)) ?: return@launch
                StatusBarLyricEffectConfigRepository.update(activity) { it.withStyle(LyricEffectStyleId.fromId(picked.id)) }
                refresh()
            }
        }
        binding.statusLyricStyleParamsRow.setOnClickListener {
            val current = StatusBarLyricEffectConfigRepository.read(activity)
            if (current.styleId == LyricEffectStyleId.DEFAULT) return@setOnClickListener
            LyricStyleParamsBottomSheet.show(activity, current.styleId,
                onChanged = ::refresh, onDismissed = ::refresh, mode = LyricStyleParamsMode.STATUS_BAR)
        }
        binding.statusLyricLineTransitionSwitch.setOnCheckedChangeListener { _, enabled ->
            if (!rendering) update { it.copy(lineTransitionEnabled = enabled) }
        }
        binding.statusLyricSecondarySegment.setStyle(PmSegmentStyle.Standard)
        binding.statusLyricSecondarySegment.submitItems(listOf(
            PmSegmentItem(SecondaryLyricMode.OFF.prefValue, activity.getString(R.string.status_lyric_secondary_off)),
            PmSegmentItem(SecondaryLyricMode.TRANSLATION.prefValue, activity.getString(R.string.status_lyric_secondary_translation)),
            PmSegmentItem(SecondaryLyricMode.ROMANIZATION.prefValue, activity.getString(R.string.status_lyric_secondary_romanization)),
        ), StatusBarLyricPrefs.read(activity).secondaryMode.prefValue, animate = false)
        binding.statusLyricSecondarySegment.onItemSelected = { item ->
            if (!rendering) {
                val mode = StatusBarLyricPrefs.parseSecondaryMode(item.id)
                update { it.copy(secondaryMode = mode) }
            }
        }
        binding.statusLyricFpsRow.setOnClickListener {
            val options = LyricStyleParamsMeta.fpsOptions(activity)
            val current = StatusBarLyricEffectConfigRepository.read(activity)
            activity.lifecycleScope.launch {
                val picked = showSettingsOptionPicker(activity, activity.getString(R.string.lyric_settings_fps_picker_title),
                    options, options.indexOfFirst { it.id == current.fps.toString() }.coerceAtLeast(0)) ?: return@launch
                StatusBarLyricEffectConfigRepository.update(activity) {
                    it.copy(fps = picked.id.toIntOrNull() ?: StatusBarLyricEffectConfigRepository.DEFAULT_FPS)
                }
                refresh()
            }
        }
        binding.statusLyricSung.setOnClickListener { pickColor(true) }
        binding.statusLyricUnsung.setOnClickListener { pickColor(false) }
        binding.statusLyricReset.setOnClickListener {
            StatusBarLyricPrefs.reset(activity)
            StatusBarLyricEffectConfigRepository.resetAll(activity)
            refresh()
        }
        binding.statusLyricPermission.setOnClickListener { openPermission() }
        restoreTab(false)
        refresh()
    }

    private fun update(transform: (StatusBarLyricConfig) -> StatusBarLyricConfig) {
        val current = StatusBarLyricPrefs.read(activity)
        val next = transform(current)
        if (next != current) StatusBarLyricPrefs.write(activity, next)
    }

    private fun bindSlider(slider: SeekBar, label: Int, offset: Int = 0, onChange: (Int) -> Unit) {
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                val value = progress + offset
                slider.contentDescription = if (offset == 30) {
                    activity.getString(R.string.status_lyric_width_value, value)
                } else {
                    activity.getString(R.string.status_lyric_position_value, activity.getString(label), value)
                }
                if (fromUser && !rendering) onChange(value)
            }
        })
    }

    fun restoreTab(preset: Boolean) {
        isPresetTab = preset
        binding.statusLyricTabs.setSelectedId(if (preset) "preset" else "custom")
        binding.statusLyricPresets.isVisible = preset
        binding.statusLyricCustom.isVisible = !preset
    }

    fun refresh() {
        val config = StatusBarLyricPrefs.read(activity)
        val effects = StatusBarLyricEffectConfigRepository.read(activity)
        rendering = true
        try {
            binding.statusLyricEnabled.isChecked = config.enabled && Settings.canDrawOverlays(activity)
            binding.statusLyricX.progress = config.xPercent
            binding.statusLyricY.progress = config.yDp
            binding.statusLyricWidth.progress = config.widthPercent - 30
            binding.statusLyricLineTransitionSwitch.isChecked = config.lineTransitionEnabled
            binding.statusLyricSecondarySegment.setSelectedId(config.secondaryMode.prefValue, animate = false)
            binding.statusLyricStyleValue.text = LyricStyleParamsMeta.styleLabel(activity, effects.styleId)
            binding.statusLyricFpsValue.text = LyricStyleParamsMeta.fpsShortLabel(activity, effects.fps)
            val defaultStyle = effects.styleId == LyricEffectStyleId.DEFAULT
            binding.statusLyricColors.isVisible = defaultStyle
            binding.statusLyricStyleParamsRow.isVisible = !defaultStyle
            levels.forEachIndexed { index, (label, dot) ->
                val active = index == config.fontSizeLevel
                label.setTextColor(if (active) brand else secondary)
                label.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                dot.background = circle(intArrayOf(if (active) brand else secondary),
                    stroke = if (active) surface else Color.TRANSPARENT)
                dot.scaleX = if (active) 1f else .65f
                dot.scaleY = dot.scaleX
                (label.parent as View).isSelected = active
            }
            renderColors(config)
        } finally {
            rendering = false
        }
    }

    private fun buildFontLevels() {
        val labels = intArrayOf(R.string.status_lyric_font_small, R.string.status_lyric_font_medium,
            R.string.status_lyric_font_large, R.string.status_lyric_font_xlarge, R.string.status_lyric_font_huge)
        labels.forEachIndexed { index, title ->
            val cell = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isFocusable = true
                contentDescription = activity.getString(title)
                setOnClickListener {
                    update { it.copy(fontSizeLevel = index) }
                    refresh()
                }
            }
            val label = TextView(activity).apply {
                setText(title)
                textSize = 12f
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val dot = View(activity).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            cell.addView(label, LinearLayout.LayoutParams(-1, -2))
            cell.addView(dot, LinearLayout.LayoutParams(dp(14), dp(14)).apply { topMargin = dp(10) })
            binding.statusLyricFontLevels.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            levels += label to dot
        }
    }

    private fun buildPresets() {
        PRESETS.chunked(5).forEachIndexed { rowIndex, rowPresets ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            rowPresets.forEachIndexed { column, colors ->
                val index = rowIndex * 5 + column
                val cell = FrameLayout(activity).apply {
                    contentDescription = activity.getString(R.string.status_lyric_preset_desc, index + 1)
                    isFocusable = true
                    setOnClickListener {
                        update { it.copy(sungColorArgb = colors.first, unsungColorArgb = colors.second) }
                        renderColors(StatusBarLyricPrefs.read(activity))
                    }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(58), 1f))
                swatches += cell
            }
            binding.statusLyricPresets.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun pickColor(sung: Boolean) {
        val current = StatusBarLyricPrefs.read(activity)
        ColorPickerBottomSheet.show(
            activity, if (sung) current.sungColorArgb else current.unsungColorArgb,
            allowAlpha = true,
            title = activity.getString(if (sung) R.string.status_lyric_sung else R.string.status_lyric_unsung),
        ) { color ->
            update { if (sung) it.copy(sungColorArgb = color) else it.copy(unsungColorArgb = color) }
            renderColors(StatusBarLyricPrefs.read(activity))
        }
    }

    private fun renderColors(config: StatusBarLyricConfig) {
        paintSwatch(binding.statusLyricSung, intArrayOf(config.sungColorArgb), false, 34)
        paintSwatch(binding.statusLyricUnsung, intArrayOf(config.unsungColorArgb), false, 34)
        binding.statusLyricSung.contentDescription = colorDescription(R.string.status_lyric_sung, config.sungColorArgb)
        binding.statusLyricUnsung.contentDescription = colorDescription(R.string.status_lyric_unsung, config.unsungColorArgb)
        PRESETS.forEachIndexed { index, pair ->
            val selected = pair.first == config.sungColorArgb && pair.second == config.unsungColorArgb
            swatches[index].isSelected = selected
            paintSwatch(swatches[index], intArrayOf(pair.first, pair.second), selected, 38)
        }
    }

    private fun colorDescription(label: Int, color: Int) =
        activity.getString(R.string.status_lyric_color_desc, activity.getString(label), "#%08X".format(color))

    private fun paintSwatch(host: FrameLayout, colors: IntArray, selected: Boolean, size: Int) {
        val dot = (host.getChildAt(0) ?: View(activity).also {
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            host.addView(it, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        })
        dot.background = LayerDrawable(arrayOf(
            CheckerboardDrawable(dp(4).toFloat(), isCircle = true),
            circle(colors, if (selected) brand else surface),
        ))
        dot.scaleX = if (selected) 1.1f else 1f
        dot.scaleY = dot.scaleX
    }

    private fun circle(colors: IntArray, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        if (colors.size == 1) setColor(colors[0]) else {
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            setColors(intArrayOf(colors[0], colors[0], colors[1], colors[1]),
                floatArrayOf(0f, .5f, .5f, 1f))
        }
        setStroke(dp(2), stroke)
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    private companion object {
        val PRESETS = listOf(
            0xFFFF73B4.toInt() to 0xFF8AC2FF.toInt(),
            0xFF1A7BFF.toInt() to 0xFFCCCCCC.toInt(),
            0xFFFFD700.toInt() to 0xFFFFFFFF.toInt(),
            0xFF00D1B2.toInt() to 0xFF333333.toInt(),
            0xFFFF4D4F.toInt() to 0xFFFFA39E.toInt(),
            0xFF9B5CFF.toInt() to 0xFFE6D7FF.toInt(),
            0xFFFF8A00.toInt() to 0xFFFFF1D6.toInt(),
            0xFF31C48D.toInt() to 0xFFD9FBE8.toInt(),
            0xFF00A9FF.toInt() to 0xFFE0F4FF.toInt(),
            0xFFFFFFFF.toInt() to 0xFF8A8A8A.toInt(),
        )
    }
}
