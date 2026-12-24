package cn.partialy.pm.recognition

import android.content.Context
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class ProbeChipState { IDLE, ACTIVE, HIT, MISS }

enum class RecognitionPhase {
    IDLE,
    LISTENING,
    SUCCESS,
    UNMATCHED,
    ERROR,
}

data class SongRecognitionSessionSnapshot(
    val phase: RecognitionPhase = RecognitionPhase.IDLE,
    val elapsedSec: Double = 0.0,
    val statusTitle: String = "点击上方按钮开始识别",
    val statusSubtitle: String = "",
    val wyState: ProbeChipState = ProbeChipState.IDLE,
    val kgState: ProbeChipState = ProbeChipState.IDLE,
    val pendingCandidates: List<AudioMatchTrackDto> = emptyList(),
    val primary: AudioMatchTrackDto? = null,
    val otherCandidates: List<AudioMatchTrackDto> = emptyList(),
    val errorMessage: String? = null,
    val historyVersion: Long = 0L,
)

/**
 * 进程级听歌识曲会话管理器：
 * - 独立于 Activity 生命周期运行，配合 [SongRecognitionForegroundService]（microphone 前台服务）
 *   支持用户切到其他 App 播放歌曲时在后台持续收音并完成双源渐进识别；
 * - 识别完成时若页面处于后台，自动发送系统结果通知，点击直达识曲结果页。
 */
