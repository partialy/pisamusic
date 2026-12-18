package cn.partialy.pm.lanlink.host

import android.os.SystemClock
import cn.partialy.pm.lanlink.protocol.LanLinkAudioFormat
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryCodec
import cn.partialy.pm.lanlink.protocol.LanLinkBinaryHeader
import cn.partialy.pm.lanlink.protocol.LanLinkMemberSummary
import cn.partialy.pm.lanlink.protocol.LanLinkPlaybackSnapshot
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.LanLinkSyncConfig
import cn.partialy.pm.lanlink.protocol.LanLinkSyncState
import cn.partialy.pm.lanlink.protocol.LanLinkTrackSnapshot
import cn.partialy.pm.lanlink.protocol.LanUdpAudio
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class LanCoverAsset(
    val contentType: String,
    val bytes: ByteArray,
)

data class LanBroadcastResult(
    val epoch: Int,
    val seq: Int,
    val playAtHostUs: Long,
    val totalDropped: Int,
)

/**
 * 局域网联动主设备服务端（HOST）：
 * - 复用 LanLinkWsServer 在单端口提供 `/lan-link/v1` WebSocket 与封面代理；
 * - 管理 PIN / resumeToken 免密重连、I/O 线程直回 clock.pong、容差配置、单设备静音/偏移/踢出；
 * - 按成员探测 UDP + FEC 能力，旧设备和受限网络继续走 WS。
 */
