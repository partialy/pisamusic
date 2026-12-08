package cn.partialy.pm.audioeffect.dsp

class ParameterSmoother(initial: Double) {
    var current: Double = initial
        private set
    private var target = initial
    private var remaining = 0
    private var step = 0.0
    fun setTarget(value: Double, frames: Int) {
        if (value == target) return
        target = value
        remaining = frames.coerceAtLeast(0)
        if (remaining == 0) { current = value; step = 0.0 }
        else step = (value-current)/remaining
    }
    fun next(): Double {
        if (remaining > 0) {
            current += step
            if (--remaining == 0) current = target
        }
        return current
    }
    fun reset(value: Double) { current = value; target = value; remaining = 0; step = 0.0 }
}
