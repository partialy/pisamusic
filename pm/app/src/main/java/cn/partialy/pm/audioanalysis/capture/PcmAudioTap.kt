package cn.partialy.pm.audioanalysis.capture

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** Each audio sink has its own queue and stream epoch. No cross-thread ByteBuffer retention. */
internal class PcmAudioTap(
    private val onWake: () -> Unit = {},
    private val enabled: () -> Boolean,
) {
    val ring = PcmRingBuffer()
    private val epoch = AtomicLong(1)
    val generation: Long get() = epoch.get()
    @Volatile var format = PcmFormat(0, 0, 0)
        private set
    @Volatile var positionUs: Long = Long.MIN_VALUE
        private set
    @Volatile var positionSampleNs: Long = 0L
        private set
    @Volatile var outputOffsetUs: Long = 0L
        private set
    private var currentBuffer: ByteBuffer? = null
    private var basePosition = 0
    private var basePts = 0L
    private var view: ByteBuffer? = null
    private var captureGeneration = 0L

    fun configure(value: PcmFormat) {
        if (format != value) {
            format = value
            discontinuity()
        }
    }

    fun offset(value: Long) {
        if (outputOffsetUs != value) {
            outputOffsetUs = value
            discontinuity()
        }
    }

    fun discontinuity() {
        epoch.incrementAndGet()
        positionUs = Long.MIN_VALUE
        positionSampleNs = 0L
        currentBuffer = null
        view = null
        onWake()
    }

    /** Safe from the application thread: only the epoch changes. */
    fun invalidateCapture() { epoch.incrementAndGet(); onWake() }

    fun updatePosition(value: Long) {
        positionUs = value
        positionSampleNs = System.nanoTime()
        if (enabled()) onWake()
    }

    /** Playback thread only. Save the original buffer bounds before delegate consumes it. */
    fun before(buffer: ByteBuffer, ptsUs: Long) {
        if (currentBuffer !== buffer || basePts != ptsUs) {
            currentBuffer = buffer
            basePosition = buffer.position()
            basePts = ptsUs
        }
        captureGeneration = generation
        view = if (enabled() && format.supported && ptsUs >= 0L) buffer.duplicate() else null
    }

    /** Copy only the bytes the delegate actually consumed, including partial retries. */
    fun after(buffer: ByteBuffer, fullyConsumed: Boolean) {
        val saved = view
        view = null
        if (saved != null && enabled() && captureGeneration == generation) {
            val start = saved.position()
            val end = buffer.position()
            val frameBytes = format.frameBytes
            if (end > start && end <= saved.limit() && frameBytes > 0 &&
                (start - basePosition) % frameBytes == 0 && (end - start) % frameBytes == 0) {
                saved.limit(end)
                val pts = basePts + ((start - basePosition) / frameBytes).toLong() * 1_000_000L / format.sampleRate
                ring.offer(saved, format, pts, captureGeneration)
                onWake()
            }
        }
        if (fullyConsumed || !buffer.hasRemaining()) currentBuffer = null
    }

    fun abort() { view = null }
}
