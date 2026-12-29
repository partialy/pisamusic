package cn.partialy.pm.ui.localmain

import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.Insets
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityLocalMainBinding
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeState
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** 迷你播放器固定在系统导航栏上方，离线页面共用底部留白。 */
internal class LocalMainMiniPlayerController(private val binding: ActivityLocalMainBinding) {
    private val density = binding.root.resources.displayMetrics.density
    private val miniPlayerHeight = binding.root.resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
    private val sideMargin = (16 * density).roundToInt()
    private val bottomMargin = sideMargin
    private val contentGap = (10 * density).roundToInt()
    private var reservedPlayerHeight = miniPlayerHeight + bottomMargin
    private var steadyExtraImePx = 0
    private val imeLift = MiniPlayerImeLiftApplier(
        binding.homeMiniPlayer.root,
        binding.homeMiniPlayer.miniPlayerGlassView,
    )

    private val _bottomContentInsetFlow = MutableStateFlow(reservedPlayerHeight + contentGap)
    val bottomContentInsetFlow: StateFlow<Int> = _bottomContentInsetFlow.asStateFlow()

    fun attach() = with(binding) {
        homeMiniPlayer.root.translationY = 0f
        homeMiniPlayer.miniPlayerGlassView.apply {
            featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            bindBackdropSource(localContentBackdrop, homeMiniPlayer.miniPlayerCard)
        }
        localContentBackdrop.onBackdropContentInvalidated = { target ->
            if (localContentBackdrop.isDescendantIntersectingBottomRegion(target, reservedPlayerHeight)) {
                notifyBackdropChanged()
            }
        }
    }

    fun applyInsets(insets: Insets) = with(binding) {
        val bottom = insets.bottom + bottomMargin
        val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        homeMiniPlayer.root.updateLayoutParams<ConstraintLayout.LayoutParams> {
            marginStart = sideMargin + if (rtl) insets.right else insets.left
            marginEnd = sideMargin + if (rtl) insets.left else insets.right
            bottomMargin = bottom
        }
        reservedPlayerHeight = miniPlayerHeight + bottom
        _bottomContentInsetFlow.value = reservedPlayerHeight + steadyExtraImePx + contentGap
    }

    fun onImeStateChanged(state: PmImeState) {
        imeLift.onImeStateChanged(state)
        if (!state.animating && steadyExtraImePx != state.targetExtraImePx) {
            steadyExtraImePx = state.targetExtraImePx
            _bottomContentInsetFlow.value = reservedPlayerHeight + steadyExtraImePx + contentGap
        }
    }

    fun notifyBackdropChanged() = with(binding.homeMiniPlayer.miniPlayerGlassView) {
        if (isVisible && frostedGlassEnabled) notifyBackdropChanged()
    }

    fun release() = with(binding) {
        imeLift.reset()
        localContentBackdrop.onBackdropContentInvalidated = null
        homeMiniPlayer.miniPlayerGlassView.bindBackdropSource(null)
    }
}
