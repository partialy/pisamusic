package cn.partialy.pm.action

/** A single recent native input event can authorize one request, never an automatic retry. */
class ActionGestureGate(private val maxAgeMs: Long = 1800L) {
    private var lastInput: Long? = null

    fun mark(now: Long) { lastInput = now }
    fun clear() { lastInput = null }
    fun consume(now: Long): Boolean {
        val input = lastInput ?: return false
        clear()
        return now >= input && now - input <= maxAgeMs
    }
}
