package cn.partialy.pm.bluetoothlyric

import android.os.SystemClock
import androidx.media3.common.Player
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.PlaybackClockSnapshot
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEvent
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticEventType
import cn.partialy.pm.player.diagnostic.PlaybackDiagnosticRecorder
import cn.partialy.pm.player.diagnostic.PlaybackPlayerSnapshot
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** 仅在确认的媒体输出上激活；不持有 View，不操作真实音频队列。 */
@Singleton
class BluetoothLyricController @Inject constructor(
    private val music: MusicController,
    private val repository: LyricRepository,
    private val matches: LocalLyricMatchRepository,
    private val prefs: BluetoothLyricPrefs,
    private val routes: BluetoothRouteMonitor,
    private val diagnostics: PlaybackDiagnosticRecorder,
) {
    private data class TestRequest(val address: String, val mediaId: String, val expiresAt: Long)
    private data class Input(val clock: PlaybackClockSnapshot, val playing: Boolean,
        val config: BluetoothLyricConfig, val timeline: BluetoothLyricTimeline?, val test: TestRequest?)

    private var scope: CoroutineScope? = null
    private var lastOutput: BluetoothLyricOutput? = null
    private var lastPush: Long? = null
    private var retryAfterMs = 0L
    private var lastSessionPlayer: Player? = null
    private val _state = MutableStateFlow(BluetoothLyricState())
    val state = _state.asStateFlow()
    private val test = MutableStateFlow<TestRequest?>(null)
    private var testJob: Job? = null

    fun start() {
        if (scope != null) return
        val activeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = activeScope
        activeScope.launch {
            prefs.config.map { it.enabled }.distinctUntilChanged().collect { enabled ->
                if (enabled) routes.start() else routes.stop()
                if (!enabled) setStage(BluetoothLyricStage.DISABLED)
                else if (_state.value.stage == BluetoothLyricStage.DISABLED) setStage(BluetoothLyricStage.WAITING)
            }
        }
        activeScope.launch {
            combine(prefs.config.map { it.enabled }.distinctUntilChanged(), music.isPlaying) { enabled, playing ->
                enabled to playing
            }.collectLatest { (enabled, playing) ->
                if (!enabled) return@collectLatest
                routes.refresh()
                // 音频路由切换不一定触发设备增删，实际播放期间低频复核，不作歌词轮询。
                while (playing && currentCoroutineContext().isActive) {
                    delay(2_000)
                    routes.refresh()
                }
            }
        }
        activeScope.launch {
            routes.state.collect { route ->
                val manual = prefs.manual.value
                if (manual != null && (route.status == RouteStatus.DISCONNECTED ||
                    route.status == RouteStatus.PERMISSION_REQUIRED ||
                    route.connectedAddresses?.let { manual !in it } == true ||
                    (route.status == RouteStatus.ROUTE_CONFIRMED && route.device?.address != manual))) {
                    prefs.setManual(null)
                }
                if (prefs.config.value.enabled) {
                    record("bluetooth_lyric_route_changed")
                    if (route.status == RouteStatus.PERMISSION_REQUIRED) record("bluetooth_lyric_permission_missing")
                }
                val request = test.value
                if (request != null && (route.status != RouteStatus.ROUTE_CONFIRMED || route.device?.address != request.address)) cancelTest()
            }
        }
        activeScope.launch {
            val activation = combine(prefs.config, routes.state, prefs.devices, prefs.manual) { config, route, devices, manual ->
                route.device?.address?.takeIf { BluetoothLyricActivationPolicy.active(config, route, devices, manual) }
            }.distinctUntilChanged().onEach { address ->
                // 在等待旧歌词请求取消之前先恢复真实元数据。
                publish(null, force = true)
                if (address == null) cancelTest()
            }
            val songVersion = combine(music.currentSong, matches.versions) { song, _ -> song to matches.version(song) }
                .distinctUntilChanged { old, new -> key(old.first) == key(new.first) && old.second == new.second }
                .onEach { publish(null, force = true) }
            combine(activation, songVersion) { address, (song, revision) -> Triple(address, song, revision) }
                .collectLatest { (address, song, _) ->
                    val prior = _state.value
                    if (prior.lineCount > 0 || prior.pushes > 0 || prior.failures > 0) recordSummary(prior)
                    if (address == null && prior.stage !in setOf(BluetoothLyricStage.DISABLED, BluetoothLyricStage.WAITING)) {
                        record("bluetooth_lyric_deactivated")
                    }
                    publish(null, force = true)
                    lastPush = null
                    retryAfterMs = 0L
                    _state.value = BluetoothLyricState(
                        if (prefs.config.value.enabled) BluetoothLyricStage.WAITING else BluetoothLyricStage.DISABLED)
                    val id = key(song)
                    if (test.value?.let { it.address != address || it.mediaId != id } == true) cancelTest()
                    if (address == null || song == null || id == null) return@collectLatest
                    record("bluetooth_lyric_activated")
                    runSong(address, song, id)
                }
        }
        activeScope.launch {
            music.playerEvents.collect {
                // Session 与真实播放器可能重建；最新时钟重新绑定输出。
                lastSessionPlayer = null
                if (prefs.config.value.enabled) {
                    record("bluetooth_lyric_session_rebound")
                    routes.refresh()
                }
            }
        }
    }

    private suspend fun runSong(address: String, song: SongInfo, id: String) = coroutineScope {
        val lyrics = MutableStateFlow<BluetoothLyricTimeline?>(null)
        setStage(BluetoothLyricStage.LOADING)
        launch {
            val content = try {
                repository.loadLyrics(song)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                record("bluetooth_lyric_load_failed")
                LyricContent.noLyrics()
            }
            val timeline = BluetoothLyricTimeline.from(content)
            lyrics.value = timeline
            _state.update { it.copy(lineCount = timeline.size) }
        }
        val effectiveConfig = combine(prefs.config, prefs.profiles) { global, profiles ->
            profiles[address]?.applyTo(global) ?: global
        }.distinctUntilChanged()
        var previousEpoch: Pair<Long, Long>? = null
        var previousPlaying = false
        var previousConfig: BluetoothLyricConfig? = null
        var previousTest: TestRequest? = null
        var lastCountedFrame: BluetoothLyricFrame? = null
        combine(music.playbackClockSnapshot, music.isPlaying, effectiveConfig, lyrics, test) { clock, playing, config, content, sample ->
            Input(clock, playing, config, content, sample)
        }.collectLatest { input ->
            val (clock, playing, config, timeline, sample) = input
            val epoch = clock.mediaGeneration to clock.discontinuityGeneration
            val critical = previousEpoch != epoch || (!previousPlaying && playing) || previousConfig != config || previousTest != sample
            previousEpoch = epoch
            previousPlaying = playing
            previousConfig = config
            previousTest = sample
            if (!playing || !clock.isPlaying) {
                val player = music.exoPlayer
                // 暂停或播放结束时一律恢复歌曲原始元数据，避免通知栏/锁屏/车机停留歌词文本。
                if (player == null || player.playbackState == Player.STATE_ENDED || !player.playWhenReady) {
                    publish(null, force = true)
                }
                if (sample != null) cancelTest()
                setStage(BluetoothLyricStage.SUSPENDED)
                return@collectLatest
            }
            val testing = sample?.let { it.address == address && it.mediaId == id && it.expiresAt > SystemClock.elapsedRealtime() } == true
            if (!testing && (timeline == null || timeline.size == 0)) {
                publish(null, force = true)
                setStage(if (timeline == null) BluetoothLyricStage.LOADING else BluetoothLyricStage.NO_LYRICS)
                return@collectLatest
            }
            var immediate = critical
            while (currentCoroutineContext().isActive) {
                val now = SystemClock.elapsedRealtime()
                if (!clock.isAdvancingAt(now)) break
                val route = routes.state.value
                if (key(music.currentSong.value) != id || route.device?.address != address ||
                    !BluetoothLyricActivationPolicy.active(prefs.config.value, route, prefs.devices.value, prefs.manual.value)) {
                    publish(null, force = true)
                    break
                }
                val pos = (clock.positionAt(now) + config.offsetMs).coerceAtLeast(0)
                val frame = if (testing && sample != null && now < sample.expiresAt)
                    BluetoothLyricFrame("PM 蓝牙歌词测试", "显示正常请返回应用", "PisaMusic", null)
                else timeline?.at(pos, config.interludeMode) ?: BluetoothLyricFrame(null, null, null, null)
                val output = BluetoothLyricMetadataMapper.output(id, frame, config, song.name, song.artist)
                val wait = BluetoothLyricScheduler.remainingInterval(now, lastPush, config.minUpdateIntervalMs)
                val changed = immediate || output != lastOutput || music.mediaSession?.player !== lastSessionPlayer
                if (changed && (immediate || wait == 0L)) {
                    if (publish(output, force = immediate)) {
                        lastPush = now
                        setStage(if (testing) BluetoothLyricStage.TESTING else BluetoothLyricStage.ACTIVE)
                    }
                } else if (frame != lastCountedFrame) {
                    _state.update { if (changed) it.copy(throttled = it.throttled + 1) else it.copy(deduplicated = it.deduplicated + 1) }
                }
                lastCountedFrame = frame
                immediate = false
                val boundary = BluetoothLyricScheduler.delayToBoundary(pos, frame.boundaryMs, clock.playbackSpeed)
                val next = listOfNotNull(boundary, wait.takeIf { changed && it > 0 }).minOrNull() ?: break
                delay(next)
            }
        }
    }

    /** 用户显式测试只对当前已激活、正在播放的设备发送 3 秒测试文本。 */
    fun testCurrentDevice(): Boolean {
        val activeScope = scope ?: return false
        val route = routes.state.value
        val address = route.device?.address ?: return false
        val id = key(music.currentSong.value) ?: return false
        if (!music.isPlaying.value || !BluetoothLyricActivationPolicy.active(prefs.config.value, route, prefs.devices.value, prefs.manual.value)) return false
        testJob?.cancel()
        test.value = TestRequest(address, id, SystemClock.elapsedRealtime() + 3_000)
        testJob = activeScope.launch { delay(3_000); test.value = null }
        return true
    }

    private fun cancelTest() {
        testJob?.cancel()
        testJob = null
        test.value = null
    }

    fun stop() {
        scope?.cancel()
        scope = null
        cancelTest()
        val summary = _state.value
        if (summary.pushes > 0 || summary.failures > 0) recordSummary(summary)
        publish(null, force = true)
        routes.stop()
        prefs.setManual(null)
        _state.value = BluetoothLyricState()
    }

    private fun key(song: SongInfo?): String? = song?.let { "${it.type}_${it.id}" }
    private fun setStage(stage: BluetoothLyricStage) { _state.update { it.copy(stage = stage) } }

    private fun publish(output: BluetoothLyricOutput?, force: Boolean = false): Boolean {
        val player = music.mediaSession?.player
        if (output != null && SystemClock.elapsedRealtime() < retryAfterMs) return false
        if (!force && output == lastOutput && player === lastSessionPlayer) return true
        return try {
            val accepted = music.updateBluetoothLyricOutput(output)
            if (!accepted) {
                lastOutput = null
                lastSessionPlayer = null
                return false
            }
            if (output == null && lastOutput != null) record("bluetooth_lyric_metadata_restored")
            if (output != null && (output != lastOutput || player !== lastSessionPlayer)) _state.update { it.copy(pushes = it.pushes + 1) }
            lastOutput = output
            lastSessionPlayer = player
            true
        } catch (_: Exception) {
            retryAfterMs = SystemClock.elapsedRealtime() + 2_000
            record("bluetooth_lyric_output_failed")
            _state.update { it.copy(stage = BluetoothLyricStage.FAILED, failures = it.failures + 1) }
            runCatching { music.updateBluetoothLyricOutput(null) }
            lastOutput = null
            false
        }
    }

    private fun recordSummary(value: BluetoothLyricState) = record("bluetooth_lyric_summary", mapOf(
        "pushes" to value.pushes.toString(), "deduplicated" to value.deduplicated.toString(),
        "throttled" to value.throttled.toString(), "failures" to value.failures.toString(), "lineCount" to value.lineCount.toString()
    ))

    private fun record(action: String, details: Map<String, String> = emptyMap()) {
        runCatching {
            diagnostics.record(PlaybackDiagnosticEvent(PlaybackDiagnosticEventType.SESSION_HEALTH,
                action = action, snapshot = PlaybackPlayerSnapshot(),
                details = details + mapOf("trigger" to prefs.config.value.triggerMode.name,
                    "display" to prefs.config.value.displayMode.name, "route" to routes.state.value.status.name)))
        }
    }
}