@Singleton
class SongRecognitionSessionManager @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: SongRecognitionRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(SongRecognitionSessionSnapshot())
    val state: StateFlow<SongRecognitionSessionSnapshot> = _state.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    @Volatile
    var isActivityInForeground: Boolean = false

    private var recorder: PcmAudioRecorder? = null
    private var sessionJob: Job? = null
    private var sessionGeneration: Long = 0L

    private class SourceProbe(val mode: String, val windowSeconds: Int) {
        var tracks: List<AudioMatchTrackDto> = emptyList()
        var lastAttemptSecond = 0
        var job: Job? = null

        val chipState: ProbeChipState
            get() = when {
                tracks.isNotEmpty() -> ProbeChipState.HIT
                job != null -> ProbeChipState.ACTIVE
                lastAttemptSecond > 0 -> ProbeChipState.MISS
                else -> ProbeChipState.IDLE
            }

        fun reset() {
            tracks = emptyList()
            lastAttemptSecond = 0
        }
    }

    private val wyProbe = SourceProbe("wy", 3)
    private val kgProbe = SourceProbe("kg", 10)
    private val probes = listOf(wyProbe, kgProbe)

    val isListening: Boolean
        get() = _state.value.phase == RecognitionPhase.LISTENING

    fun startSession(): Boolean {
        stopActiveJobsAndRecorder()
        val gen = ++sessionGeneration
        probes.forEach { it.reset() }
        _amplitude.value = 0f

        // 先清除上一轮结果，录音初始化阶段的失败也属于本轮识别。
        _state.value = SongRecognitionSessionSnapshot(
            phase = RecognitionPhase.LISTENING,
            elapsedSec = 0.0,
            statusTitle = "正在识别 0.0s",
            statusSubtitle = "正在采集音频，3 秒后双源识别",
            historyVersion = _state.value.historyVersion,
        )
        SongRecognitionForegroundService.cancelResultNotification(appContext)
        SongRecognitionForegroundService.start(appContext)

        val rec = PcmAudioRecorder(
            onAmplitude = { amp ->
                if (sessionGeneration == gen && _state.value.phase == RecognitionPhase.LISTENING) {
                    _amplitude.value = amp
                }
            },
            onError = { err ->
                scope.launch {
                    if (sessionGeneration == gen && _state.value.phase == RecognitionPhase.LISTENING) {
                        stopActiveJobsAndRecorder()
                        SongRecognitionForegroundService.stop(appContext)
                        _state.value = SongRecognitionSessionSnapshot(
                            phase = RecognitionPhase.ERROR,
                            statusTitle = "录音采集失败",
                            statusSubtitle = err.message ?: "无法访问麦克风，请重试",
                            errorMessage = err.message ?: "录音采集失败",
                            historyVersion = _state.value.historyVersion,
                        )
                    }
                }
            },
        )
        if (!rec.start()) {
            SongRecognitionForegroundService.stop(appContext)
            return false
        }

        recorder = rec
        val startedAt = SystemClock.elapsedRealtime()
        val deadline = startedAt + RECOGNITION_TIMEOUT_MS

        sessionJob = scope.launch {
            while (isActive && isCurrentSession(gen)) {
                val now = SystemClock.elapsedRealtime()
                if (now >= deadline) {
                    finishAtDeadline(gen)
                    return@launch
                }

                val elapsedSec = (now - startedAt) / 1000.0
                val byteLength = rec.getByteLength()
                val stage = PROBE_SECONDS.lastOrNull { second ->
                    elapsedSec >= second && byteLength >= second * PcmAudioRecorder.BYTES_PER_SEC
                }
                if (stage != null) {
                    val ready = probes.filter { it.tracks.isEmpty() && it.job == null && it.lastAttemptSecond < stage }
                    if (ready.isNotEmpty()) {
                        val pcm = rec.snapshotBytes()
                        ready.forEach { launchProbe(it, stage, pcm, gen, deadline) }
                    }
                }
                if (!isCurrentSession(gen)) return@launch
                publishProgress(elapsedSec)
                delay(100L)
            }
        }
        return true
    }

    private fun isCurrentSession(gen: Long): Boolean = sessionGeneration == gen && isListening

    private fun launchProbe(probe: SourceProbe, stage: Int, pcm: ByteArray, gen: Long, deadline: Long) {
        probe.lastAttemptSecond = stage
        val windowBytes = probe.windowSeconds * PcmAudioRecorder.BYTES_PER_SEC
        val slice = if (pcm.size > windowBytes) pcm.copyOfRange(pcm.size - windowBytes, pcm.size) else pcm
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                val remainingMs = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L)
                withTimeoutOrNull(minOf(PROBE_TIMEOUT_MS, remainingMs)) {
                    repository.matchPcm(slice, probe.mode)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!isCurrentSession(gen)) return@launch
            probe.job = null
            if (SystemClock.elapsedRealtime() >= deadline) {
                finishAtDeadline(gen)
                return@launch
            }

            probe.tracks = mergeUniqueTracks(buildList {
                result?.primary?.let(::add)
                addAll(result?.candidates.orEmpty())
            }.filter { it.source.equals(probe.mode, ignoreCase = true) })
            if (probes.all { it.tracks.isNotEmpty() }) {
                finalizeSession(gen)
            } else {
                publishProgress(_state.value.elapsedSec)
            }
        }
        probe.job = job
        job.start()
    }

    private fun publishProgress(elapsedSec: Double) {
        val candidates = buildMergedSessionCandidates()
        _state.value = _state.value.copy(
            elapsedSec = elapsedSec,
            statusTitle = if (candidates.isEmpty()) {
                String.format(Locale.US, "正在识别 %.1fs", elapsedSec)
            } else {
                String.format(Locale.US, "正在识别 %.1fs · 已识别 %d 首", elapsedSec, candidates.size)
            },
            statusSubtitle = when {
                wyProbe.tracks.isNotEmpty() -> "已命中 Y，正在继续匹配 K"
                kgProbe.tracks.isNotEmpty() -> "已命中 K，正在继续匹配 Y"
                elapsedSec < 3.0 -> "正在采集音频，3 秒后双源识别"
                else -> "正在双源识别"
            },
            wyState = wyProbe.chipState,
            kgState = kgProbe.chipState,
            pendingCandidates = candidates,
        )
    }

    private fun finishAtDeadline(gen: Long) {
        if (!isCurrentSession(gen)) return
        if (probes.any { it.tracks.isNotEmpty() }) {
            finalizeSession(gen)
            return
        }
        stopActiveJobsAndRecorder()
        SongRecognitionForegroundService.stop(appContext)
        _state.value = SongRecognitionSessionSnapshot(
            phase = RecognitionPhase.UNMATCHED,
            statusTitle = "暂未识别出这首歌",
            statusSubtitle = "15 秒内未识别出歌曲",
            wyState = ProbeChipState.MISS,
            kgState = ProbeChipState.MISS,
            historyVersion = _state.value.historyVersion,
        )
        if (!isActivityInForeground) {
            SongRecognitionForegroundService.notifyUnmatched(appContext)
        }
    }

    /**
     * 用户在界面主动点「停止」：已有任一音源命中时以当前结果收口，否则取消本次识别。
     */
    fun stopOrFinalizeFromUser(): Boolean {
        if (!isListening) return false
        if (probes.any { it.tracks.isNotEmpty() }) {
            finalizeSession(sessionGeneration)
            return true
        }
        cancelSession()
        return false
    }

    fun cancelSession() {
        sessionGeneration++
        stopActiveJobsAndRecorder()
        SongRecognitionForegroundService.stop(appContext)
        probes.forEach { it.reset() }
        _state.value = SongRecognitionSessionSnapshot(
            phase = RecognitionPhase.IDLE,
            historyVersion = _state.value.historyVersion,
        )
    }

    private fun finalizeSession(gen: Long) {
        if (!isCurrentSession(gen)) return
        val merged = buildMergedSessionCandidates()
        val primary = merged.firstOrNull() ?: return
        stopActiveJobsAndRecorder()
        SongRecognitionForegroundService.stop(appContext)

        repository.saveHitToHistory(primary)
        val others = merged.drop(1)
        _state.value = SongRecognitionSessionSnapshot(
            phase = RecognitionPhase.SUCCESS,
            statusTitle = "已为你找到这首歌",
            wyState = if (wyProbe.tracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.MISS,
            kgState = if (kgProbe.tracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.MISS,
            pendingCandidates = emptyList(),
            primary = primary,
            otherCandidates = others,
            historyVersion = _state.value.historyVersion + 1L,
        )

        if (!isActivityInForeground) {
            SongRecognitionForegroundService.notifyResult(appContext, primary)
        }
    }

    private fun stopActiveJobsAndRecorder() {
        sessionJob?.cancel()
        sessionJob = null
        probes.forEach {
            it.job?.cancel()
            it.job = null
        }
        recorder?.stop()
        recorder = null
        _amplitude.value = 0f
    }

    private fun mergeUniqueTracks(list: List<AudioMatchTrackDto>): List<AudioMatchTrackDto> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<AudioMatchTrackDto>(list.size)
        for (item in list) {
            val key = "${item.source.lowercase(Locale.US)}:${item.id}"
            if (seen.add(key)) out.add(item)
        }
        return out
    }

    private fun buildMergedSessionCandidates(): List<AudioMatchTrackDto> {
        val sessionWyTracks = wyProbe.tracks
        val sessionKgTracks = kgProbe.tracks
        val ordered = ArrayList<AudioMatchTrackDto>()
        if (sessionWyTracks.isNotEmpty()) ordered.add(sessionWyTracks[0])
        if (sessionKgTracks.isNotEmpty()) ordered.add(sessionKgTracks[0])
        if (sessionWyTracks.size > 1) ordered.addAll(sessionWyTracks.drop(1))
        if (sessionKgTracks.size > 1) ordered.addAll(sessionKgTracks.drop(1))
        return mergeUniqueTracks(ordered)
    }

    private companion object {
        val PROBE_SECONDS = listOf(3, 5, 8, 10, 12)
        const val PROBE_TIMEOUT_MS = 4_000L
        const val RECOGNITION_TIMEOUT_MS = 15_000L
    }
}
