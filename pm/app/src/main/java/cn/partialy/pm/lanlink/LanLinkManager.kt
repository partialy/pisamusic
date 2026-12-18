package cn.partialy.pm.lanlink

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import cn.partialy.pm.lanlink.audio.LanHostTapAudioProcessor
import cn.partialy.pm.lanlink.client.LanClientAudioPlayer
import cn.partialy.pm.lanlink.client.LanLinkClientSession
import cn.partialy.pm.lanlink.client.LanLinkClientSnapshot
import cn.partialy.pm.lanlink.client.LanLinkConnectParams
import cn.partialy.pm.lanlink.discovery.DiscoveredLanHost
import cn.partialy.pm.lanlink.discovery.HostAnnounceInfo
import cn.partialy.pm.lanlink.discovery.LanDiscoveryManager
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
    private val deviceId: String = UUID.randomUUID().toString()
    private val _state = MutableStateFlow(LanLinkUiSnapshot(hostId = deviceId))
    val stateFlow: StateFlow<LanLinkUiSnapshot> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var deviceName: String = Build.MODEL.ifBlank { "Android 手机" }
    @Volatile private var appVersion: String = "3.4.0"
    @Volatile private var currentRole: LanLinkRole = LanLinkRole.IDLE
    @Volatile private var calibrationTone: Boolean = false
    @Volatile private var lastTrack: LanLinkTrackSnapshot? = null
    @Volatile private var lastPlaying: Boolean = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wifiLock: WifiManager.WifiLock? = null
    private var discovery: LanDiscoveryManager? = null
    private var discoveryCollectJob: Job? = null
    private var hostService: LanLinkHostService? = null
    private var hostMembersCollectJob: Job? = null
    private var clientSession: LanLinkClientSession? = null
    private var clientPlayer: LanClientAudioPlayer? = null

    /** 当需要暂停本地 ExoPlayer（如子设备成功连接主设备）时由 MusicService/PlayerEngine 注册 */
    @Volatile var onPauseLocalPlayback: (() -> Unit)? = null
    /** 当进入局域网联动前，检查或退出「一起听」 */
    @Volatile var onBeforeEnterLanLink: (() -> Boolean)? = null

    fun init(context: Context, versionName: String = "3.4.0", customDeviceName: String? = null) {
        if (appContext == null) {
            appContext = context.applicationContext
            appVersion = versionName
            if (!customDeviceName.isNullOrBlank()) {
                deviceName = customDeviceName
            }
        }
    }

    fun hostTapConfig(): LanHostTapAudioProcessor.HostTapConfig {
        val host = hostService
        if (currentRole != LanLinkRole.HOST || host == null || !host.isRunning) {
            return LanHostTapAudioProcessor.HostTapConfig(active = false)
        }
        return LanHostTapAudioProcessor.HostTapConfig(
            active = true,
            syncBufferMs = host.currentSyncConfig.syncBufferMs,
            calibrationTone = calibrationTone,
        )
    }

    fun onHostEncodedFrame(pcmFrame: ByteArray, sampleCount: Int, playAtHostUs: Long) {
        val host = hostService ?: return
        if (currentRole != LanLinkRole.HOST || !host.isRunning) return
        host.broadcastPcmFrame(
            pcmPayload = pcmFrame,
            sampleCount = sampleCount,
            playAtHostUs = playAtHostUs,
        )
    }

    fun notifyTrackChanged(track: LanLinkTrackSnapshot?) {
        lastTrack = track
        if (currentRole == LanLinkRole.HOST) {
            hostService?.updateTrack(track, resetStream = true)
        }
    }

    fun notifyPlaybackState(status: String, positionMs: Long, playbackRate: Float = 1f, resetReason: String? = null) {
        lastPlaying = status == "PLAYING"
        if (currentRole == LanLinkRole.HOST) {
            hostService?.updatePlaybackState(status, positionMs, playbackRate, resetReason)
        }
    }

    @Synchronized
    fun startHost(pinRequired: Boolean = true): Boolean {
        val ctx = appContext ?: return false
        if (onBeforeEnterLanLink?.invoke() == false) return false
        stopAllInternal()

        val host = LanLinkHostService(
            hostId = deviceId,
            deviceName = deviceName,
            platform = "android",
            appVersion = appVersion,
            pinRequired = pinRequired,
        )
        val boundPort = host.start()
        hostService = host
        currentRole = LanLinkRole.HOST
        acquireWifiLock(ctx)
        hostMembersCollectJob?.cancel()
        hostMembersCollectJob = scope.launch {
            host.membersFlow.collect { members ->
                Log.i("LanLink", "HOST members updated: count=${members.size}")
                publishSnapshot()
            }
        }
        Log.i("LanLink", "HOST started on port=$boundPort pinRequired=$pinRequired")

        val disc = ensureDiscovery(ctx)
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

        lastTrack?.let { host.updateTrack(it, resetStream = false) }
        publishSnapshot()
        return true
    }

    @Synchronized
    fun startScanning(): Boolean {
        val ctx = appContext ?: return false
        if (currentRole == LanLinkRole.HOST) {
            stopAllInternal()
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
    fun connectToHost(hostIp: String, wsPort: Int, pin: String? = null, deviceOffsetMs: Int? = null): Boolean {
        val ctx = appContext ?: return false
        if (onBeforeEnterLanLink?.invoke() == false) return false
        stopAllInternal()

        currentRole = LanLinkRole.CLIENT
        acquireWifiLock(ctx)
        onPauseLocalPlayback?.invoke()

        lateinit var session: LanLinkClientSession
        val player = LanClientAudioPlayer(
            driftToleranceProvider = { session.stateFlow.value.syncConfig.driftToleranceMs },
            mutedProvider = { session.stateFlow.value.muted },
            volumeProvider = { session.stateFlow.value.volume },
            onMetrics = { syncState, driftMs, bufferFillMs, droppedFrames, underruns, hardResyncCount ->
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
                player.start()
                publishSnapshot()
            }

            override fun onRejected(code: String, message: String) {
                player.stop()
                publishSnapshot()
            }

            override fun onClockUpdated(clock: ClockFilterSnapshot) {
                publishSnapshot()
            }

            override fun onSyncConfigChanged(config: LanLinkSyncConfig) {
                publishSnapshot()
            }

            override fun onCalibrationTone(enabled: Boolean, intervalMs: Int) {
                calibrationTone = enabled
                publishSnapshot()
            }

            override fun onStreamReset(epoch: Int, reason: String, clearBuffer: Boolean) {
                if (clearBuffer) player.resetBuffer()
            }

            override fun onAudioFrame(frame: LanLinkBinaryFrame, playAtClientUs: Long) {
                player.pushFrame(frame, playAtClientUs)
            }

            override fun onTerminated(type: String, reason: String) {
                player.stop()
                currentRole = LanLinkRole.IDLE
                releaseWifiLock()
                publishSnapshot()
            }

            override fun onDisconnected() {
                player.stop()
                publishSnapshot()
            }
        }
        clientPlayer = player
        clientSession = session
        session.connect(LanLinkConnectParams(hostIp, wsPort, pin, deviceOffsetMs))
        publishSnapshot()
        return true
    }

    fun setPinPolicy(required: Boolean, code: String? = null) {
        hostService?.setPinPolicy(required, code)
        publishSnapshot()
    }

    fun regeneratePin(): String? {
        val code = hostService?.regeneratePin()
        publishSnapshot()
        return code
    }

    fun updateSyncConfig(config: LanLinkSyncConfig) {
        hostService?.updateSyncConfig(config)
        publishSnapshot()
    }

    fun setCalibrationTone(enabled: Boolean) {
        calibrationTone = enabled
        hostService?.setCalibrationTone(enabled)
        publishSnapshot()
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
        calibrationTone = false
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
        releaseWifiLock()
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

    private fun acquireWifiLock(context: Context) {
        if (wifiLock?.isHeld == true) return
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        val mode = WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        wifiLock = wm.createWifiLock(mode, "pm_lan_link_low_latency").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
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
            clientState = client?.stateFlow?.value ?: LanLinkClientSnapshot(),
            clientDriftMs = _state.value.clientDriftMs,
            clientBufferFillMs = _state.value.clientBufferFillMs,
            qrUri = qr,
        )
    }

    fun latestClientSyncState(): LanLinkSyncState = clientSession?.stateFlow?.value?.syncState ?: LanLinkSyncState.CALIBRATING
}
