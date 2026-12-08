package cn.partialy.pm.audioanalysis

import cn.partialy.pm.audioanalysis.capture.PcmAudioTap
import cn.partialy.pm.audioanalysis.model.*
import cn.partialy.pm.audioanalysis.sync.AudioAnalysisTimeline
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One process-wide SPSC consumer. The playback thread only copies PCM and signals. */
@Singleton
class AudioAnalysisManager private constructor(private val prefs: AudioAnalysisPrefs?) {
    @Inject constructor(@ApplicationContext context: Context) : this(AudioAnalysisPrefs(context))
    internal constructor() : this(null)
    private data class Request(
        val count: Int = 0,
        val capabilities: Set<AudioAnalysisCapability> = emptySet(),
        val quality: AudioAnalysisQuality = AudioAnalysisQuality.BALANCED,
        val offsetMs: Int = 0,
        val revision: Long = 0L,
    )
    private data class Published(
        val tap: PcmAudioTap? = null,
        val epoch: Long = 0L,
        val revision: Long = 0L,
        val pauseRevision: Long = 0L,
        val frame: AudioAnalysisFrame = AudioAnalysisFrame.EMPTY,
        val events: List<AudioBeatEvent> = emptyList(),
    )
    private val active = AtomicReference<PcmAudioTap?>()
    private val requests = AtomicReference(Request(quality = prefs?.quality() ?: AudioAnalysisQuality.BALANCED, offsetMs = prefs?.offsetMs() ?: 0))
    private val published = AtomicReference(Published())
    private val subscriptions = mutableMapOf<Long, Set<AudioAnalysisCapability>>()
    private val lock = Any()
    private var nextSubscription = 0L
    private val streamIds = AtomicLong()
    private val pauseRevision = AtomicLong()
    private data class CaptureFailure(val tap: PcmAudioTap, val epoch: Long)
    private val failedCapture = AtomicReference<CaptureFailure?>()
    private val _status = MutableStateFlow(AudioAnalysisStatus(selectedQuality = requests.get().quality, syncOffsetMs = requests.get().offsetMs))
    val status = _status.asStateFlow()
    @Volatile internal var playing = false
        private set
    @Volatile private var speed = 1f
    @Volatile private var songKey: String? = null
    @Volatile private var fallback = false
    @Volatile private var worker: Thread? = null

