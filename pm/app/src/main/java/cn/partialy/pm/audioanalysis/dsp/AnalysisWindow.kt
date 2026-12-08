package cn.partialy.pm.audioanalysis.dsp

/** Worker-owned stereo window. Callback arrays must not escape the analysis thread. */
internal class AnalysisWindow(private val size: Int, private val hop: Int) {
    private val left = FloatArray(size)
    private val right = FloatArray(size)
    private val times = LongArray(size)
    private val orderedLeft = FloatArray(size)
    private val orderedRight = FloatArray(size)
    private var write = 0
    private var filled = 0
    private var sinceHop = 0
    init { require(size > 0 && hop in 1..size) }

    fun push(l: Float, r: Float, ptsUs: Long, emit: (FloatArray, FloatArray, Long) -> Unit) {
        left[write] = l
        right[write] = r
        times[write] = ptsUs
        write = (write + 1) % size
        if (filled < size) {
            filled++
            if (filled < size) return
        } else if (++sinceHop < hop) return
        sinceHop = 0
        for (i in 0 until size) {
            val pos = (write + i) % size
            orderedLeft[i] = left[pos]
            orderedRight[i] = right[pos]
        }
        emit(orderedLeft, orderedRight, times[(write + size / 2) % size])
    }
}
