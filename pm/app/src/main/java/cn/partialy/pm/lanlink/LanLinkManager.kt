package cn.partialy.pm.lanlink

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import cn.partialy.pm.lanlink.audio.LanHostTapAudioProcessor
import cn.partialy.pm.lanlink.client.LanClientAudioPlayer
import cn.partialy.pm.lanlink.client.LanLinkClientSession
import cn.partialy.pm.lanlink.client.LanLinkClientSnapshot
import cn.partialy.pm.lanlink.client.LanLinkConnectParams
import cn.partialy.pm.lanlink.discovery.DiscoveredLanHost
import cn.partialy.pm.lanlink.discovery.HostAnnounceInfo
import cn.partialy.pm.lanlink.discovery.LanDiscoveryManager
import cn.partialy.pm.lanlink.host.LanHostCalibrationPlayer
import cn.partialy.pm.lanlink.host.LanLinkHostService
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryFrame
import cn.partialy.pm.lanlink.protocol.LanLinkMemberSummary
import cn.partialy.pm.lanlink.protocol.LanLinkNowPlayingBrief
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkRole
import cn.partialy.pm.lanlink.protocol.LanLinkSyncConfig
import cn.partialy.pm.lanlink.protocol.LanLinkSyncState
import cn.partialy.pm.lanlink.protocol.LanLinkTrackSnapshot
import cn.partialy.pm.lanlink.sync.ClockFilterSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

data class LanLinkUiSnapshot(
    val role: LanLinkRole = LanLinkRole.IDLE,
    val localIp: String? = null,
    val hostId: String = "",
    val wsPort: Int = 0,
    val pinRequired: Boolean = true,
    val pinCode: String = "",
    val syncConfig: LanLinkSyncConfig = LanLinkSyncConfig(),
    val calibrationTone: Boolean = false,
    val scanning: Boolean = false,
    val discoveredHosts: List<DiscoveredLanHost> = emptyList(),
    val members: List<LanLinkMemberSummary> = emptyList(),
    val clientState: LanLinkClientSnapshot = LanLinkClientSnapshot(),
    val clientDriftMs: Double = 0.0,
    val clientBufferFillMs: Int = 0,
    val qrUri: String? = null,
)

/**
 * Android 端局域网联动统一总控（与「一起听」完全独立）。
 * - 严格保持 IDLE / HOST / CLIENT 三态互斥；
 * - 运行期间按需持有 WIFI_MODE_FULL_LOW_LATENCY 锁防息屏延迟飙升；
 * - 向 AudioEffectsRenderersFactory 暴露 LanHostTapAudioProcessor 所需的零开销配置与回调。
 */
object LanLinkManager {
    @Volatile private var deviceId: String = UUID.randomUUID().toString()
    private val _state = MutableStateFlow(LanLinkUiSnapshot(hostId = deviceId))
    val stateFlow: StateFlow<LanLinkUiSnapshot> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var prefsStore: LanLinkPrefsStore? = null
    @Volatile private var deviceName: String = Build.MODEL.ifBlank { "Android 手机" }
    @Volatile private var appVersion: String = "3.4.0"
    @Volatile private var currentRole: LanLinkRole = LanLinkRole.IDLE
    @Volatile private var calibrationTone: Boolean = false
    @Volatile private var lastTrack: LanLinkTrackSnapshot? = null
    @Volatile private var lastPlaying: Boolean = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hostGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var wifiLock: WifiManager.WifiLock? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    @Volatile private var lastRejectSnapshot: LanLinkClientSnapshot? = null
    private var discovery: LanDiscoveryManager? = null
    private var discoveryCollectJob: Job? = null
    private var hostService: LanLinkHostService? = null
    private var hostCalibrationPlayer: LanHostCalibrationPlayer? = null
    private var hostMembersCollectJob: Job? = null
    private var clientSession: LanLinkClientSession? = null
    private var clientPlayer: LanClientAudioPlayer? = null

    /** 当需要暂停本地 ExoPlayer（如子设备成功连接主设备或主设备进入独立节拍校准）时由 MusicService/LanLinkActivity 注册 */
    @Volatile var onPauseLocalPlayback: (() -> Unit)? = null
    /** 当进入局域网联动前，检查或退出「一起听」 */
    @Volatile var onBeforeEnterLanLink: (() -> Boolean)? = null

