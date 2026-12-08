package cn.partialy.pm.player

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.source.NoAvailableSourceException

/** 一次连续无源跳转只尝试每个曲目一次；真正开始播放或用户重新操作后清空。 */
internal class NoSourceSkipGuard {
    private var queueSession: String? = null
    private val failedKeys = mutableSetOf<String>()

    fun reset() {
        queueSession = null
        failedKeys.clear()
    }

    fun markFailed(session: String, key: String) {
        if (queueSession != session) {
            reset()
            queueSession = session
        }
        failedKeys.add(key)
    }

    fun canTry(key: String): Boolean = key !in failedKeys

    fun nextIndex(start: Int, size: Int, next: (Int) -> Int, keyAt: (Int) -> String?): Int? {
        if (start !in 0 until size) return null
        var index = start
        val visited = mutableSetOf(start)
        repeat(size - 1) {
            index = next(index)
            if (index !in 0 until size || !visited.add(index)) return null
            if (keyAt(index)?.let(::canTry) == true) return index
        }
        return null
    }

    companion object {
        fun isOriginExhausted(error: NoAvailableSourceException, song: SongInfo): Boolean =
            error.attempts.any {
                it.source == song.type && it.candidateId == song.id && it.stage == "resolve_url" &&
                    it.outcome in setOf("error", "invalid_url", "timeout")
            }
    }
}