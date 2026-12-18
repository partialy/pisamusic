package cn.partialy.pm.lanlink.client

import android.os.SystemClock
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryCodec
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryFrame
import cn.partialy.pm.lanlink.protocol.LanFrameOrder
import cn.partialy.pm.lanlink.protocol.LanLinkMemberSummary
import cn.partialy.pm.lanlink.protocol.LanLinkPlaybackSnapshot
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncConfig
import cn.partialy.pm.lanlink.protocol.LanLinkSyncState
import cn.partialy.pm.lanlink.protocol.LanLinkTrackSnapshot
import cn.partialy.pm.lanlink.sync.ClockFilterSnapshot
import cn.partialy.pm.lanlink.sync.MonotonicClockFilter
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class LanLinkConnectParams(
    val hostIp: String,
    val wsPort: Int,
    val pin: String? = null,
    val deviceOffsetMs: Int? = null,
    val hasSavedOffset: Boolean = false,
)

data class LanLinkClientSnapshot(
    val connected: Boolean = false,
    val reconnecting: Boolean = false,
    val hostId: String? = null,
    val hostName: String? = null,
    val sessionId: String? = null,
    val epoch: Int = 0,
    val syncState: LanLinkSyncState = LanLinkSyncState.CALIBRATING,
    val syncConfig: LanLinkSyncConfig = LanLinkSyncConfig(),
    val deviceOffsetMs: Int = 0,
    val muted: Boolean = false,
    val volume: Float = 1.0f,
    val clock: ClockFilterSnapshot = ClockFilterSnapshot(),
    val playback: LanLinkPlaybackSnapshot? = null,
    val track: LanLinkTrackSnapshot? = null,
    val members: List<LanLinkMemberSummary> = emptyList(),
    val lastRejectCode: String? = null,
    val lastRejectMessage: String? = null,
    val transport: String = "WS",
)

/**
 * 局域网联动子设备会话管理器（CLIENT）：
 * - 使用 OkHttp WebSocket 连接 `/lan-link/v1`；
 * - 完成 auth.hello 握手、8 次快扫 + 2s 稳态单调时钟校时；
 * - 执行旧 epoch 帧丢弃、新 epoch+EPOCH_START 抢先切流、1Hz 遥测上报与免 PIN 退避重连。
 */
