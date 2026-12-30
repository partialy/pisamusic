package cn.partialy.pm.ui.navigation

import androidx.fragment.app.Fragment

/**
 * 二级 Fragment 入场转场防卡顿辅助器：
 * - 在入场动画起跑前，允许短暂门控等待首屏数据就绪（默认 80ms，超时自动起跑）；
 * - 若异步数据在转场动画飞行期间到达，可将重型列表 diff/layout 顺延至动画结束一次性落地；
 * - 支持按 `key` 去重合并（[runOrDeferLatest]），避免 `StateFlow` 连续发射在动画结束后重复渲染。
 */
internal class SecondaryEnterTransitionDeferrer(
    private val defaultPostponeTimeoutMs: Long = DEFAULT_POSTPONE_TIMEOUT_MS,
) {
    var isAnimating: Boolean = false
        private set

    var isContentReady: Boolean = false
        private set

    private val pendingActions = mutableListOf<() -> Unit>()
    private val pendingLatestActions = linkedMapOf<String, () -> Unit>()

    fun postponeTimeoutMs(
        hostedInMain: Boolean,
        timeoutMs: Long = defaultPostponeTimeoutMs,
    ): Long = if (hostedInMain) timeoutMs.coerceAtLeast(0L) else 0L

    fun markContentReady(fragment: Fragment, host: PmSecondaryPageHost?) {
        if (isContentReady) return
        isContentReady = true
        host?.notifySecondaryEnterContentReady(fragment)
    }

    fun onTransitionStateChanged(isAnimating: Boolean, isViewAlive: () -> Boolean) {
        this.isAnimating = isAnimating
        if (!isAnimating && isViewAlive()) {
            flushPending(isViewAlive)
        }
    }

    fun runOrDefer(
        fragment: Fragment,
        host: PmSecondaryPageHost?,
        markReady: Boolean = true,
        action: () -> Unit,
    ) {
        if (isAnimating) {
            pendingActions.add(action)
            if (markReady) {
                isContentReady = true
            }
            return
        }
        action()
        if (markReady) {
            markContentReady(fragment, host)
        }
    }

    fun runOrDeferLatest(
        key: String,
        fragment: Fragment,
        host: PmSecondaryPageHost?,
        markReady: Boolean = true,
        action: () -> Unit,
    ) {
        if (isAnimating) {
            pendingLatestActions[key] = action
            if (markReady) {
                isContentReady = true
            }
            return
        }
        action()
        if (markReady) {
            markContentReady(fragment, host)
        }
    }

    fun reset() {
        pendingActions.clear()
        pendingLatestActions.clear()
        isAnimating = false
        isContentReady = false
    }

    private fun flushPending(isViewAlive: () -> Boolean) {
        if (pendingActions.isEmpty() && pendingLatestActions.isEmpty()) return
        val actions = pendingActions.toList()
        val latestActions = pendingLatestActions.values.toList()
        pendingActions.clear()
        pendingLatestActions.clear()
        for (action in actions) {
            if (!isViewAlive()) return
            action()
        }
        for (action in latestActions) {
            if (!isViewAlive()) return
            action()
        }
    }

    companion object {
        const val DEFAULT_POSTPONE_TIMEOUT_MS = 80L
    }
}
