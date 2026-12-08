package cn.partialy.pm.ui.audioeffect

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import cn.partialy.pm.R
import kotlin.math.roundToInt

/**
 * DSP V2 可复用滑块参数行（对齐方案 A 无框直铺与歌词设置细滑轨规范）：
 * - 上行左侧主标题 + 可选灰色副说明，右侧品牌色等宽实时读数；
 * - 下行复用 `bg_lyric_settings_seekbar_progress` 与 `bg_lyric_settings_seekbar_thumb`；
 * - 编程写入 [setValue] 不触发 [onValueChanged]，松手回调 [onTrackingStopped] 便于持久化刷盘。
 */
class DspSliderRowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val titleView: TextView
    private val subtitleView: TextView
    private val valueView: TextView
    private val seekBar: SeekBar

    private var minVal: Int = 0
    private var maxVal: Int = 100
    private var stepVal: Int = 1
    private var syncing: Boolean = false

    var onValueChanged: ((Int) -> Unit)? = null
    var onTrackingStopped: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        val density = resources.displayMetrics.density
        val padH = (18f * density).roundToInt()
        val padTop = (10f * density).roundToInt()
        val padBottom = (8f * density).roundToInt()
        setPadding(padH, padTop, padH, padBottom)

        LayoutInflater.from(context).inflate(R.layout.view_dsp_slider_row, this, true)
        titleView = findViewById(R.id.dspSliderTitle)
        subtitleView = findViewById(R.id.dspSliderSubtitle)
        valueView = findViewById(R.id.dspSliderValue)
        seekBar = findViewById(R.id.dspSliderSeekBar)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !syncing) {
                    val value = (minVal + progress * stepVal).coerceIn(minVal, maxVal)
                    onValueChanged?.invoke(value)
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar?) = Unit

            override fun onStopTrackingTouch(bar: SeekBar?) {
                onTrackingStopped?.invoke()
            }
        })
    }

    fun configure(
        title: CharSequence,
        subtitle: CharSequence? = null,
        min: Int = 0,
        max: Int = 100,
        step: Int = 1,
    ) {
        titleView.text = title
        setSubtitle(subtitle)
        minVal = min
        maxVal = max.coerceAtLeast(min)
        stepVal = step.coerceAtLeast(1)
        syncing = true
        seekBar.max = ((maxVal - minVal) / stepVal).coerceAtLeast(1)
        syncing = false
    }

    fun setSubtitle(subtitle: CharSequence?) {
        subtitleView.text = subtitle ?: ""
        subtitleView.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    fun setValue(value: Int, displayText: CharSequence) {
        val clamped = value.coerceIn(minVal, maxVal)
        val progress = ((clamped - minVal) / stepVal).coerceIn(0, seekBar.max)
        syncing = true
        if (seekBar.progress != progress) {
            seekBar.progress = progress
        }
        valueView.text = displayText
        syncing = false
    }

    fun setRowEnabled(enabled: Boolean) {
        isEnabled = enabled
        seekBar.isEnabled = enabled
        alpha = if (enabled) 1f else 0.42f
    }
}
