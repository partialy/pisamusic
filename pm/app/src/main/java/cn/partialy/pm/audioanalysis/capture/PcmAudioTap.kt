package cn.partialy.pm.audioanalysis.capture

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/** Playback-thread-owned buffer bookkeeping; only complete consumed PCM frames enter the ring. */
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
    private var committedPosition = 0
    private var view: ByteBuffer? = null
    private var captureGeneration = 0L
    private var captureActive = false
    private var beforeCostNs = 0L
    private val captureTimings = AtomicLongArray(128)
    private val captureCount = AtomicLong()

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
        captureActive = false
        onWake()
    }

    /** Safe from application thread: no access to producer-owned buffer state. */
    fun invalidateCapture() { epoch.incrementAndGet(); onWake() }

    fun updatePosition(value: Long) {
        positionUs = value
        positionSampleNs = System.nanoTime()
        if (enabled()) onWake()
    }

    fun before(buffer: ByteBuffer, ptsUs: Long) {
        if (currentBuffer !== buffer || basePts != ptsUs) {
            currentBuffer = buffer
            basePosition = buffer.position()
            basePts = ptsUs
            committedPosition = basePosition
        }
        val g = generation
        if (!enabled() || !format.supported || ptsUs < 0L) {
            view = null
            captureActive = false
            return
        }
        val startNs = System.nanoTime()
        if (!captureActive || captureGeneration != g) {
            // Never backfill a fragment captured before this consumer/stream became active.
            val width = format.frameBytes
            val distance = buffer.position() - basePosition
            committedPosition = basePosition + (distance + width - 1) / width * width
        }
        captureGeneration = g
        captureActive = true
        view = buffer.duplicate().apply { position(committedPosition.coerceAtMost(limit())) }
        beforeCostNs = System.nanoTime() - startNs
    }

    fun after(buffer: ByteBuffer, fullyConsumed: Boolean) {
        val saved = view
        view = null
        if (saved != null && enabled() && captureGeneration == generation) {
            val startNs = System.nanoTime()
            val width = format.frameBytes
            // A retry may start in the middle of a frame. The original buffer is still alive
            // until handleBuffer completes, so retain the incomplete fragment until it is consumed.
            val end = basePosition + (buffer.position() - basePosition) / width * width
            if (end > committedPosition && end <= saved.limit()) {
                saved.limit(end)
                val pts = basePts + ((committedPosition - basePosition) / width).toLong() *
                    1_000_000L / format.sampleRate
                ring.offer(saved, format, pts, captureGeneration)
                committedPosition = end
                onWake()
                val index = captureCount.get()
                captureTimings.set((index % captureTimings.length()).toInt(),
                    (beforeCostNs + System.nanoTime() - startNs) / 1000L)
                captureCount.lazySet(index + 1)
            }
        } else captureActive = false
        if (fullyConsumed || !buffer.hasRemaining()) currentBuffer = null
    }

    fun abort() {
        view = null
        captureActive = false
    }

    fun captureP95Us(): Long {
        val n = minOf(captureCount.get(), captureTimings.length().toLong()).toInt()
        if (n == 0) return 0L
        val values = LongArray(n) { captureTimings.get(it) }.apply { sort() }
        return values[((n - 1) * .95).toInt()]
    }
}
