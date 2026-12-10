package cn.partialy.pm.bluetoothlyric

import kotlin.math.ceil

internal object BluetoothLyricScheduler {
    fun delayToBoundary(positionMs: Long, boundaryMs: Long?, speed: Float): Long? {
        if (boundaryMs == null || !speed.isFinite() || speed <= 0f) return null
        return ceil((boundaryMs - positionMs).coerceAtLeast(1L) / speed.toDouble()).toLong().coerceAtLeast(1)
    }

    fun remainingInterval(nowMs: Long, lastMs: Long?, intervalMs: Long): Long =
        lastMs?.let { (intervalMs - (nowMs - it)).coerceAtLeast(0L) } ?: 0L
}
