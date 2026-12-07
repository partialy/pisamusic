package cn.partialy.pm.ui.settings

internal class ManualUpdateGate(private val cooldownMs: Long = 120_000L) {
    private var lastAcceptedAt: Long? = null
    private var checking = false

    @Synchronized
    fun tryAcquire(nowMs: Long): Boolean {
        if (checking) return false
        val last = lastAcceptedAt
        if (last != null && nowMs - last < cooldownMs) return false
        lastAcceptedAt = nowMs
        checking = true
        return true
    }

    @Synchronized
    fun finish() {
        checking = false
    }
}
