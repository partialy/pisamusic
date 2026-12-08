package cn.partialy.pm.ui.audioeffect

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.audioeffect.model.DspRuntimeMode
import cn.partialy.pm.audioeffect.model.DspRuntimeStatus
import cn.partialy.pm.audioeffect.model.FilterType
import cn.partialy.pm.audioeffect.model.ReverbMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * DSP V2 焕新页面共享文案格式化与轻量 Chip / A/B 胶囊样式辅助器。
 */
internal object DspUiFormatters {

    data class RoomMeta(
        val mode: ReverbMode,
        val label: String,
        val rt60: String,
        val desc: String,
        val iconRes: Int,
    )

    val ROOMS: List<RoomMeta> = listOf(
        RoomMeta(ReverbMode.NONE, "关闭", "直达声", "不叠加环境空间反射", R.drawable.ic_close_24dp),
        RoomMeta(ReverbMode.SMALL_ROOM, "小型房间", "0.4s", "书房近场，紧致清晰", R.drawable.ic_home_24),
        RoomMeta(ReverbMode.MEDIUM_ROOM, "中型房间", "0.8s", "客厅自然空间余韵", R.drawable.ic_home_24),
        RoomMeta(ReverbMode.LARGE_ROOM, "大型房间", "1.3s", "录音棚宽广包围感", R.drawable.ic_library_24),
        RoomMeta(ReverbMode.HALL, "音乐大厅", "2.1s", "交响乐厅堂宏阔混响", R.drawable.ic_music_purple_24),
        RoomMeta(ReverbMode.AUDITORIUM, "礼堂", "1.7s", "饱满中频演出厅堂", R.drawable.ic_listen_together_equalizer),
        RoomMeta(ReverbMode.PLATE, "板式混响", "1.5s", "经典模拟金属板泛音", R.drawable.ic_equalizer_24),
    )

    fun roomMeta(mode: ReverbMode): RoomMeta = ROOMS.firstOrNull { it.mode == mode } ?: ROOMS.first()

    fun filterTypeLabel(type: FilterType): String = when (type) {
        FilterType.PEAK -> "峰值"
        FilterType.LOW_SHELF -> "低架"
        FilterType.HIGH_SHELF -> "高架"
        FilterType.NOTCH -> "陷波"
        FilterType.BAND_PASS -> "带通"
    }

    fun formatBalance(balance: Double): String {
        val pct = (balance * 100.0).roundToInt()
        return when {
            abs(pct) < 2 -> "居中"
            pct < 0 -> "偏左 ${-pct}%"
            else -> "偏右 $pct%"
        }
    }

    fun formatBalanceShort(balance: Double): String {
        val pct = (balance * 100.0).roundToInt()
        return when {
            abs(pct) < 2 -> "居中"
            pct < 0 -> "L${-pct}"
            else -> "R$pct"
        }
    }

    fun formatRuntimeStatus(status: DspRuntimeStatus, enabled: Boolean, abBypass: Boolean): String {
        if (!enabled) return "音效已关闭 · 原声直通输出"
        val mode = when {
            abBypass || status.mode == DspRuntimeMode.AB_BYPASS -> "临时原声对比中"
            status.mode == DspRuntimeMode.NOT_CONFIGURED -> "等待音频输入"
            status.mode == DspRuntimeMode.DISABLED -> "音效关闭"
            status.mode == DspRuntimeMode.ACTIVE -> if (status.transitioning) "DSP 过渡中" else "DSP 处理中"
            status.mode == DspRuntimeMode.UNSUPPORTED_FORMAT -> "当前格式旁路"
            status.mode == DspRuntimeMode.NATIVE_FALLBACK -> "原生播放降级"
            status.mode == DspRuntimeMode.ERROR -> "DSP 异常"
            else -> "DSP 处理中"
        }
        return if (status.sampleRate > 0) {
            "$mode · ${status.sampleRate} Hz · ${status.channels} 声道"
        } else {
            mode
        }
    }

    fun bindAbPill(
        container: View,
        dot: View,
        label: TextView,
        enabled: Boolean,
        abBypass: Boolean,
    ) {
        val ctx = container.context
        container.alpha = if (enabled) 1f else 0.48f
        val activeBypass = enabled && abBypass
        container.setBackgroundResource(if (activeBypass) R.drawable.bg_dsp_ab_pill_bypass else R.drawable.bg_dsp_ab_pill)
        label.text = if (abBypass) "A/B 原声" else "A/B 音效"
        label.setTextColor(
            ContextCompat.getColor(
                ctx,
                if (activeBypass) R.color.settings_tone_amber_fg else R.color.search_text_primary,
            ),
        )
        val dotColor = when {
            !enabled -> ContextCompat.getColor(ctx, R.color.search_text_tertiary)
            abBypass -> ContextCompat.getColor(ctx, R.color.settings_storage_seg_request)
            else -> ContextCompat.getColor(ctx, R.color.settings_refreshed_live_dot)
        }
        dot.backgroundTintList = ColorStateList.valueOf(dotColor)
    }

    fun createChip(
        context: Context,
        text: CharSequence,
        active: Boolean,
        onClick: () -> Unit,
    ): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 12.5f
            setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            setPadding((13f * density).roundToInt(), 0, (13f * density).roundToInt(), 0)
            setBackgroundResource(if (active) R.drawable.bg_dsp_chip_active else R.drawable.bg_dsp_chip_inactive)
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (active) R.color.settings_pill_brand_text else R.color.search_text_secondary,
                ),
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (34f * density).roundToInt(),
            ).apply {
                marginEnd = (8f * density).roundToInt()
            }
            setOnClickListener { onClick() }
        }
    }
}