    @Synchronized
    fun init(context: Context, versionName: String = "3.4.0", customDeviceName: String? = null) {
        if (appContext == null) {
            val appCtx = context.applicationContext
            appContext = appCtx
            appVersion = versionName
            if (!customDeviceName.isNullOrBlank()) {
                deviceName = customDeviceName
            }
            val store = LanLinkPrefsStore(appCtx)
            prefsStore = store
            deviceId = store.getOrCreateDeviceId()
            _state.value = _state.value.copy(
                hostId = deviceId,
                pinRequired = store.loadHostPinRequired(),
                syncConfig = store.loadHostSyncConfig(),
            )
        }
    }

    fun savedHostPinRequired(): Boolean =
        prefsStore?.loadHostPinRequired() ?: _state.value.pinRequired

    fun hostTapConfig(): LanHostTapAudioProcessor.HostTapConfig {
        val host = hostService
        if (currentRole != LanLinkRole.HOST || host == null || !host.isRunning || calibrationTone) {
            return LanHostTapAudioProcessor.HostTapConfig(active = false)
        }
        return LanHostTapAudioProcessor.HostTapConfig(
            active = true,
            syncBufferMs = host.currentSyncConfig.syncBufferMs,
            generation = hostGeneration.get(),
            epoch = host.currentEpoch,
        )
    }

    fun onHostEncodedFrame(config: LanHostTapAudioProcessor.HostTapConfig, pcmFrame: ByteArray, playAtHostUs: Long) {
        val host = hostService ?: return
        if (currentRole != LanLinkRole.HOST || !host.isRunning || calibrationTone) return
        host.broadcastPcmFrame(
            pcmPayload = pcmFrame,
            sampleCount = LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME,
            playAtHostUs = playAtHostUs,
            expectedEpoch = config.epoch,
        )
    }

    fun notifyTrackChanged(track: LanLinkTrackSnapshot?) {
        lastTrack = track
        if (currentRole == LanLinkRole.HOST) {
            hostService?.updateTrack(track, resetStream = !calibrationTone)
        }
    }

    fun notifyPlaybackState(status: String, positionMs: Long, playbackRate: Float = 1f, resetReason: String? = null) {
        lastPlaying = status == "PLAYING"
        if (currentRole == LanLinkRole.HOST) {
            // 独立节拍校准期间若用户主动恢复播歌，自动退出校准模式并无缝切回歌曲推流
            if (status == "PLAYING" && calibrationTone) {
                Log.i("LanLink", "HOST playback resumed, auto-stopping calibration metronome")
                stopHostCalibrationInternal(emitReset = false)
                hostService?.setCalibrationTone(false)
                publishSnapshot()
            }
            val effectiveReset = if (calibrationTone && status != "PLAYING") null else resetReason
            hostService?.updatePlaybackState(status, positionMs, playbackRate, effectiveReset)
        }
    }

    fun notifyStreamReset(reason: String) {
        if (currentRole == LanLinkRole.HOST && !calibrationTone) {
            hostService?.advanceEpoch(reason, clearBuffer = true)
            publishSnapshot()
        }
    }

    @Synchronized
    fun startHost(pinRequired: Boolean = true): Boolean {
        val ctx = appContext ?: return false
        if (onBeforeEnterLanLink?.invoke() == false) return false
        stopAllInternal()

        val store = prefsStore
        store?.saveHostPinRequired(pinRequired)
        val initialSyncConfig = store?.loadHostSyncConfig() ?: LanLinkSyncConfig()

        val host = LanLinkHostService(
            hostId = deviceId,
            deviceName = deviceName,
            platform = "android",
            appVersion = appVersion,
            pinRequired = pinRequired,
            initialSyncConfig = initialSyncConfig,
            savedClientOffsetProvider = { clientId -> store?.getHostOffsetForClient(clientId) },
            onClientOffsetChanged = { clientId, offsetMs ->
                store?.saveHostOffsetForClient(clientId, offsetMs)
                Log.i("LanLink", "HOST persisted offset=${offsetMs}ms for client=$clientId")
            },
        )
        val boundPort = try {
            host.start()
        } catch (err: Throwable) {
            Log.e("LanLink", "HOST failed to start WS server", err)
            stopAllInternal()
            publishSnapshot()
            return false
        }
        hostGeneration.incrementAndGet()
        hostService = host
        currentRole = LanLinkRole.HOST
        lastRejectSnapshot = null
        acquireKeepAliveLocks(ctx)
        hostMembersCollectJob?.cancel()
        hostMembersCollectJob = scope.launch {
            host.membersFlow.collect { members ->
                Log.i("LanLink", "HOST members updated: count=${members.size}")
                publishSnapshot()
            }
        }
        Log.i("LanLink", "HOST started on port=$boundPort pinRequired=$pinRequired")

        val disc = ensureDiscovery(ctx)
        runCatching {
            disc.startHostAnnounce {
                val brief = lastTrack?.let {
                    LanLinkNowPlayingBrief(it.title, it.artist, lastPlaying)
                }
                HostAnnounceInfo(
                    hostId = host.hostId,
                    deviceName = host.deviceName,
                    platform = "android",
                    appVersion = appVersion,
                    wsPort = boundPort,
                    pinRequired = host.pinRequired,
                    clientCount = host.members.size,
                    maxClients = host.maxClients,
                    nowPlaying = brief,
                )
            }
        }.onFailure { err ->
            Log.w("LanLink", "HOST discovery announce failed (QR/IP direct still available)", err)
        }

        lastTrack?.let { host.updateTrack(it, resetStream = false) }
        publishSnapshot()
        LanLinkForegroundService.start(ctx)
        return true
    }