    /** Caller must close on becoming invisible. Closing the same handle twice is harmless. */
    fun subscribe(capabilities: Set<AudioAnalysisCapability>): AutoCloseable {
        require(capabilities.isNotEmpty())
        val id = synchronized(lock) {
            val id = ++nextSubscription
            subscriptions[id] = capabilities.toSet()
            updateRequestsLocked()
            if (worker == null) {
                worker = Thread(::runWorker, "PM-AudioAnalysis").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
                worker!!.start()
            }
            id
        }
        wake()
        val closed = AtomicBoolean()
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) {
                synchronized(lock) {
                    subscriptions.remove(id)
                    updateRequestsLocked()
                }
                wake()
            }
        }
    }

    val selectedQuality: AudioAnalysisQuality get() = requests.get().quality
    val syncOffsetMs: Int get() = requests.get().offsetMs

    fun setQuality(value: AudioAnalysisQuality) {
        synchronized(lock) {
            val old = requests.get()
            if (old.quality == value) return
            requests.set(old.copy(quality = value, revision = old.revision + 1))
            prefs?.saveQuality(value)
            _status.value = _status.value.copy(selectedQuality = value)
            invalidate()
        }
        wake()
    }

    fun setSyncOffsetMs(value: Int) {
        synchronized(lock) {
            val old = requests.get()
            val offset = value.coerceIn(-500, 500)
            if (offset == old.offsetMs) return
            requests.set(old.copy(offsetMs = offset, revision = old.revision + 1))
            prefs?.saveOffset(offset)
            _status.value = _status.value.copy(syncOffsetMs = offset)
            invalidate()
        }
        wake()
    }

    private fun updateRequestsLocked() {
        val old = requests.get()
        val capabilities = subscriptions.values.flatten().toSet()
        val reset = capabilities != old.capabilities
        requests.set(old.copy(count = subscriptions.size, capabilities = capabilities,
            revision = old.revision + if (reset) 1 else 0))
        if (reset) invalidate()
    }

    fun currentFrame(): AudioAnalysisFrame = visiblePublication()?.frame ?: AudioAnalysisFrame.EMPTY

    /** Cursor is per consumer. Pass the frame generation and last seen sequence. */
    fun eventsSince(streamGeneration: Long, sequence: Long): List<AudioBeatEvent> =
        visiblePublication()?.events?.filter { it.streamGeneration == streamGeneration && it.sequence > sequence }.orEmpty()

    private fun visiblePublication(): Published? {
        if (!playing || requests.get().count == 0) return null
        val value = published.get()
        return value.takeIf {
            it.tap != null && active.get() === it.tap && it.tap.generation == it.epoch &&
                requests.get().revision == it.revision && pauseRevision.get() == it.pauseRevision &&
                System.nanoTime() - it.tap.positionSampleNs <= 500_000_000L
        }
    }

    internal fun newTap(): PcmAudioTap {
        lateinit var tap: PcmAudioTap
        tap = PcmAudioTap(onWake = ::wake) {
            requests.get().count > 0 && active.get() === tap &&
                failedCapture.get()?.let { it.tap === tap && it.epoch == tap.generation } != true
        }
        active.set(tap)
        failedCapture.set(null)
        fallback = false
        published.set(Published())
        wake()
        return tap
    }
    internal fun detach(tap: PcmAudioTap) {
        if (active.compareAndSet(tap, null)) {
            published.set(Published())
            wake()
        }
    }
    internal fun nativeFallback() {
        active.set(null)
        failedCapture.set(null)
        fallback = true
        playing = false
        published.set(Published())
        wake()
    }
    internal fun setPlaying(value: Boolean) {
        if (!value && playing) pauseRevision.incrementAndGet()
        playing = value
        if (!value) published.set(Published())
        wake()
    }
    internal fun setSpeed(value: Float) {
        speed = value.takeIf { it.isFinite() && it > 0f } ?: 1f
        wake()
    }
    internal fun updateMediaIdentity(value: String?, discontinuity: Boolean = false) {
        if (songKey != value || discontinuity) {
            songKey = value
            invalidate()
        }
    }
    internal fun invalidate() {
        active.get()?.invalidateCapture()
        published.set(Published())
        wake()
    }
    internal fun currentTap(): PcmAudioTap? = active.get()
    private fun wake() { worker?.let(LockSupport::unpark) }

    private fun runWorker() {
        val timeline = AudioAnalysisTimeline()
        var tap: PcmAudioTap? = null
        var epoch = 0L
        var revision = -1L
        var pipeline: AudioAnalysisEngine? = null
        var effective = AudioAnalysisQuality.BALANCED
        var failed = false
        var failure: String? = null
        var lastStatusNs = 0L
        var wasPlaying = false
        var seenPauseRevision = -1L
        var overloadedSince = 0L
        var lastDropped = 0L
        var displayedCount = 0
        var lastDisplayed: AudioAnalysisFrame? = null
        var displayWindowNs = System.nanoTime()
        while (true) {
            val req = requests.get()
            val source = active.get()
            val now = System.nanoTime()
            val sourceEpoch = source?.generation ?: 0L
            if (tap !== source || epoch != sourceEpoch || revision != req.revision) {
                tap = source
                epoch = sourceEpoch
                if (revision != req.revision) effective = req.quality
                revision = req.revision
                pipeline = null
                failed = false
                failure = null
                overloadedSince = 0
                lastDropped = source?.ring?.droppedFrames ?: 0
                timeline.clear()
                published.set(Published())
                lastStatusNs = 0
                wasPlaying = false
                seenPauseRevision = -1L
                lastDisplayed = null
                displayedCount = 0
                displayWindowNs = now
            }
            if (req.count == 0 || source == null || failed || !source.format.supported) {
                val state = when {
                    req.count == 0 -> AudioAnalysisState.IDLE
                    failed -> AudioAnalysisState.ERROR
                    source == null && fallback -> AudioAnalysisState.FALLBACK
                    source == null || source.format.sampleRate <= 0 -> AudioAnalysisState.WARMING
                    else -> AudioAnalysisState.UNSUPPORTED
                }
                _status.value = AudioAnalysisStatus(state, req.quality, effective, req.count,
                    source?.format?.sampleRate ?: 0, source?.format?.channelCount ?: 0,
                    source?.ring?.droppedFrames ?: 0, syncOffsetMs = req.offsetMs, error = failure,
                    sourceEncoding = source?.format?.encoding ?: 0,
                    capturedPcmFrames = source?.ring?.capturedFrames ?: 0,
                    captureP95Us = source?.captureP95Us() ?: 0)
                LockSupport.park()
                continue
            }
            var consumed = 0
            try {
                while (consumed < 16 && active.get() === source && source.generation == epoch &&
                    requests.get().revision == revision && requests.get().count > 0) {
                    if (!source.ring.poll { block ->
                        if (block.generation != epoch) return@poll
                        if (pipeline?.matches(block) != true) {
                            timeline.clear()
                            pipeline = AudioAnalysisEngine(block.format, effective, req.capabilities,
                                streamIds.incrementAndGet(), block.ptsUs, timeline::offer, timeline::offer, songKey)
                        }
                        pipeline!!.process(block)
                    }) break
                    consumed++
                }
            } catch (error: Exception) {
                failed = true
                failedCapture.set(CaptureFailure(source, epoch))
                failure = error.javaClass.simpleName
                published.set(Published())
                continue
            } catch (error: LinkageError) {
                failed = true
                failedCapture.set(CaptureFailure(source, epoch))
                failure = error.javaClass.simpleName
                published.set(Published())
                continue
            }

            if (active.get() !== source || source.generation != epoch || requests.get().revision != revision) continue
            // handleBuffer PTS and DefaultAudioSink position share renderer media time.
            // Positive wall-clock offset delays animation; speed maps it into media time.
            val position = source.positionUs
            val isPlaying = playing
            val currentPauseRevision = pauseRevision.get()
            val resumed = !wasPlaying || currentPauseRevision != seenPauseRevision
            val stateChanged = wasPlaying != isPlaying || currentPauseRevision != seenPauseRevision
            if (isPlaying && position != Long.MIN_VALUE && System.nanoTime() - source.positionSampleNs <= 500_000_000L) {
                val target = position - (req.offsetMs * 1000L * speed).toLong()
                val result = timeline.at(target, suppressEvents = resumed)
                published.set(Published(source, epoch, revision, currentPauseRevision, result.frame, result.events))
                if (result.frame.isValid && result.frame !== lastDisplayed) {
                    lastDisplayed = result.frame
                    displayedCount++
                }
            } else published.set(Published())
            wasPlaying = isPlaying
            seenPauseRevision = currentPauseRevision

            if (stateChanged || _status.value.activeConsumers != req.count ||
                now - lastStatusNs >= 500_000_000L || lastStatusNs == 0L) {
                val dropped = source.ring.droppedFrames
                val overloaded = source.ring.usage >= 48 || dropped > lastDropped
                if (overloaded && overloadedSince == 0L) overloadedSince = now
                if (!overloaded) overloadedSince = 0L
                if (overloadedSince != 0L && now - overloadedSince > 2_000_000_000L &&
                    effective != AudioAnalysisQuality.ECO) {
                    effective = AudioAnalysisQuality.entries[effective.ordinal - 1]
                    pipeline = null
                    timeline.clear()
                    published.set(Published())
                    overloadedSince = 0
                }
                lastDropped = dropped
                lastStatusNs = now
                val hz = if (isPlaying && now > displayWindowNs + 100_000_000L)
                    displayedCount * 1e9f / (now - displayWindowNs) else 0f
                displayedCount = 0
                displayWindowNs = now
                _status.value = AudioAnalysisStatus(
                    if (!isPlaying) AudioAnalysisState.PAUSED else if (currentFrame().isValid) AudioAnalysisState.RUNNING
                    else if (pipeline?.failure != null) AudioAnalysisState.ERROR else AudioAnalysisState.WARMING,
                    req.quality, effective, req.count, source.format.sampleRate, source.format.channelCount,
                    dropped, pipeline?.analysisFrames ?: 0, pipeline?.publishedFrames ?: 0,
                    source.ring.usage, timeline.size, pipeline?.p95Us() ?: 0,
                    req.offsetMs, effective != req.quality,
                    error = pipeline?.failure,
                    sourceEncoding = source.format.encoding,
                    capturedPcmFrames = source.ring.capturedFrames,
                    captureP95Us = source.captureP95Us(),
                    fftP50Us = pipeline?.fftP50Us() ?: 0L,
                    fftP95Us = pipeline?.fftP95Us() ?: 0L,
                    displayHz = hz,
                )
            }
            if (source.ring.usage > 0) continue
            if (playing) LockSupport.parkNanos(16_000_000L) else LockSupport.park()
        }
    }
}
