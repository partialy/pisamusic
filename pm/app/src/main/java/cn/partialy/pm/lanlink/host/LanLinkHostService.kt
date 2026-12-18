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
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * - 广播 24B 头部二进制 PCM 帧，按子设备独立维护 15 帧背压发送队列。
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
    private val epochStartPending = AtomicBoolean(true)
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
        val wsServer = LanLinkWsServer(
            wsPath = LanLinkProtocol.WS_PATH,
            httpHandler = ::handleHttpRequest,
            onConnection = ::handleIncomingConnection,
        )
        val boundPort = wsServer.start(preferredPort, bindHost)
        server = wsServer
        running.set(true)
        scheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "LanLinkHostScheduler").apply { isDaemon = true }
        }.also { exec ->
            exec.scheduleAtFixedRate({ broadcastMembers() }, 2L, 2L, TimeUnit.SECONDS)
        }
        return boundPort
    }

    @Synchronized
    fun stop(reason: String = "HOST_STOPPED") {
        if (!running.getAndSet(false)) return
        scheduler?.shutdownNow()
        scheduler = null
        val snapshotClients = clients.values.toList()
        clients.clear()
        resumeTokens.clear()
        snapshotClients.forEach { c ->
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

    fun updateSyncConfig(newConfig: LanLinkSyncConfig): LanLinkSyncConfig {
        val prevBuffer = syncConfig.syncBufferMs
        val clamped = newConfig.clamped()
        syncConfig = clamped
        broadcastEnvelope("sync.config_update", clamped)
        if (clamped.syncBufferMs != prevBuffer) {
            advanceEpoch("BUFFER_CHANGED", clearBuffer = true)
        }
        return clamped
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

    fun advanceEpoch(reason: String, clearBuffer: Boolean = true): Int {
        val next = epoch.incrementAndGet()
        frameSeq.set(0)
        epochStartPending.set(true)
        broadcastEnvelope(
            "stream.reset",
            mapOf("epoch" to next, "reason" to reason, "clearBuffer" to clearBuffer),
        )
        return next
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
        resumeTokens.remove(client.sessionToken)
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
    ): LanBroadcastResult {
        val baseFlags = if (epochStartPending.compareAndSet(true, false)) {
            LanLinkProtocol.FLAG_EPOCH_START
        } else {
            0
        }
        val currentEpoch = epoch.get()
        val seq = frameSeq.getAndIncrement()

        var defaultEncoded: ByteArray? = null
        var totalDropped = 0

        for (client in clients.values) {
            val disc = client.conn.consumeDiscontinuityFlag()
            val flags = if (disc) baseFlags or LanLinkProtocol.FLAG_DISCONTINUITY else baseFlags
            val bytes = if (flags == baseFlags) {
                defaultEncoded ?: LanLinkBinaryCodec.encode(
                    LanLinkBinaryHeader(
                        frameType = frameType,
                        codec = LanLinkProtocol.CODEC_PCM_S16LE_48K_2CH,
                        flags = flags,
                        sampleCount = sampleCount,
                        epoch = currentEpoch,
                        seq = seq,
                        playAtHostUs = playAtHostUs,
                    ),
                    pcmPayload,
                ).also { defaultEncoded = it }
            } else {
                LanLinkBinaryCodec.encode(
                    LanLinkBinaryHeader(
                        frameType = frameType,
                        codec = LanLinkProtocol.CODEC_PCM_S16LE_48K_2CH,
                        flags = flags,
                        sampleCount = sampleCount,
                        epoch = currentEpoch,
                        seq = seq,
                        playAtHostUs = playAtHostUs,
                    ),
                    pcmPayload,
                )
            }
            val dropped = client.conn.enqueueAudioFrame(bytes, LanLinkProtocol.HOST_CLIENT_SEND_QUEUE_MAX_FRAMES)
            if (dropped > 0) {
                client.droppedFrames += dropped
                totalDropped += dropped
            }
        }
        return LanBroadcastResult(currentEpoch, seq, playAtHostUs, totalDropped)
    }

    private fun handleHttpRequest(method: String, rawTarget: String): LanHttpResponse {
        if (method != "GET" || !rawTarget.startsWith(LanLinkProtocol.COVER_PATH_PREFIX)) {
            return LanHttpResponse(404, body = "Not Found".toByteArray())
        }
        val pathOnly = rawTarget.substringBefore('?')
        val query = rawTarget.substringAfter('?', "")
        val token = parseQueryParam(query, "token")
        val validToken = !token.isNullOrBlank() && (
            clients.values.any { it.sessionToken == token } || resumeTokens.containsKey(token)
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
                    authedRef.set(handleAuthHello(conn, obj, payload))
                } else {
                    handleClientMessage(current, type, payload, recvUs)
                }
            }

            override fun onClose(conn: LanWsConnection) {
                timeoutFuture?.cancel(false)
                val current = authedRef.get() ?: return
                if (clients.remove(current.clientId, current)) {
                    resumeTokens[current.sessionToken] = SavedResumeState(
                        clientId = current.clientId,
                        deviceOffsetMs = current.deviceOffsetMs,
                        muted = current.muted,
                        expiresAtMs = System.currentTimeMillis() + 60_000L,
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
            if (saved != null && saved.clientId == clientId && saved.expiresAtMs > System.currentTimeMillis()) {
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
            it.conn.close(1000, "REPLACED")
            clients.remove(clientId, it)
        }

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
        clients[clientId] = client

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
        sendEnvelope(client, "auth.welcome", welcome)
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
                resumeTokens.remove(client.sessionToken)
                clients.remove(client.clientId, client)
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
        @Volatile var droppedFrames: Int = 0,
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
