package cn.partialy.pm.recognition

import android.content.Context
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    private var wyMatchJob: Job? = null
    private var dualMatchJob: Job? = null
    private var sessionGeneration: Long = 0L

    private var sessionWyTracks: List<AudioMatchTrackDto> = emptyList()
    private var sessionKgTracks: List<AudioMatchTrackDto> = emptyList()

    val isListening: Boolean
        get() = _state.value.phase == RecognitionPhase.LISTENING

    fun startSession(): Boolean {
        stopActiveJobsAndRecorder()
        val gen = ++sessionGeneration
        sessionWyTracks = emptyList()
        sessionKgTracks = emptyList()
        _amplitude.value = 0f

        // 先清除上一轮结果，录音初始化阶段的失败也属于本轮识别。
        _state.value = SongRecognitionSessionSnapshot(
            phase = RecognitionPhase.LISTENING,
            elapsedSec = 0.0,
            statusTitle = "正在识别 0.0s",
            statusSubtitle = "正在识别周围音乐",
            wyState = ProbeChipState.ACTIVE,
            kgState = ProbeChipState.IDLE,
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
        var wyTriggered = false
        var dualTriggered = false

        sessionJob = scope.launch {
            while (isActive && sessionGeneration == gen && _state.value.phase == RecognitionPhase.LISTENING) {
                val elapsedSec = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
                val hitCount = buildMergedSessionCandidates().size
                _state.value = _state.value.copy(
                    elapsedSec = elapsedSec,
                    statusTitle = if (hitCount > 0) {
                        String.format(Locale.US, "正在识别 %.1fs · 已识别 %d 首", elapsedSec, hitCount)
                    } else {
                        String.format(Locale.US, "正在识别 %.1fs", elapsedSec)
                    },
                )

                if (!wyTriggered && elapsedSec >= 3.0) {
                    wyTriggered = true
                    val pcm = recorder?.snapshotBytes() ?: ByteArray(0)
                    if (pcm.size >= PcmAudioRecorder.BYTES_PER_SEC) {
                        _state.value = _state.value.copy(
                            statusSubtitle = "正在识别周围音乐",
                            wyState = ProbeChipState.ACTIVE,
                            kgState = ProbeChipState.ACTIVE,
                        )
                        wyMatchJob = launch {
                            val res = runCatching { repository.matchPcm(pcm, "wy") }.getOrNull()
                            if (sessionGeneration != gen || _state.value.phase != RecognitionPhase.LISTENING) return@launch
                            absorbMatchResult(res)
                            if (sessionWyTracks.isNotEmpty()) {
                                _state.value = _state.value.copy(
                                    statusSubtitle = "已识别到候选，正在继续识别",
                                    wyState = ProbeChipState.HIT,
                                    kgState = ProbeChipState.ACTIVE,
                                    pendingCandidates = buildMergedSessionCandidates(),
                                )
                            } else {
                                _state.value = _state.value.copy(
                                    wyState = ProbeChipState.MISS,
                                    kgState = ProbeChipState.ACTIVE,
                                )
                            }
                        }
                    }
                }

                if (!dualTriggered && elapsedSec >= 7.5) {
                    dualTriggered = true
                    val pcm = recorder?.snapshotBytes() ?: ByteArray(0)
                    if (pcm.size >= PcmAudioRecorder.BYTES_PER_SEC) {
                        val mode = if (sessionWyTracks.isNotEmpty()) "kg" else "dual"
                        _state.value = _state.value.copy(
                            statusSubtitle = if (sessionWyTracks.isNotEmpty()) {
                                "已识别到候选，正在继续识别"
                            } else {
                                "正在深度识别"
                            },
                            wyState = if (sessionWyTracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.ACTIVE,
                            kgState = ProbeChipState.ACTIVE,
                        )
                        dualMatchJob = launch {
                            val res = runCatching { repository.matchPcm(pcm, mode) }.getOrNull()
                            if (sessionGeneration != gen || _state.value.phase != RecognitionPhase.LISTENING) return@launch
                            absorbMatchResult(res)
                            if (sessionKgTracks.isNotEmpty()) {
                                finalizeSession(gen)
                            } else if (sessionWyTracks.isNotEmpty()) {
                                _state.value = _state.value.copy(
                                    statusSubtitle = "已识别到候选，正在继续识别",
                                    wyState = ProbeChipState.HIT,
                                    kgState = ProbeChipState.ACTIVE,
                                    pendingCandidates = buildMergedSessionCandidates(),
                                )
                            }
                        }
                    }
                }

                if (elapsedSec >= 10.5) {
                    val finalPcm = recorder?.snapshotBytes() ?: ByteArray(0)
                    recorder?.stop()
                    recorder = null
                    _amplitude.value = 0f
                    _state.value = _state.value.copy(
                        statusTitle = "正在整理识别结果...",
                        statusSubtitle = "正在整理识别结果",
                    )

                    wyMatchJob?.join()
                    dualMatchJob?.join()
                    if (sessionGeneration != gen || _state.value.phase != RecognitionPhase.LISTENING) return@launch

                    if (sessionKgTracks.isEmpty() && finalPcm.size >= PcmAudioRecorder.BYTES_PER_SEC) {
                        val finalMode = if (sessionWyTracks.isNotEmpty()) "kg" else "dual"
                        val finalRes = runCatching { repository.matchPcm(finalPcm, finalMode) }.getOrNull()
                        if (sessionGeneration != gen || _state.value.phase != RecognitionPhase.LISTENING) return@launch
                        absorbMatchResult(finalRes)
                    }

                    if (sessionWyTracks.isNotEmpty() || sessionKgTracks.isNotEmpty()) {
                        finalizeSession(gen)
                    } else {
                        stopActiveJobsAndRecorder()
                        SongRecognitionForegroundService.stop(appContext)
                        _state.value = SongRecognitionSessionSnapshot(
                            phase = RecognitionPhase.UNMATCHED,
                            statusTitle = "暂未识别出这首歌",
                            wyState = ProbeChipState.MISS,
                            kgState = ProbeChipState.MISS,
                            historyVersion = _state.value.historyVersion,
                        )
                        if (!isActivityInForeground) {
                            SongRecognitionForegroundService.notifyUnmatched(appContext)
                        }
                    }
                    return@launch
                }

                delay(100L)
            }
        }
        return true
    }

    /**
     * 用户在界面主动点「停止」：若已有 Y 命中候选则直接以当前结果收口，否则取消本次识别。
     */
    fun stopOrFinalizeFromUser(): Boolean {
        if (!isListening) return false
        if (sessionWyTracks.isNotEmpty() || sessionKgTracks.isNotEmpty()) {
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
        sessionWyTracks = emptyList()
        sessionKgTracks = emptyList()
        _state.value = SongRecognitionSessionSnapshot(
            phase = RecognitionPhase.IDLE,
            historyVersion = _state.value.historyVersion,
        )
    }

    private fun finalizeSession(gen: Long) {
        if (sessionGeneration != gen) return
        val merged = buildMergedSessionCandidates()
        val primary = merged.firstOrNull() ?: return
        stopActiveJobsAndRecorder()
        SongRecognitionForegroundService.stop(appContext)

        repository.saveHitToHistory(primary)
        val others = merged.drop(1)
        _state.value = SongRecognitionSessionSnapshot(
            phase = RecognitionPhase.SUCCESS,
            statusTitle = "已为你找到这首歌",
            wyState = if (sessionWyTracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.MISS,
            kgState = if (sessionKgTracks.isNotEmpty()) ProbeChipState.HIT else ProbeChipState.MISS,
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
        wyMatchJob?.cancel()
        wyMatchJob = null
        dualMatchJob?.cancel()
        dualMatchJob = null
        recorder?.stop()
        recorder = null
        _amplitude.value = 0f
    }

    private fun absorbMatchResult(result: AudioMatchResultDto?) {
        if (result == null) return
        val all = buildList {
            result.primary?.let(::add)
            addAll(result.candidates)
        }
        val wyList = all.filter { it.source.equals("wy", ignoreCase = true) }
        val kgList = all.filter { it.source.equals("kg", ignoreCase = true) }
        if (wyList.isNotEmpty()) {
            sessionWyTracks = mergeUniqueTracks(sessionWyTracks + wyList)
        }
        if (kgList.isNotEmpty()) {
            sessionKgTracks = mergeUniqueTracks(sessionKgTracks + kgList)
        }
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
        val ordered = ArrayList<AudioMatchTrackDto>()
        if (sessionWyTracks.isNotEmpty()) ordered.add(sessionWyTracks[0])
        if (sessionKgTracks.isNotEmpty()) ordered.add(sessionKgTracks[0])
        if (sessionWyTracks.size > 1) ordered.addAll(sessionWyTracks.drop(1))
        if (sessionKgTracks.size > 1) ordered.addAll(sessionKgTracks.drop(1))
        return mergeUniqueTracks(ordered)
    }
}
