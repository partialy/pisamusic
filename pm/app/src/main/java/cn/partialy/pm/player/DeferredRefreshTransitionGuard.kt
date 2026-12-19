package cn.partialy.pm.player

/**
 * 延迟刷新切歌的内部过渡守卫。
 *
 * 职责：
 * 1. 区分“等待云盘/占位媒体项取链前的内部临时暂停”与外部硬暂停；
 * 2. 抑制刚刚完成取链后的主动 `seekTo` 再次触发 `onMediaItemTransition(SEEK)` 重入刷新；
 * 3. 在内部临时暂停把 `player.playWhenReady` 置为 `false` 期间，保留真实的挂起续播意图与目标歌曲，
 *    避免并发 `onPlayerError` 误读 `false` 或被已跳过曲目的预加载错误取消当前刷新任务。
 */
internal class DeferredRefreshTransitionGuard {
    private var pendingInternalPauseCount = 0
    private val pendingPreparedSeekIndices = ArrayDeque<Int>()
    private var pendingRefreshToken: Long? = null
    private var pendingRefreshSongKey: String? = null
    private var pendingRefreshAutoPlay = false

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
        clearDeferredRefresh()
    }

    /** 登记正在进行的延迟刷新目标及期望播放意图。 */
    fun beginDeferredRefresh(token: Long, songKey: String, autoPlay: Boolean) {
        pendingRefreshToken = token
        pendingRefreshSongKey = songKey
        pendingRefreshAutoPlay = autoPlay
    }

    /** 仅在代次仍匹配时结束当前延迟刷新登记，避免已取消的旧任务误清最新任务。 */
    fun endDeferredRefresh(token: Long) {
        if (pendingRefreshToken != token) return
        clearDeferredRefresh()
    }

    fun clearDeferredRefresh() {
        pendingRefreshToken = null
        pendingRefreshSongKey = null
        pendingRefreshAutoPlay = false
    }

    fun isRefreshActive(): Boolean = pendingRefreshToken != null

    fun hasPendingAutoPlay(): Boolean = pendingRefreshToken != null && pendingRefreshAutoPlay

    fun isRefreshingSong(songKey: String?): Boolean =
        pendingRefreshToken != null && songKey != null && pendingRefreshSongKey == songKey

    /**
     * 刷新进行中时，忽略以下伪错误：
     * 1. 占位项预加载失败；
     * 2. 来自非当前刷新目标歌曲的残留错误（例如自动切歌消费插播队列时，被跳过的原下一曲报错）。
     */
    fun shouldIgnorePlayerError(isPlaceholder: Boolean, errorSongKey: String?): Boolean {
        if (!isRefreshActive()) return false
        if (isPlaceholder) return true
        val target = pendingRefreshSongKey
        return target != null && errorSongKey != target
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
        clearDeferredRefresh()
    }
}