class LanLinkHostService(
    val hostId: String = UUID.randomUUID().toString(),
    val deviceName: String,
    val platform: String = "android",
    val appVersion: String = "3.4.0",
    private val preferredPort: Int = LanLinkProtocol.DEFAULT_WS_PORT,
    private val bindHost: String = "0.0.0.0",
    pinRequired: Boolean = true,
    pinCode: String? = null,
    initialSyncConfig: LanLinkSyncConfig = LanLinkSyncConfig(),
    val maxClients: Int = 8,
    private val authTimeoutMs: Long = 3_000L,
    private val clockUsProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtimeNanos() / 1000L }.getOrElse { System.nanoTime() / 1000L }
    },
    private val coverResolver: ((coverId: String) -> LanCoverAsset?)? = null,
    private val savedClientOffsetProvider: ((clientId: String) -> Int?)? = null,
    private val onClientOffsetChanged: ((clientId: String, offsetMs: Int) -> Unit)? = null,
    private val onSyncConfigChanged: ((LanLinkSyncConfig) -> Unit)? = null,
) {
    private val gson = Gson()
    private val random = SecureRandom()
    private val clients = ConcurrentHashMap<String, AuthenticatedClient>()
    private val resumeTokens = ConcurrentHashMap<String, SavedResumeState>()

    private val _members = MutableStateFlow<List<LanLinkMemberSummary>>(emptyList())
    val membersFlow: StateFlow<List<LanLinkMemberSummary>> = _members.asStateFlow()

    @Volatile var pinRequired: Boolean = pinRequired
        private set
    @Volatile var pinCode: String = pinCode?.takeIf { PIN_REGEX.matches(it) } ?: generatePin()
        private set
    @Volatile private var syncConfig: LanLinkSyncConfig = initialSyncConfig.clamped()
    @Volatile private var playback: LanLinkPlaybackSnapshot = LanLinkPlaybackSnapshot(
        status = "STOPPED",
        positionMs = 0L,
        hostTimeUs = clockUsProvider(),
        playbackRate = 1.0f,
    )
    @Volatile private var track: LanLinkTrackSnapshot? = null
    @Volatile private var calibrationToneEnabled: Boolean = false

    private val epoch = AtomicInteger(1)
    private val frameSeq = AtomicInteger(0)
    private val streamLock = Any()
    @Volatile private var udp: LanUdpHost? = null
    private val running = AtomicBoolean(false)

    private var server: LanLinkWsServer? = null
    private var scheduler: ScheduledExecutorService? = null

    val isRunning: Boolean
        get() = running.get()

    val port: Int
        get() = server?.port ?: 0

    val currentEpoch: Int
        get() = epoch.get()

    val currentSyncConfig: LanLinkSyncConfig
        get() = syncConfig

    val members: List<LanLinkMemberSummary>
        get() = clients.values.map { it.toSummary() }

    @Synchronized
    fun start(): Int {
        if (running.get() && server != null) return port
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "LanLinkHostScheduler").apply { isDaemon = true }
        }
        scheduler = exec
        val wsServer = LanLinkWsServer(
            wsPath = LanLinkProtocol.WS_PATH,
            httpHandler = ::handleHttpRequest,
            clockUs = clockUsProvider,
            onConnection = ::handleIncomingConnection,
        )
        val boundPort = try {
            wsServer.start(preferredPort, bindHost)
        } catch (e: Exception) {
            exec.shutdownNow()
            scheduler = null
            throw e
        }
        server = wsServer
        running.set(true)
        udp = runCatching {
            LanUdpHost(
                bindHost = bindHost,
                clockUs = clockUsProvider,
                onProbe = ::acceptProbe,
                isAllowedClockPeer = { ip -> clients.values.any { it.ip == ip && !it.conn.isClosed } },
                onFailure = ::fallbackUdp,
            )
        }.getOrNull()
        udp?.start()
        exec.scheduleAtFixedRate({ broadcastMembers() }, 2L, 2L, TimeUnit.SECONDS)
        exec.scheduleAtFixedRate({ maintainClients() }, 1L, 1L, TimeUnit.SECONDS)
        return boundPort
    }

    @Synchronized
    fun stop(reason: String = "HOST_STOPPED") {
        if (!running.getAndSet(false)) return
        scheduler?.shutdownNow()
        scheduler = null
        val snapshotClients = clients.values.toList()
        clients.clear()
        udp?.close()
        udp = null
        resumeTokens.clear()
        snapshotClients.forEach { c ->
            c.udpTarget?.active = false
            sendEnvelope(c, "session.close", mapOf("reason" to reason))
            c.conn.close(1000, reason)
        }
        server?.stop()
        server = null
        _members.value = emptyList()
    }

    fun setPinPolicy(required: Boolean, code: String? = null): String {
        pinRequired = required
        if (code != null && PIN_REGEX.matches(code)) {
            pinCode = code
        } else if (required && !PIN_REGEX.matches(pinCode)) {
            pinCode = generatePin()
        }
        return pinCode
    }

    fun regeneratePin(): String {
        pinCode = generatePin()
        return pinCode
    }

    @Synchronized
    fun updateSyncConfig(newConfig: LanLinkSyncConfig): LanLinkSyncConfig {
        val config = newConfig.clamped()
        if (config == syncConfig) return config
        applySyncConfig(config)
        return config
    }

    private fun applySyncConfig(config: LanLinkSyncConfig) {
        val prevBuffer = syncConfig.syncBufferMs
        syncConfig = config
        broadcastEnvelope("sync.config_update", config)
        if (config.syncBufferMs != prevBuffer) advanceEpoch("BUFFER_CHANGED", clearBuffer = true)
    }

    fun setCalibrationTone(enabled: Boolean, intervalMs: Int = 1000) {
        calibrationToneEnabled = enabled
        broadcastEnvelope(
            "sync.calibration_tone",
            mapOf("enabled" to enabled, "intervalMs" to intervalMs),
        )
    }

    fun updateTrack(nextTrack: LanLinkTrackSnapshot?, resetStream: Boolean = true) {
        track = nextTrack
        broadcastEnvelope("playback.track", nextTrack)
        if (resetStream) {
            advanceEpoch("TRACK_CHANGE", clearBuffer = true)
        }
    }

    fun updatePlaybackState(
        status: String,
        positionMs: Long,
        playbackRate: Float = 1.0f,
        resetReason: String? = null,
    ) {
        val snap = LanLinkPlaybackSnapshot(
            status = status,
            positionMs = positionMs.coerceAtLeast(0L),
            hostTimeUs = clockUsProvider(),
            playbackRate = playbackRate,
        )
        playback = snap
        broadcastEnvelope("playback.state", snap)
        if (!resetReason.isNullOrBlank()) {
            advanceEpoch(resetReason, clearBuffer = true)
        }
    }

    fun advanceEpoch(reason: String, clearBuffer: Boolean = true): Int = synchronized(streamLock) {
        val next = epoch.incrementAndGet()
        frameSeq.set(0)
        udp?.reset(next)
        for (c in clients.values) {
            c.conn.clearAudio()
            c.udpTarget?.apply { lastSeq = -1; heartbeatSeq = -1 }
        }
        broadcastEnvelope(
            "stream.reset",
            mapOf("epoch" to next, "reason" to reason, "clearBuffer" to clearBuffer),
        )
        next
    }

    fun controlClient(
        clientId: String,
        muted: Boolean? = null,
        volume: Float? = null,
        deviceOffsetMs: Int? = null,
    ): Boolean {
        val client = clients[clientId] ?: return false
        val clampedOffset = deviceOffsetMs?.coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
        if (muted != null) client.muted = muted
        if (clampedOffset != null) {
            client.deviceOffsetMs = clampedOffset
            onClientOffsetChanged?.invoke(clientId, clampedOffset)
        }

        val payload = linkedMapOf<String, Any>()
        if (muted != null) payload["muted"] = muted
        if (volume != null) payload["volume"] = volume.coerceIn(0f, 1f)
        if (clampedOffset != null) payload["deviceOffsetMs"] = clampedOffset
        sendEnvelope(client, "sync.client_control", payload)
        broadcastMembers()
        return true
    }

    fun kickClient(clientId: String, reason: String = "REMOVED_BY_HOST"): Boolean {
        val client = clients.remove(clientId) ?: return false
        forgetClient(client)
        sendEnvelope(client, "session.kick", mapOf("reason" to reason))
        client.conn.close(1000, reason)
        broadcastMembers()
        return true
    }

    fun broadcastPcmFrame(
        pcmPayload: ByteArray,
        sampleCount: Int = LanLinkProtocol.AUDIO_SAMPLES_PER_CH_PER_FRAME,
        frameType: Int = if (calibrationToneEnabled) {
            LanLinkProtocol.FRAME_TYPE_CALIBRATION_PULSE
        } else {
            LanLinkProtocol.FRAME_TYPE_AUDIO
        },
        playAtHostUs: Long = clockUsProvider() + syncConfig.syncBufferMs * 1000L,
        expectedEpoch: Int? = null,
    ): LanBroadcastResult = synchronized(streamLock) {
        val currentEpoch = epoch.get()
        if (!running.get() || (expectedEpoch != null && currentEpoch != expectedEpoch)) {
            return LanBroadcastResult(currentEpoch, -1, playAtHostUs, 0)
        }
        val seq = frameSeq.getAndIncrement()
        if (clients.isEmpty()) return LanBroadcastResult(currentEpoch, seq, playAtHostUs, 0)
        // 此处同步复制 PCM，采集层可在本次返回后立即复用原数组。
        val bytes = LanLinkBinaryCodec.encode(
            LanLinkBinaryHeader(
                frameType = frameType,
                flags = if (seq == 0) LanLinkProtocol.FLAG_EPOCH_START else 0,
                sampleCount = sampleCount,
                epoch = currentEpoch,
                seq = seq,
                playAtHostUs = playAtHostUs,
            ),
            pcmPayload,
        )
        val sender = udp?.takeIf { bytes.size <= LanUdpAudio.MAX_AUDIO_PACKET_BYTES }
        var targets: MutableList<LanUdpHost.Target>? = null
        var totalDropped = 0
        val maxFrames = LanLinkProtocol.HOST_CLIENT_SEND_QUEUE_MAX_FRAMES
        for (client in clients.values) {
            val target = client.udpTarget
            if (sender != null && target != null && target.active) {
                if (targets == null) targets = ArrayList()
                targets.add(target)
            } else {
                totalDropped += client.conn.enqueueAudioFrame(
                    bytes,
                    maxFrames,
                    playAtHostUs + client.deviceOffsetMs * 1000L,
                )
            }
        }
        if (sender != null && targets != null) {
            totalDropped += sender.enqueue(bytes, currentEpoch, seq, playAtHostUs, targets)
        }
        LanBroadcastResult(currentEpoch, seq, playAtHostUs, totalDropped)
    }

    @Synchronized
    private fun acceptProbe(key: String, address: InetSocketAddress): Boolean {
        if (!running.get() || udp == null) return false
        val client = clients.values.firstOrNull {
            it.udpKey == key && it.ip == address.address.hostAddress && !it.conn.isClosed
        } ?: return false
        client.udpKey = null
        client.udpTarget = LanUdpHost.Target(address)
        sendEnvelope(client, "audio.transport", mapOf("mode" to "UDP"))
        broadcastMembers()
        return true
    }

    @Synchronized
    private fun fallbackUdp(target: LanUdpHost.Target?) {
        if (target == null) {
            udp?.close()
            udp = null
        }
        for (client in clients.values) {
            if (target == null || client.udpTarget === target) disableUdp(client)
        }
    }

    @Synchronized
    private fun disableUdp(client: AuthenticatedClient) {
        if (client.udpTarget == null && client.udpKey == null) return
        client.udpKey = null
        client.udpTarget?.active = false
        client.udpTarget = null
        sendEnvelope(client, "audio.transport", mapOf("mode" to "WS"))
        broadcastMembers()
    }

    private fun maintainClients() {
        val now = clockUsProvider() / 1000
        resumeTokens.entries.removeIf { it.value.expiresAtMs <= now }
        for (client in clients.values) {
            val target = client.udpTarget ?: continue
            val seq = target.lastSeq
            if (seq < 0 || target.heartbeatSeq == seq) continue
            target.heartbeatSeq = seq
            sendEnvelope(client, "audio.transport", mapOf("mode" to "UDP", "epoch" to currentEpoch, "seq" to seq))
        }
    }

    private fun forgetClient(client: AuthenticatedClient) {
        client.udpTarget?.active = false
        client.udpKey = null
        resumeTokens.entries.removeIf { it.value.clientId == client.clientId }
    }

    private fun handleHttpRequest(method: String, rawTarget: String): LanHttpResponse {
        if (method != "GET" || !rawTarget.startsWith(LanLinkProtocol.COVER_PATH_PREFIX)) {
            return LanHttpResponse(404, body = "Not Found".toByteArray())
        }
        val pathOnly = rawTarget.substringBefore('?')
        val query = rawTarget.substringAfter('?', "")
        val token = parseQueryParam(query, "token")
        val validToken = !token.isNullOrBlank() && (
            clients.values.any { it.sessionToken == token } ||
                (resumeTokens[token]?.expiresAtMs ?: 0L) > clockUsProvider() / 1000
        )
        if (!validToken) {
            return LanHttpResponse(401, body = "Unauthorized".toByteArray())
        }
        val coverId = runCatching {
            URLDecoder.decode(pathOnly.removePrefix(LanLinkProtocol.COVER_PATH_PREFIX), "UTF-8")
        }.getOrNull().orEmpty()
        val resolver = coverResolver
        if (coverId.isBlank() || resolver == null) {
            return LanHttpResponse(404, body = "Cover Not Found".toByteArray())
        }
        val asset = runCatching { resolver.invoke(coverId) }.getOrNull()
            ?: return LanHttpResponse(404, body = "Cover Not Found".toByteArray())
        return LanHttpResponse(200, asset.contentType, asset.bytes)
    }

    private fun handleIncomingConnection(conn: LanWsConnection) {
        val authedRef = AtomicReference<AuthenticatedClient?>(null)
        val timeoutFuture = scheduler?.schedule({
            if (authedRef.get() == null && !conn.isClosed) {
                rejectRaw(conn, "AUTH_TIMEOUT", "连接鉴权超时")
            }
        }, authTimeoutMs, TimeUnit.MILLISECONDS)

        conn.setListener(object : LanWsConnection.Listener {
            override fun onText(conn: LanWsConnection, text: String) {
                val recvUs = clockUsProvider()
                val obj = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return
                val type = obj.get("type")?.asString ?: return
                val payload = obj.getAsJsonObject("payload") ?: return

                val current = authedRef.get()
                if (current == null) {
                    if (type != "auth.hello") {
                        rejectRaw(conn, "AUTH_TIMEOUT", "请先发送 auth.hello 完成握手")
                        return
                    }
                    timeoutFuture?.cancel(false)
                    synchronized(this@LanLinkHostService) {
                        if (running.get() && !conn.isClosed) authedRef.set(handleAuthHello(conn, obj, payload))
                    }
                } else {
                    if (clients[current.clientId] !== current) return
                    handleClientMessage(current, type, payload, recvUs)
                }
            }

            override fun onClose(conn: LanWsConnection) {
                timeoutFuture?.cancel(false)
                synchronized(this@LanLinkHostService) {
                    val current = authedRef.get() ?: return
                    if (!clients.remove(current.clientId, current)) return
                    forgetClient(current)
                    if (!running.get()) return
                    resumeTokens[current.sessionToken] = SavedResumeState(
                        clientId = current.clientId,
                        deviceOffsetMs = current.deviceOffsetMs,
                        muted = current.muted,
                        expiresAtMs = clockUsProvider() / 1000 + 60_000L,
                    )
                    broadcastMembers()
                }
            }
        })
    }

    private fun handleAuthHello(
        conn: LanWsConnection,
        envelope: JsonObject,
        payload: JsonObject,
    ): AuthenticatedClient? {
        val v = envelope.get("v")?.asInt ?: 0
        if (v != LanLinkProtocol.VERSION) {
            rejectRaw(conn, "VERSION_MISMATCH", "协议版本不兼容")
            return null
        }
        val codecs = payload.getAsJsonObject("capabilities")
            ?.getAsJsonArray("codecs")
            ?.mapNotNull { runCatching { it.asString }.getOrNull() }
            .orEmpty()
        if (LanLinkProtocol.AUDIO_CODEC_NAME !in codecs) {
            rejectRaw(conn, "CODEC_UNSUPPORTED", "不支持 48kHz PCM 音频流")
            return null
        }

        val clientId = payload.get("clientId")?.asString.orEmpty()
        if (clientId.isBlank()) {
            rejectRaw(conn, "AUTH_TIMEOUT", "缺少 clientId")
            return null
        }
        val existing = clients[clientId]
        if (existing == null && clients.size >= maxClients) {
            rejectRaw(conn, "ROOM_FULL", "主设备连接数已达上限")
            return null
        }

        val resumeToken = payload.get("resumeToken")?.takeIf { !it.isJsonNull }?.asString
        var resumed: SavedResumeState? = null
        if (!resumeToken.isNullOrBlank()) {
            val saved = resumeTokens[resumeToken]
            if (saved != null && saved.clientId == clientId && saved.expiresAtMs > clockUsProvider() / 1000) {
                resumed = saved
                resumeTokens.remove(resumeToken)
            }
        }

        val incomingPin = payload.get("pin")?.takeIf { !it.isJsonNull }?.asString
        if (pinRequired && resumed == null && incomingPin != pinCode) {
            rejectRaw(conn, "INVALID_PIN", "配对码错误，请重新输入")
            return null
        }

        existing?.let {
            clients.remove(clientId, it)
            forgetClient(it)
            it.conn.close(1000, "REPLACED")
        }
        resumeTokens.entries.removeIf { it.value.clientId == clientId }

        val clientHasSavedOffset = payload.get("hasSavedOffset")?.takeIf { !it.isJsonNull }?.asBoolean == true
        val incomingOffset = payload.get("deviceOffsetMs")?.takeIf { !it.isJsonNull }?.asInt
        val hostSavedOffset = savedClientOffsetProvider?.invoke(clientId)
        val shouldPushHostOffset = resumed == null && !clientHasSavedOffset && hostSavedOffset != null
        val offsetInit = when {
            resumed != null -> resumed.deviceOffsetMs
            clientHasSavedOffset && incomingOffset != null -> incomingOffset
            hostSavedOffset != null -> hostSavedOffset
            else -> incomingOffset ?: 0
        }.coerceIn(
            LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
            LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
        )
        if (clientHasSavedOffset && incomingOffset != null) {
            onClientOffsetChanged?.invoke(clientId, offsetInit)
        }
        val client = AuthenticatedClient(
            conn = conn,
            clientId = clientId,
            sessionId = "sess_${UUID.randomUUID().toString().replace("-", "").take(16)}",
            sessionToken = "tok_${randomTokenHex()}",
            deviceName = payload.get("deviceName")?.asString?.ifBlank { "Pisa Music 设备" } ?: "Pisa Music 设备",
            platform = payload.get("platform")?.asString?.ifBlank { "android" } ?: "android",
            ip = conn.remoteAddress,
            deviceOffsetMs = offsetInit,
            muted = resumed?.muted ?: false,
        )
        val welcome = linkedMapOf<String, Any?>(
            "sessionId" to client.sessionId,
            "sessionToken" to client.sessionToken,
            "hostId" to hostId,
            "hostName" to deviceName,
            "audioFormat" to LanLinkAudioFormat(),
            "syncConfig" to syncConfig,
            "epoch" to epoch.get(),
            "playback" to playback,
            "track" to track,
        )
        val sender = udp
        if (sender != null && payload.getAsJsonObject("capabilities")?.get("udpAudioV1")?.asBoolean == true) {
            val key = UUID.randomUUID().toString().replace("-", "")
            client.udpKey = key
            welcome["udpAudio"] = mapOf("port" to sender.port, "key" to key)
        }
        synchronized(streamLock) {
            welcome["epoch"] = currentEpoch
            sendEnvelope(client, "auth.welcome", welcome)
            clients[clientId] = client
        }
        if (shouldPushHostOffset) {
            sendEnvelope(client, "sync.client_control", mapOf("deviceOffsetMs" to client.deviceOffsetMs))
        }
        if (calibrationToneEnabled) {
            sendEnvelope(client, "sync.calibration_tone", mapOf("enabled" to true, "intervalMs" to 1000))
        }
        broadcastMembers()
        return client
    }

    private fun handleClientMessage(
        client: AuthenticatedClient,
        type: String,
        payload: JsonObject,
        recvUs: Long,
    ) {
        when (type) {
            "audio.fallback" -> disableUdp(client)
            "clock.ping" -> {
                val pingId = payload.get("pingId")?.asLong ?: 0L
                val cSendUs = payload.get("cSendUs")?.asLong ?: 0L
                sendEnvelope(
                    client,
                    "clock.pong",
                    mapOf(
                        "pingId" to pingId,
                        "cSendUs" to cSendUs,
                        "hRecvUs" to recvUs,
                        "hSendUs" to clockUsProvider(),
                    ),
                )
            }
            "sync.metrics_report" -> {
                payload.get("state")?.asString?.let { client.state = it }
                payload.get("rttMs")?.asDouble?.let { client.rttMs = it }
                payload.get("driftMs")?.asDouble?.let { client.driftMs = it }
                payload.get("deviceOffsetMs")?.asInt?.let {
                    client.deviceOffsetMs = it.coerceIn(
                        LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
                        LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
                    )
                }
                payload.get("muted")?.asBoolean?.let { client.muted = it }
                payload.get("hardResyncCount")?.asInt?.let { client.hardResyncCount = it }
                _members.value = members
            }
            "sync.client_offset" -> {
                val offset = payload.get("deviceOffsetMs")?.asInt ?: return
                val clamped = offset.coerceIn(
                    LanLinkProtocol.DEVICE_OFFSET_MIN_MS,
                    LanLinkProtocol.DEVICE_OFFSET_MAX_MS,
                )
                client.deviceOffsetMs = clamped
                onClientOffsetChanged?.invoke(client.clientId, clamped)
                broadcastMembers()
            }
            "session.leave" -> {
                if (!clients.remove(client.clientId, client)) return
                forgetClient(client)
                client.conn.close(1000, "USER_LEFT")
                broadcastMembers()
            }
        }
    }

    private fun rejectRaw(conn: LanWsConnection, code: String, message: String) {
        val env = mapOf(
            "v" to LanLinkProtocol.VERSION,
            "type" to "auth.reject",
            "seq" to 0,
            "payload" to mapOf("code" to code, "message" to message),
        )
        conn.sendText(gson.toJson(env))
        conn.close(1008, code)
    }

    private fun sendEnvelope(client: AuthenticatedClient, type: String, payload: Any?) {
        val env = linkedMapOf(
            "v" to LanLinkProtocol.VERSION,
            "type" to type,
            "seq" to client.outSeq.incrementAndGet(),
            "payload" to payload,
        )
        client.conn.sendText(gson.toJson(env))
    }

    private fun broadcastEnvelope(type: String, payload: Any?) {
        for (c in clients.values) {
            sendEnvelope(c, type, payload)
        }
    }

    private fun broadcastMembers() {
        val list = members
        _members.value = list
        broadcastEnvelope("session.members", mapOf("members" to list))
    }

    private fun generatePin(): String = (1000 + random.nextInt(9000)).toString()

    private fun randomTokenHex(): String {
        val bytes = ByteArray(12)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun parseQueryParam(query: String, key: String): String? {
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            if (k == key) {
                val v = if (idx >= 0) pair.substring(idx + 1) else ""
                return runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            }
        }
        return null
    }

    private class AuthenticatedClient(
        val conn: LanWsConnection,
        val clientId: String,
        val sessionId: String,
        val sessionToken: String,
        val deviceName: String,
        val platform: String,
        val ip: String,
        @Volatile var state: String = LanLinkSyncState.CALIBRATING.name,
        @Volatile var rttMs: Double = 0.0,
        @Volatile var driftMs: Double = 0.0,
        @Volatile var deviceOffsetMs: Int = 0,
        @Volatile var muted: Boolean = false,
        @Volatile var udpKey: String? = null,
        @Volatile var udpTarget: LanUdpHost.Target? = null,
        @Volatile var hardResyncCount: Int = 0,
        val outSeq: AtomicInteger = AtomicInteger(0),
    ) {
        fun toSummary() = LanLinkMemberSummary(
            clientId = clientId,
            deviceName = deviceName,
            platform = platform,
            ip = ip,
            state = state,
            rttMs = rttMs,
            driftMs = driftMs,
            deviceOffsetMs = deviceOffsetMs,
            muted = muted,
            transport = if (udpTarget != null) "UDP" else "WS",
        )
    }

    private data class SavedResumeState(
        val clientId: String,
        val deviceOffsetMs: Int,
        val muted: Boolean,
        val expiresAtMs: Long,
    )

    companion object {
        private val PIN_REGEX = Regex("^\\d{4}$")
    }
}
