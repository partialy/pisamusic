package cn.partialy.pm.player

/**
 * 延迟刷新切歌的内部过渡守卫。
 *
 * 用于区分“等待云盘/占位媒体项取链前的内部临时暂停”与外部硬暂停，
 * 以及抑制刚刚完成取链后的主动 `seekTo` 再次触发 `onMediaItemTransition(SEEK)` 重入刷新。
 */
internal class DeferredRefreshTransitionGuard {
    private var pendingInternalPauseCount = 0
    private val pendingPreparedSeekIndices = ArrayDeque<Int>()

    /** 仅当当前处于 playWhenReady=true 时记录一次内部过渡暂停。 */
    fun markInternalPause(wasPlayWhenReady: Boolean): Boolean {
        if (!wasPlayWhenReady) return false
        pendingInternalPauseCount += 1
        return true
    }

    /** 消费一次由内部过渡暂停触发的 USER_REQUEST 暂停回调。 */
    fun consumeInternalPause(playWhenReady: Boolean, isUserRequestReason: Boolean): Boolean {
        if (playWhenReady || !isUserRequestReason || pendingInternalPauseCount <= 0) return false
        pendingInternalPauseCount -= 1
        return true
    }

    fun clearPendingInternalPauses() {
        pendingInternalPauseCount = 0
    }

    /** 仅在跨索引跳转时记录已就绪的目标索引，用于抑制随后同步触发的 SEEK 重入。 */
    fun markPreparedSeekTransition(currentIndex: Int, targetIndex: Int): Boolean {
        if (currentIndex == targetIndex) return false
        pendingPreparedSeekIndices.addLast(targetIndex)
        return true
    }

    /** 消费一次已就绪跳转；若索引不匹配则清理残留记录并返回 false。 */
    fun consumePreparedSeekTransition(newIndex: Int): Boolean {
        if (pendingPreparedSeekIndices.isEmpty()) return false
        if (pendingPreparedSeekIndices.first() == newIndex) {
            pendingPreparedSeekIndices.removeFirst()
            return true
        }
        pendingPreparedSeekIndices.clear()
        return false
    }

    fun clearPreparedSeekTransitions() {
        pendingPreparedSeekIndices.clear()
    }

    fun reset() {
        pendingInternalPauseCount = 0
        pendingPreparedSeekIndices.clear()
    }
}
