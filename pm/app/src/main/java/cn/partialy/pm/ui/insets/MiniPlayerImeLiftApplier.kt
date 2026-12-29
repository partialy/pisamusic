package cn.partialy.pm.ui.insets

import android.view.View
import cn.partialy.pm.ui.widget.PmFeatheredGlassView

/**
 * 独立宿主（薄壳 Activity / 大屏抽屉 / 纯本地模式）下跟随 IME 逐帧顶起与下落迷你播放器。
 * 按差值增量更新 [miniCard] 的 `translationY`，保留布局原有的 overlap 等基准偏移，
 * 并重置 [miniGlass] 额外偏移，使其按移动后真实屏幕位置实时采样背景。
 */
internal class MiniPlayerImeLiftApplier(
    private val miniCard: View,
    private val miniGlass: PmFeatheredGlassView? = null,
    private val isEnabled: () -> Boolean = { true },
) {
    private var appliedOffsetPx: Float = 0f

    fun onImeStateChanged(state: PmImeState) {
        val desired = if (isEnabled()) -state.currentExtraImePx.toFloat() else 0f
        applyOffset(desired)
    }

    fun reset() {
        applyOffset(0f)
    }

    private fun applyOffset(desiredOffsetPx: Float) {
        val delta = desiredOffsetPx - appliedOffsetPx
        if (delta == 0f) return
        miniCard.translationY += delta
        appliedOffsetPx = desiredOffsetPx
        miniGlass?.let { glass ->
            glass.samplingTranslationYOffset = 0f
            if (glass.visibility == View.VISIBLE && glass.frostedGlassEnabled) {
                glass.notifyBackdropChanged()
            }
        }
    }
}
