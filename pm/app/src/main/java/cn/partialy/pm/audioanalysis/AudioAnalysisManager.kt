package cn.partialy.pm.audioanalysis

import cn.partialy.pm.audioanalysis.capture.PcmAudioTap
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** Process-level capture owner. Sink replacement never lets an old sink invalidate the new one. */
@Singleton
class AudioAnalysisManager @Inject constructor() {
    private val active = AtomicReference<PcmAudioTap?>()
    private val consumers = AtomicInteger()
    @Volatile internal var playing = false
        private set

    internal fun newTap(): PcmAudioTap {
        lateinit var tap: PcmAudioTap
        tap = PcmAudioTap { consumers.get() > 0 && active.get() === tap }
        active.set(tap)
        return tap
    }
    internal fun detach(tap: PcmAudioTap) { active.compareAndSet(tap, null) }
    internal fun nativeFallback() { active.set(null); playing = false }
    internal fun setPlaying(value: Boolean) { playing = value }
    internal fun currentTap(): PcmAudioTap? = active.get()
    internal fun acquireCapture() { consumers.incrementAndGet() }
    internal fun releaseCapture() { consumers.updateAndGet { (it - 1).coerceAtLeast(0) } }
}
