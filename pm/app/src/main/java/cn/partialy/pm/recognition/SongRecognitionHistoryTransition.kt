package cn.partialy.pm.recognition

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 手机端「最近识别」与「识别历史」共用同一列表容器的纵向线性位移动画。
 * 进入历史：匀速上移 400ms → 到位后展开全部与指标；
 * 返回识曲：收敛为 5 首 → 匀速下移 400ms → 上方控件渐显。
 */
internal class SongRecognitionHistoryTransition(
    private val upperViews: List<View>,
    private val listContainer: View,
    private val idleTop: () -> Int,
    private val historyTop: () -> Int,
) {
    var running: Boolean = false
        private set
    var inHistory: Boolean = false
        private set

    suspend fun enter(
        collapsedHeight: () -> Int,
        expandedHeight: () -> Int,
        onHeight: (Int) -> Unit,
        onButtonActive: (Boolean) -> Unit,
        onContentMode: (Boolean) -> Unit,
        onFinished: () -> Unit,
    ) {
        if (running || inHistory) return
        running = true
        onButtonActive(true)

        // 上方控件与列表上移同时开始，期间列表保持 5 首不变
        fadeUpper(visible = false)
        animateFloat(listContainer.translationY, historyTop().toFloat(), MOVE_MS, LinearInterpolator())
        upperViews.forEach { it.visibility = View.GONE }

        // 到位后显示数量指标、清空记录并展开全部历史
        val collapsed = collapsedHeight()
        onContentMode(true)
        animateHeight(collapsed, expandedHeight(), EXPAND_MS, onHeight)
        inHistory = true
        running = false
        onFinished()
    }

    suspend fun exit(
        collapsedHeight: () -> Int,
        expandedHeight: () -> Int,
        onHeight: (Int) -> Unit,
        onButtonActive: (Boolean) -> Unit,
        onContentMode: (Boolean) -> Unit,
        onFinished: () -> Unit,
    ) {
        if (running || !inHistory) return
        running = true
        onButtonActive(false)

        // 指标与清空按钮先消失，列表收敛为最近 5 首
        onContentMode(false)
        animateHeight(expandedHeight(), collapsedHeight(), COLLAPSE_MS, onHeight)

        // 列表匀速下移回识曲页位置
        animateFloat(listContainer.translationY, idleTop().toFloat(), MOVE_MS, LinearInterpolator())

        // 最后上方控件以淡入 + 位移过渡重新显示
        upperViews.forEach { view ->
            view.visibility = View.VISIBLE
            view.alpha = 0f
            view.translationY = -UPPER_SHIFT_DP * view.resources.displayMetrics.density
        }
        fadeUpper(visible = true)
        delay(UPPER_FADE_MS)
        inHistory = false
        running = false
        onFinished()
    }

    private fun fadeUpper(visible: Boolean) {
        val shift = if (visible) 0f else -UPPER_SHIFT_DP
        upperViews.forEach { view ->
            view.animate()
                .alpha(if (visible) 1f else 0f)
                .translationY(shift * view.resources.displayMetrics.density)
                .setDuration(UPPER_FADE_MS)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private suspend fun animateFloat(from: Float, to: Float, duration: Long, interpolator: Interpolator) {
        if (from == to) return
        ValueAnimator.ofFloat(from, to).apply {
            this.duration = duration
            this.interpolator = interpolator
            addUpdateListener { listContainer.translationY = it.animatedValue as Float }
        }.await()
    }

    private suspend fun animateHeight(from: Int, to: Int, duration: Long, onHeight: (Int) -> Unit) {
        if (from == to) {
            onHeight(to)
            return
        }
        ValueAnimator.ofInt(from, to).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener { onHeight(it.animatedValue as Int) }
        }.await()
    }

    private suspend fun ValueAnimator.await() {
        suspendCancellableCoroutine { cont ->
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (cont.isActive) cont.resume(Unit)
                }
                override fun onAnimationCancel(animation: Animator) {
                    if (cont.isActive) cont.resume(Unit)
                }
            })
            start()
            cont.invokeOnCancellation { cancel() }
        }
    }

    private companion object {
        const val MOVE_MS = 400L
        const val EXPAND_MS = 240L
        const val COLLAPSE_MS = 180L
        const val UPPER_FADE_MS = 260L
        const val UPPER_SHIFT_DP = 28f
    }
}