    @Synchronized
    fun startScanning(): Boolean {
        val ctx = appContext ?: return false
        if (currentRole != LanLinkRole.IDLE) {
            return false
        }
        val disc = ensureDiscovery(ctx)
        disc.startScanning(deviceId)
        _state.value = _state.value.copy(scanning = true)
        publishSnapshot()
        return true
    }

    @Synchronized
    fun stopScanning() {
        discovery?.stopScanning()
        _state.value = _state.value.copy(scanning = false, discoveredHosts = emptyList())
    }

    @Synchronized
    fun connectToHost(
        hostIp: String,
        wsPort: Int,
        pin: String? = null,
        deviceOffsetMs: Int? = null,
        hostIdHint: String? = null,
    ): Boolean {
        val ctx = appContext ?: return false
        if (onBeforeEnterLanLink?.invoke() == false) return false
        stopAllInternal()

        val store = prefsStore
        val savedForHost = store?.getClientOffsetForHost(hostIdHint)
        val initialOffset = deviceOffsetMs ?: savedForHost
        val hasSavedOffset = deviceOffsetMs != null || savedForHost != null
        Log.i(
            "LanLink",
            "CLIENT connecting ip=$hostIp:$wsPort hostHint=${hostIdHint ?: "-"} initOffset=${initialOffset ?: 0}ms hasSaved=$hasSavedOffset",
        )

        currentRole = LanLinkRole.CLIENT
        lastRejectSnapshot = null
        acquireKeepAliveLocks(ctx)
        LanLinkForegroundService.start(ctx)

        lateinit var session: LanLinkClientSession
        val player = LanClientAudioPlayer(
            context = ctx,
            driftToleranceProvider = { session.stateFlow.value.syncConfig.driftToleranceMs },
            mutedProvider = { session.stateFlow.value.muted },
            volumeProvider = { session.stateFlow.value.volume },
            onMetrics = { syncState, driftMs, bufferFillMs, droppedFrames, underruns, hardResyncCount ->
                if (clientSession !== session) return@LanClientAudioPlayer
                session.updatePlaybackTelemetry(
                    syncState = syncState,
                    driftMs = driftMs,
                    bufferFillMs = bufferFillMs,
                    droppedFrames = droppedFrames,
                    underruns = underruns,
                    hardResyncCount = hardResyncCount,
                )
                _state.value = _state.value.copy(
                    clientState = session.stateFlow.value,
                    clientDriftMs = driftMs,
                    clientBufferFillMs = bufferFillMs,
                )
            },
        )
        session = LanLinkClientSession(
            clientId = deviceId,
            deviceName = deviceName,
            platform = "android",
            appVersion = appVersion,
        )
        session.listener = object : LanLinkClientSession.Listener {
            override fun onWelcome(snapshot: LanLinkClientSnapshot) {
                if (clientSession !== session) return
                onPauseLocalPlayback?.invoke()
                // 手动输入 IP 直连时握手前不知道 hostId；收到 welcome 后若本机曾保存过该主设备的校准值则立即恢复
                val exactSaved = if (!hasSavedOffset) store?.getClientOffsetForHost(snapshot.hostId) else null
                if (exactSaved != null && exactSaved != snapshot.deviceOffsetMs) {
                    Log.i("LanLink", "CLIENT restored saved offset=${exactSaved}ms for host=${snapshot.hostId}")
                    session.setLocalDeviceOffset(exactSaved)
                }
                player.start()
                publishSnapshot()
            }

            override fun onRejected(code: String, message: String) {
                synchronized(this@LanLinkManager) {
                    if (clientSession !== session) return
                    lastRejectSnapshot = session.stateFlow.value
                    player.stop()
                    clientPlayer = null
                    clientSession = null
                    currentRole = LanLinkRole.IDLE
                    calibrationTone = false
                    releaseKeepAliveLocks()
                    appContext?.let { LanLinkForegroundService.stop(it) }
                }
                publishSnapshot()
            }

            override fun onClockUpdated(clock: ClockFilterSnapshot) {
                if (clientSession !== session) return
                publishSnapshot()
            }

            override fun onSyncConfigChanged(config: LanLinkSyncConfig) {
                if (clientSession !== session) return
                publishSnapshot()
            }

            override fun onCalibrationTone(enabled: Boolean, intervalMs: Int) {
                if (clientSession !== session) return
                calibrationTone = enabled
                publishSnapshot()
            }

            override fun onDeviceOffsetChanged(hostId: String?, offsetMs: Int) {
                if (clientSession !== session) return
                store?.saveClientOffset(hostId, offsetMs)
                Log.i("LanLink", "CLIENT persisted offset=${offsetMs}ms for host=${hostId ?: "last"}")
                publishSnapshot()
            }

            override fun onStreamReset(epoch: Int, reason: String, clearBuffer: Boolean) {
                if (clientSession !== session) return
                if (clearBuffer) player.resetBuffer()
            }

            override fun onAudioFrame(frame: LanLinkBinaryFrame, playAtClientUs: Long) {
                if (clientSession !== session) return
                player.pushFrame(frame, playAtClientUs)
            }

            override fun onTerminated(type: String, reason: String) {
                synchronized(this@LanLinkManager) {
                    if (clientSession !== session) return
                    player.stop()
                    clientPlayer = null
                    clientSession = null
                    currentRole = LanLinkRole.IDLE
                    calibrationTone = false
                    releaseKeepAliveLocks()
                    appContext?.let { LanLinkForegroundService.stop(it) }
                }
                publishSnapshot()
            }

            override fun onDisconnected() {
                if (clientSession !== session) return
                player.stop()
                publishSnapshot()
            }
        }
        clientPlayer = player
        clientSession = session
        session.connect(
            LanLinkConnectParams(
                hostIp = hostIp,
                wsPort = wsPort,
                pin = pin,
                deviceOffsetMs = initialOffset,
                hasSavedOffset = hasSavedOffset,
            ),
        )
        publishSnapshot()
        return true
    }