class LanLinkClientSession(
    val clientId: String = UUID.randomUUID().toString(),
    val deviceName: String,
    val platform: String = "android",
    val appVersion: String = "3.4.0",
    val outputLatencyHintMs: Int = 42,
    private val autoReconnect: Boolean = true,
    private val calibrationIntervalMs: Long = 50L,
    private val steadyClockIntervalMs: Long = 1_000L,
    private val metricsIntervalMs: Long = 1_000L,
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .build(),
    private val clockUsProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtimeNanos() / 1000L }.getOrElse { System.nanoTime() / 1000L }
    },
    private val allowUdpAudio: Boolean = true,
) {
    interface Listener {
        fun onStateChanged(snapshot: LanLinkClientSnapshot) {}
        fun onWelcome(snapshot: LanLinkClientSnapshot) {}
        fun onRejected(code: String, message: String) {}
        fun onClockUpdated(clock: ClockFilterSnapshot) {}
        fun onSyncConfigChanged(config: LanLinkSyncConfig) {}
        fun onCalibrationTone(enabled: Boolean, intervalMs: Int) {}
        fun onDeviceOffsetChanged(hostId: String?, offsetMs: Int) {}
        fun onStreamReset(epoch: Int, reason: String, clearBuffer: Boolean) {}
        fun onAudioFrame(frame: LanLinkBinaryFrame, playAtClientUs: Long) {}
        fun onTerminated(type: String, reason: String) {}
        fun onDisconnected() {}
    }

    private val gson = Gson()
    private val clockFilter = MonotonicClockFilter()
    private val _state = MutableStateFlow(LanLinkClientSnapshot())
    val stateFlow: StateFlow<LanLinkClientSnapshot> = _state.asStateFlow()

    @Volatile var listener: Listener? = null

    private var scheduler: ScheduledExecutorService? = null
    private var clockFuture: ScheduledFuture<*>? = null
    private var metricsFuture: ScheduledFuture<*>? = null
    private var reconnectFuture: ScheduledFuture<*>? = null
    private var welcomeFuture: ScheduledFuture<*>? = null
    private val frameOrder = LanFrameOrder()
    @Volatile private var receiver: LanUdpReceiver? = null
    @Volatile private var transport = "WS"
    @Volatile private var lostFrames = 0
    private val generation = AtomicLong()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var connectParams: LanLinkConnectParams? = null
    @Volatile private var resumeToken: String? = null
    private val intentionalClose = AtomicBoolean(false)
    private val connectedFlag = AtomicBoolean(false)
    private val reconnectingFlag = AtomicBoolean(false)
    private val reconnectAttempt = AtomicInteger(0)
    private val outSeq = AtomicInteger(0)
    private val pingSeq = AtomicLong(0L)
    private val calibrationBurstLeft = AtomicInteger(0)

    @Volatile private var hostId: String? = null
    @Volatile private var hostName: String? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var currentEpoch: Int = 0
    @Volatile private var syncState: LanLinkSyncState = LanLinkSyncState.CALIBRATING
    @Volatile private var syncConfig: LanLinkSyncConfig = LanLinkSyncConfig()
    @Volatile private var deviceOffsetMs: Int = 0
    @Volatile private var muted: Boolean = false
    @Volatile private var volume: Float = 1.0f
    @Volatile private var playback: LanLinkPlaybackSnapshot? = null
    @Volatile private var track: LanLinkTrackSnapshot? = null
    @Volatile private var members: List<LanLinkMemberSummary> = emptyList()
    @Volatile private var lastRejectCode: String? = null
    @Volatile private var lastRejectMessage: String? = null

    // 下游 AudioTrack 播放器回填的遥测数据
    @Volatile private var lastDriftMs: Double = 0.0
    @Volatile private var lastBufferFillMs: Int = 0
    @Volatile private var droppedFrames: Int = 0
    @Volatile private var underruns: Int = 0
    @Volatile private var hardResyncCount: Int = 0

    fun connect(params: LanLinkConnectParams) {
        disconnectInternal(emitReset = false)
        ensureScheduler()
        resumeToken = null
        intentionalClose.set(false)
        connectParams = params
        if (params.deviceOffsetMs != null) {
            deviceOffsetMs = params.deviceOffsetMs.coerceIn(
                LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
                LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
            )
        }
        lastRejectCode = null
        lastRejectMessage = null
        reconnectAttempt.set(0)
        openSocket(generation.get())
    }

    fun disconnect(reason: String = "USER_LEFT") {
        intentionalClose.set(true)
        resumeToken = null
        connectParams = null
        ws?.let { socket ->
            sendEnvelope(socket, "session.leave", mapOf("reason" to reason))
        }
        disconnectInternal(emitReset = true)
    }

    fun dispose() {
        disconnect("DISPOSED")
        scheduler?.shutdownNow()
        scheduler = null
    }

    fun setLocalDeviceOffset(offsetMs: Int) {
        val clamped = offsetMs.coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
        deviceOffsetMs = clamped
        ws?.takeIf { connectedFlag.get() }?.let {
            sendEnvelope(it, "sync.client_offset", mapOf("deviceOffsetMs" to clamped))
        }
        listener?.onDeviceOffsetChanged(hostId, clamped)
        publishSnapshot()
    }

    fun setLocalMuted(isMuted: Boolean) {
        muted = isMuted
        publishSnapshot()
    }

    fun updatePlaybackTelemetry(
        syncState: LanLinkSyncState? = null,
        driftMs: Double? = null,
        bufferFillMs: Int? = null,
        droppedFrames: Int? = null,
        underruns: Int? = null,
        hardResyncCount: Int? = null,
    ) {
        val stateChanged = syncState != null && syncState != this.syncState
        if (syncState != null) this.syncState = syncState
        if (driftMs != null) this.lastDriftMs = driftMs
        if (bufferFillMs != null) this.lastBufferFillMs = bufferFillMs
        if (droppedFrames != null) this.droppedFrames = droppedFrames
        if (underruns != null) this.underruns = underruns
        if (hardResyncCount != null) this.hardResyncCount = hardResyncCount
        if (stateChanged) publishSnapshot()
    }

    fun resolvePlayAtClientUs(playAtHostUs: Long): Long =
        clockFilter.hostToClientUs(playAtHostUs, deviceOffsetMs, clockUsProvider())

    @Synchronized
    private fun ensureScheduler() {
        if (scheduler == null || scheduler?.isShutdown == true) {
            scheduler = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "LanLinkClientScheduler").apply { isDaemon = true }
            }
        }
    }

    @Synchronized
    private fun openSocket(expectedGeneration: Long) {
        if (generation.get() != expectedGeneration || intentionalClose.get()) return
        val params = connectParams ?: return
        val url = "ws://${params.hostIp}:${params.wsPort}${LanLinkProtocol.WS_PATH}"
        val request = Request.Builder().url(url).build()
        lateinit var created: WebSocket
        created = okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (ws !== webSocket) return
                    outSeq.set(0)
                    val hello = linkedMapOf<String, Any?>(
                        "clientId" to clientId,
                        "deviceName" to deviceName,
                        "platform" to platform,
                        "appVersion" to appVersion,
                        "pin" to if (resumeToken != null) null else params.pin,
                        "resumeToken" to resumeToken,
                        "deviceOffsetMs" to deviceOffsetMs,
                        "hasSavedOffset" to params.hasSavedOffset,
                        "capabilities" to mapOf(
                            "codecs" to listOf(LanLinkProtocol.AUDIO_CODEC_NAME),
                            "sampleRates" to listOf(LanLinkProtocol.AUDIO_SAMPLE_RATE),
                            "outputLatencyHintMs" to outputLatencyHintMs,
                            "udpAudioV1" to allowUdpAudio,
                        ),
                    )
                    sendEnvelope(webSocket, "auth.hello", hello)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (ws !== webSocket) return
                    runCatching { handleTextMessage(text) }.onFailure { webSocket.cancel() }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (ws !== webSocket) return
                    val frame = LanLinkBinaryCodec.decode(bytes.toByteArray()) ?: return
                    handleAudioFrame(webSocket, null, frame)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, "Closing")
                    handleSocketLost(webSocket)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleSocketLost(webSocket)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handleSocketLost(webSocket)
                }
            },
        )
        ws = created
        welcomeFuture = scheduler?.schedule({
            if (ws === created && !connectedFlag.get()) created.cancel()
        }, 8L, TimeUnit.SECONDS)
    }

    private fun handleSocketLost(webSocket: WebSocket) {
        val expectedGeneration = generation.get()
        val wasConnected = synchronized(this) {
            if (ws !== webSocket) return
            ws = null
            stopPeriodicTasks()
            connectedFlag.getAndSet(false)
        }
        stopAudioTransport()
        if (wasConnected) listener?.onDisconnected()
        if (expectedGeneration != generation.get()) return
        if (!intentionalClose.get() && autoReconnect && connectParams != null && lastRejectCode == null) {
            val attempt = reconnectAttempt.getAndIncrement()
            if (attempt < RECONNECT_BACKOFF_MS.size) {
                val delayMs = RECONNECT_BACKOFF_MS[attempt]
                reconnectingFlag.set(true)
                publishSnapshot()
                reconnectFuture = scheduler?.schedule({ openSocket(expectedGeneration) }, delayMs, TimeUnit.MILLISECONDS)
                return
            }
        }
        reconnectingFlag.set(false)
        publishSnapshot()
        if (!intentionalClose.get() && generation.get() == expectedGeneration) {
            intentionalClose.set(true)
            resumeToken = null
            connectParams = null
            listener?.onTerminated("session.lost", "连接中断，请重新连接")
        }
    }

    private fun handleTextMessage(raw: String) {
        val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return
        val type = obj.get("type")?.asString ?: return
        val payloadEl = obj.get("payload")

        when (type) {
            "auth.welcome" -> {
                val activeWs = ws ?: return
                if (connectedFlag.get() || intentionalClose.get()) return
                welcomeFuture?.cancel(false)
                val p = payloadEl?.asJsonObject ?: return
                connectedFlag.set(true)
                reconnectingFlag.set(false)
                reconnectAttempt.set(0)
                hostId = p.get("hostId")?.asString
                hostName = p.get("hostName")?.asString
                sessionId = p.get("sessionId")?.asString
                resumeToken = p.get("sessionToken")?.asString
                p.getAsJsonObject("syncConfig")?.let {
                    syncConfig = readSyncConfig(it)
                }
                currentEpoch = p.get("epoch")?.asInt ?: 0
                playback = p.get("playback")?.takeIf { !it.isJsonNull }?.let {
                    gson.fromJson(it, LanLinkPlaybackSnapshot::class.java)
                }
                track = p.get("track")?.takeIf { !it.isJsonNull }?.let {
                    gson.fromJson(it, LanLinkTrackSnapshot::class.java)
                }
                syncState = LanLinkSyncState.CALIBRATING
                clockFilter.reset()
                startClockLoop()
                startMetricsLoop()
                val snap = publishSnapshot()
                listener?.onWelcome(snap)
                if (allowUdpAudio && ws === activeWs && p.get("udpAudio")?.isJsonObject == true) {
                    startUdp(activeWs, p.getAsJsonObject("udpAudio"))
                }
            }
            "auth.reject" -> {
                val p = payloadEl?.asJsonObject ?: return
                val code = p.get("code")?.asString.orEmpty()
                val message = p.get("message")?.asString.orEmpty()
                lastRejectCode = code
                lastRejectMessage = message
                intentionalClose.set(true)
                resumeToken = null
                connectParams = null
                disconnectInternal(emitReset = true)
                listener?.onRejected(code, message)
            }
            "clock.pong" -> {
                val cRecvUs = clockUsProvider()
                val p = payloadEl?.asJsonObject ?: return
                handleClockPong(
                    cSendUs = p.get("cSendUs")?.asLong ?: 0L,
                    hRecvUs = p.get("hRecvUs")?.asLong ?: 0L,
                    hSendUs = p.get("hSendUs")?.asLong ?: 0L,
                    cRecvUs = cRecvUs,
                )
            }
            "sync.config_update" -> {
                val cfg = readSyncConfig(payloadEl?.asJsonObject ?: return)
                syncConfig = cfg
                publishSnapshot()
                listener?.onSyncConfigChanged(cfg)
            }
            "sync.client_control" -> {
                val p = payloadEl?.asJsonObject ?: return
                p.get("muted")?.asBoolean?.let { muted = it }
                p.get("volume")?.asFloat?.let { volume = it.coerceIn(0f, 1f) }
                p.get("deviceOffsetMs")?.asInt?.let {
                    val clamped = it.coerceIn(
                        LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
                        LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
                    )
                    deviceOffsetMs = clamped
                    listener?.onDeviceOffsetChanged(hostId, clamped)
                }
                publishSnapshot()
            }
            "sync.calibration_tone" -> {
                val p = payloadEl?.asJsonObject ?: return
                val enabled = p.get("enabled")?.asBoolean ?: false
                val intervalMs = p.get("intervalMs")?.asInt ?: 1000
                listener?.onCalibrationTone(enabled, intervalMs)
            }
            "audio.transport" -> {
                val payload = payloadEl?.asJsonObject ?: return
                val current = receiver ?: return
                if (payload.get("mode")?.asString == "UDP") {
                    transport = "UDP"
                    current.heartbeat(payload.has("seq"))
                } else {
                    switchToWs(current, notify = false)
                }
                publishSnapshot()
            }
            "stream.reset" -> {
                val p = payloadEl?.asJsonObject ?: return
                val nextEpoch = p.get("epoch")?.asInt ?: return
                resetEpoch(nextEpoch, p.get("reason")?.asString.orEmpty(), p.get("clearBuffer")?.asBoolean ?: true)
            }
            "playback.track" -> {
                track = payloadEl?.takeIf { !it.isJsonNull }?.let {
                    gson.fromJson(it, LanLinkTrackSnapshot::class.java)
                }
                publishSnapshot()
            }
            "playback.state" -> {
                playback = payloadEl?.takeIf { !it.isJsonNull }?.let {
                    gson.fromJson(it, LanLinkPlaybackSnapshot::class.java)
                }
                publishSnapshot()
            }
            "session.members" -> {
                val arr = payloadEl?.asJsonObject?.getAsJsonArray("members")
                members = if (arr != null) {
                    gson.fromJson(arr, MEMBER_LIST_TYPE)
                } else {
                    emptyList()
                }
                publishSnapshot()
            }
            "session.kick", "session.close" -> {
                val reason = payloadEl?.asJsonObject?.get("reason")?.asString.orEmpty()
                intentionalClose.set(true)
                resumeToken = null
                connectParams = null
                disconnectInternal(emitReset = true)
                listener?.onTerminated(type, reason)
            }
        }
    }

    private fun handleClockPong(cSendUs: Long, hRecvUs: Long, hSendUs: Long, cRecvUs: Long) {
        if (cRecvUs < cSendUs || cRecvUs - cSendUs > 2_000_000L) return
        val snap = clockFilter.addTimestampExchange(
            cSendUs = cSendUs,
            hRecvUs = hRecvUs,
            hSendUs = hSendUs,
            cRecvUs = cRecvUs,
        )
        if (snap.calibrated && syncState == LanLinkSyncState.CALIBRATING) {
            syncState = LanLinkSyncState.BUFFERING
        }
        publishSnapshot()
        listener?.onClockUpdated(snap)
    }

    private fun readSyncConfig(obj: JsonObject): LanLinkSyncConfig =
        gson.fromJson(obj, LanLinkSyncConfig::class.java).clamped()

    private fun startUdp(activeWs: WebSocket, offer: JsonObject) {
        val host = connectParams?.hostIp ?: return
        val port = offer.get("port")?.asInt ?: return
        val key = offer.get("key")?.asString ?: return
        val next = LanUdpReceiver(
            clockUsProvider,
            onConfirmed = { source ->
                if (source === receiver && ws === activeWs && transport != "UDP") {
                    transport = "UDP"
                    publishSnapshot()
                }
            },
            onClockPong = { source, pong, cRecvUs ->
                if (source === receiver && ws === activeWs) {
                    handleClockPong(pong.cSendUs, pong.hRecvUs, pong.hSendUs, cRecvUs)
                }
            },
            onFrame = { source, frame -> handleAudioFrame(activeWs, source, frame) },
            onIdle = { source ->
                synchronized(frameOrder) {
                    if (source === receiver && ws === activeWs) {
                        frameOrder.flush(::deliverAudio)
                        updateLoss(source)
                    }
                }
            },
            onFallback = { source -> switchToWs(source, notify = true) },
        )
        synchronized(frameOrder) {
            if (ws !== activeWs || !connectedFlag.get()) return
            receiver = next
            next.reset(currentEpoch)
        }
        next.start(host, port, key)
    }

    private fun switchToWs(source: LanUdpReceiver, notify: Boolean) {
        synchronized(frameOrder) {
            if (receiver !== source) return
            source.close()
            receiver = null
            transport = "WS"
            frameOrder.flush(::deliverAudio)
            if (notify) ws?.let { sendEnvelope(it, "audio.fallback", emptyMap<String, String>()) }
        }
        publishSnapshot()
    }

    private fun stopAudioTransport() {
        synchronized(frameOrder) {
            receiver?.close()
            receiver = null
            transport = "WS"
            lostFrames = 0
            frameOrder.reset()
        }
    }

    private fun resetEpoch(epoch: Int, reason: String, clearBuffer: Boolean) {
        synchronized(frameOrder) {
            // UDP 首帧可能抢先于 WS reset。相同代次不要再次清掉刚交付的新音频。
            if (epoch <= currentEpoch) return
            currentEpoch = epoch
            receiver?.reset(epoch)
            frameOrder.reset()
            lostFrames = 0
            listener?.onStreamReset(epoch, reason, clearBuffer)
        }
        publishSnapshot()
    }

    private fun handleAudioFrame(socket: WebSocket, source: LanUdpReceiver?, frame: LanLinkBinaryFrame) {
        synchronized(frameOrder) {
            if (!connectedFlag.get() || socket !== ws || (source != null && source !== receiver)) return
            val header = frame.header
            if (header.epoch < currentEpoch) return
            if (header.epoch > currentEpoch) {
                if (header.flags and LanLinkProtocol.FLAG_EPOCH_START == 0) return
                resetEpoch(header.epoch, "TRACK_CHANGE", true)
            }
            if (header.frameType != LanLinkProtocol.FRAME_TYPE_AUDIO &&
                header.frameType != LanLinkProtocol.FRAME_TYPE_CALIBRATION_PULSE
            ) return
            // 首个时钟样本返回前，两台设备的单调时钟原点不可比较。
            if (clockFilter.snapshot().sampleCount == 0) return
            frameOrder.accept(frame, source != null, ::deliverAudio)
            updateLoss(source)
        }
    }

    private fun deliverAudio(frame: LanLinkBinaryFrame) {
        listener?.onAudioFrame(frame, resolvePlayAtClientUs(frame.header.playAtHostUs))
    }

    private fun updateLoss(source: LanUdpReceiver?) {
        val previous = lostFrames
        lostFrames = frameOrder.lostFrames
        source?.lost(lostFrames - previous)
    }

    private fun startClockLoop() {
        clockFuture?.cancel(false)
        calibrationBurstLeft.set(8)
        scheduleNextClockPing(0L)
    }

    private fun scheduleNextClockPing(delayMs: Long) {
        clockFuture = scheduler?.schedule({
            val socket = ws
            if (!connectedFlag.get() || socket == null) return@schedule
            val pingId = pingSeq.incrementAndGet()
            val cSendUs = clockUsProvider()
            val sentUdp = transport == "UDP" && receiver?.sendClockPing(pingId, cSendUs) == true
            if (!sentUdp) {
                sendEnvelope(
                    socket,
                    "clock.ping",
                    mapOf("pingId" to pingId, "cSendUs" to cSendUs),
                )
            }
            val left = calibrationBurstLeft.getAndDecrement()
            val nextDelay = if (left > 0) calibrationIntervalMs else steadyClockIntervalMs
            scheduleNextClockPing(nextDelay)
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun startMetricsLoop() {
        metricsFuture?.cancel(false)
        metricsFuture = scheduler?.scheduleAtFixedRate({
            val socket = ws
            if (!connectedFlag.get() || socket == null) return@scheduleAtFixedRate
            val clockSnap = clockFilter.snapshot()
            sendEnvelope(
                socket,
                "sync.metrics_report",
                mapOf(
                    "state" to syncState.name,
                    "rttMs" to (clockSnap.bestRttUs / 1000.0),
                    "driftMs" to lastDriftMs,
                    "bufferFillMs" to lastBufferFillMs,
                    "deviceOffsetMs" to deviceOffsetMs,
                    "muted" to muted,
                    "droppedFrames" to droppedFrames,
                    "lostFrames" to lostFrames,
                    "underruns" to underruns,
                    "hardResyncCount" to hardResyncCount,
                ),
            )
        }, metricsIntervalMs, metricsIntervalMs, TimeUnit.MILLISECONDS)
    }

    private fun sendEnvelope(socket: WebSocket, type: String, payload: Any?) {
        val env = linkedMapOf(
            "v" to LanLinkProtocol.VERSION,
            "type" to type,
            "seq" to outSeq.incrementAndGet(),
            "payload" to payload,
        )
        socket.send(gson.toJson(env))
    }

    private fun stopPeriodicTasks() {
        welcomeFuture?.cancel(false)
        welcomeFuture = null
        clockFuture?.cancel(false)
        clockFuture = null
        metricsFuture?.cancel(false)
        metricsFuture = null
        reconnectFuture?.cancel(false)
        reconnectFuture = null
    }

    private fun disconnectInternal(emitReset: Boolean) {
        val old = synchronized(this) {
            generation.incrementAndGet()
            stopPeriodicTasks()
            ws.also { ws = null }
        }
        stopAudioTransport()
        old?.close(1000, "Client closing")
        connectedFlag.set(false)
        reconnectingFlag.set(false)
        if (emitReset) {
            hostId = null
            hostName = null
            sessionId = null
            members = emptyList()
        }
        publishSnapshot()
    }

    private fun publishSnapshot(): LanLinkClientSnapshot {
        val snap = LanLinkClientSnapshot(
            connected = connectedFlag.get(),
            reconnecting = reconnectingFlag.get(),
            hostId = hostId,
            hostName = hostName,
            sessionId = sessionId,
            epoch = currentEpoch,
            syncState = syncState,
            syncConfig = syncConfig,
            deviceOffsetMs = deviceOffsetMs,
            muted = muted,
            volume = volume,
            clock = clockFilter.snapshot(),
            playback = playback,
            track = track,
            members = members,
            lastRejectCode = lastRejectCode,
            lastRejectMessage = lastRejectMessage,
            transport = transport,
        )
        _state.value = snap
        listener?.onStateChanged(snap)
        return snap
    }

    companion object {
        private val RECONNECT_BACKOFF_MS = longArrayOf(500L, 1000L, 1500L, 2000L, 3000L, 4000L, 5000L)
        private val MEMBER_LIST_TYPE = object : TypeToken<List<LanLinkMemberSummary>>() {}.type
    }
}