    fun setPinPolicy(required: Boolean, code: String? = null) {
        prefsStore?.saveHostPinRequired(required)
        hostService?.setPinPolicy(required, code)
        publishSnapshot()
    }

    fun regeneratePin(): String? {
        val code = hostService?.regeneratePin()
        publishSnapshot()
        return code
    }

    fun updateSyncConfig(config: LanLinkSyncConfig) {
        prefsStore?.saveHostSyncConfig(config)
        hostService?.updateSyncConfig(config)
        publishSnapshot()
    }

    @Synchronized
    fun setCalibrationTone(enabled: Boolean) {
        val host = hostService
        if (currentRole != LanLinkRole.HOST || host == null || !host.isRunning) {
            calibrationTone = false
            stopHostCalibrationInternal(emitReset = false)
            publishSnapshot()
            return
        }
        if (enabled == calibrationTone) return

        if (enabled) {
            // 先暂停本地音乐，避免与独立节拍校准器重叠或触发播放态回流误关校准
            onPauseLocalPlayback?.invoke()
            calibrationTone = true
            host.setCalibrationTone(true)
            host.advanceEpoch("CALIBRATION_START", clearBuffer = true)
            val calPlayer = LanHostCalibrationPlayer(
                syncBufferMsProvider = {
                    hostService?.currentSyncConfig?.syncBufferMs ?: LanLinkProtocol.SYNC_BUFFER_DEFAULT_MS
                },
                onEncodedFrame = { pcmFrame, sampleCount, playAtHostUs ->
                    val activeHost = hostService
                    if (currentRole == LanLinkRole.HOST && activeHost != null && activeHost.isRunning && calibrationTone) {
                        activeHost.broadcastPcmFrame(
                            pcmPayload = pcmFrame,
                            sampleCount = sampleCount,
                            frameType = LanLinkProtocol.FRAME_TYPE_CALIBRATION_PULSE,
                            playAtHostUs = playAtHostUs,
                        )
                    }
                },
            )
            hostCalibrationPlayer = calPlayer
            calPlayer.start()
            Log.i("LanLink", "HOST standalone calibration metronome started")
        } else {
            stopHostCalibrationInternal(emitReset = true)
            host.setCalibrationTone(false)
            Log.i("LanLink", "HOST standalone calibration metronome stopped")
        }
        publishSnapshot()
    }

    private fun stopHostCalibrationInternal(emitReset: Boolean) {
        calibrationTone = false
        hostCalibrationPlayer?.stop()
        hostCalibrationPlayer = null
        if (emitReset && currentRole == LanLinkRole.HOST) {
            hostService?.advanceEpoch("CALIBRATION_STOP", clearBuffer = true)
        }
    }

    fun controlClient(clientId: String, muted: Boolean? = null, volume: Float? = null, deviceOffsetMs: Int? = null) {
        hostService?.controlClient(clientId, muted, volume, deviceOffsetMs)
        publishSnapshot()
    }

    fun kickClient(clientId: String) {
        hostService?.kickClient(clientId)
        publishSnapshot()
    }

    fun setLocalClientOffset(offsetMs: Int) {
        clientSession?.setLocalDeviceOffset(offsetMs)
        publishSnapshot()
    }

    fun setLocalClientMuted(muted: Boolean) {
        clientSession?.setLocalMuted(muted)
        publishSnapshot()
    }

    @Synchronized
    fun stopAll() {
        stopAllInternal()
        publishSnapshot()
    }

    private fun stopAllInternal() {
        stopHostCalibrationInternal(emitReset = false)
        lastRejectSnapshot = null
        hostMembersCollectJob?.cancel()
        hostMembersCollectJob = null
        discovery?.stopScanning()
        hostService?.let { host ->
            discovery?.stopHostAnnounce(host.hostId)
            host.stop("HOST_STOPPED")
        }
        hostService = null
        clientPlayer?.stop()
        clientPlayer = null
        clientSession?.dispose()
        clientSession = null
        currentRole = LanLinkRole.IDLE
        releaseKeepAliveLocks()
        appContext?.let { LanLinkForegroundService.stop(it) }
    }

    private fun ensureDiscovery(context: Context): LanDiscoveryManager {
        discovery?.let { return it }
        return LanDiscoveryManager(context = context).also { disc ->
            discovery = disc
            discoveryCollectJob?.cancel()
            discoveryCollectJob = scope.launch {
                disc.discoveredHosts.collect { publishSnapshot() }
            }
        }
    }

    private fun acquireKeepAliveLocks(context: Context) {
        val appCtx = context.applicationContext
        if (wifiLock?.isHeld != true) {
            val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "pm_lan_link_low_latency").apply {
                    setReferenceCounted(false)
                    runCatching { acquire() }
                }
            }
        }
        if (cpuWakeLock?.isHeld != true) {
            val pm = appCtx.getSystemService(PowerManager::class.java)
            if (pm != null) {
                cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pm:lan_link_mgr_wake").apply {
                    setReferenceCounted(false)
                    runCatching { acquire() }
                }
            }
        }
    }

    private fun releaseKeepAliveLocks() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
        runCatching {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        }
        cpuWakeLock = null
    }

    fun refreshSnapshot() {
        publishSnapshot()
    }

    private fun publishSnapshot() {
        val ip = LanDiscoveryManager.resolvePrimaryLanIpv4()
        val host = hostService
        val client = clientSession
        val qr = if (currentRole == LanLinkRole.HOST && host != null && ip != null) {
            buildString {
                append(LanLinkProtocol.QR_SCHEME)
                append("?v=").append(LanLinkProtocol.VERSION)
                append("&ip=").append(ip)
                append("&port=").append(host.port)
                append("&hostId=").append(host.hostId)
                if (host.pinRequired) append("&pin=").append(host.pinCode)
            }
        } else {
            null
        }
        _state.value = LanLinkUiSnapshot(
            role = currentRole,
            localIp = ip,
            hostId = deviceId,
            wsPort = host?.port ?: 0,
            pinRequired = host?.pinRequired ?: _state.value.pinRequired,
            pinCode = host?.pinCode ?: _state.value.pinCode,
            syncConfig = host?.currentSyncConfig ?: client?.stateFlow?.value?.syncConfig ?: _state.value.syncConfig,
            calibrationTone = calibrationTone,
            scanning = _state.value.scanning,
            discoveredHosts = discovery?.discoveredHosts?.value.orEmpty(),
            members = host?.members.orEmpty(),
            clientState = client?.stateFlow?.value ?: lastRejectSnapshot ?: LanLinkClientSnapshot(),
            clientDriftMs = if (currentRole == LanLinkRole.CLIENT) _state.value.clientDriftMs else 0.0,
            clientBufferFillMs = if (currentRole == LanLinkRole.CLIENT) _state.value.clientBufferFillMs else 0,
            qrUri = qr,
        )
    }

    fun latestClientSyncState(): LanLinkSyncState = clientSession?.stateFlow?.value?.syncState ?: LanLinkSyncState.CALIBRATING
}
