package cn.partialy.pm.im

import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.socket.client.Ack
import io.socket.client.IO
import io.socket.client.Manager
import io.socket.client.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * `/im` 实时通道传输层抽象，便于 [ImConnectionManager] 与 [ImSessionCoordinator] 在纯 JVM 单测中注入 Fake。
 */
interface ImSocketTransport {
    interface Listener {
        fun onConnected()
        fun onDisconnected(reason: String)
        fun onReconnecting()
        fun onConnectError(errorCode: String?, message: String, fatal: Boolean)
        fun onMessage(event: ImMessageEvent)
        fun onMessageUpdated(event: ImMessageUpdatedEvent) = Unit
        fun onConversationUpdated(event: ImConversationUpdatedEvent)
        fun onReadUpdated(event: ImReadUpdatedEvent)
        fun onUnreadUpdated(event: ImUnreadUpdatedEvent)
        fun onPresence(event: ImPresenceEvent)
        fun onConfigChanged(event: ImConfigChangedEvent)
        fun onProfileUpdated(event: ImProfileUpdatedEvent)
        fun onMuteUpdated(event: ImMuteUpdatedEvent)
    }

    val isConnected: Boolean

    fun connect(token: String, listener: Listener)

    fun disconnect()

    fun emitSync(
        offset: Int = 0,
        limit: Int = 50,
        timeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
        callback: (ImSocketAck<ImSyncAckData>) -> Unit,
    )

    fun emitSend(
        conversationId: String,
        clientMessageId: String,
        content: String,
        timeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
        callback: (ImSocketAck<ImSendMessageResultDto>) -> Unit,
    )

    fun emitRead(
        conversationId: String,
        throughSeq: Long,
        timeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
        callback: (ImSocketAck<ImMarkReadResultDto>) -> Unit,
    )

    companion object {
        const val DEFAULT_ACK_TIMEOUT_MS = 10_000L
    }
}

@Singleton
class ImSocketClient @Inject constructor(
    private val serviceDiscoveryManager: ServiceDiscoveryManager,
) : ImSocketTransport {
    private val gson = Gson()
    private val timeoutScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var listener: ImSocketTransport.Listener? = null

    override val isConnected: Boolean
        get() = socket?.connected() == true

    override fun connect(token: String, listener: ImSocketTransport.Listener) {
        synchronized(lock) {
            disconnectLocked()
            this.listener = listener
            val baseUrl = serviceDiscoveryManager.currentRealtimeBaseUrl().trimEnd('/')
            val namespaceUrl = "$baseUrl/im"
            val options = IO.Options().apply {
                transports = arrayOf("websocket")
                auth = mapOf("token" to "Bearer $token")
                reconnection = true
                reconnectionAttempts = Int.MAX_VALUE
                reconnectionDelay = 1500L
                reconnectionDelayMax = 15_000L
                forceNew = true
            }
            val created = IO.socket(namespaceUrl, options)
            bindListeners(created, listener)
            socket = created
            created.connect()
        }
    }

    override fun disconnect() {
        synchronized(lock) {
            disconnectLocked()
        }
    }

    private fun disconnectLocked() {
        socket?.let { current ->
            runCatching { current.io().off() }
            runCatching { current.off() }
            runCatching { current.disconnect() }
            runCatching { current.close() }
        }
        socket = null
        listener = null
    }

    private fun bindListeners(target: Socket, cb: ImSocketTransport.Listener) {
        target.on(Socket.EVENT_CONNECT) {
            if (socket === target) cb.onConnected()
        }
        target.on(Socket.EVENT_DISCONNECT) { args ->
            if (socket === target) {
                val reason = args.firstOrNull()?.toString().orEmpty()
                cb.onDisconnected(reason)
            }
        }
        target.io().on(Manager.EVENT_RECONNECT_ATTEMPT) {
            if (socket === target) cb.onReconnecting()
        }
        target.on(Socket.EVENT_CONNECT_ERROR) { args ->
            if (socket !== target) return@on
            val (code, message) = parseConnectError(args.firstOrNull())
            val fatal = code != null && code in ImErrorCodes.FATAL_CONNECT_ERRORS
            if (fatal) {
                synchronized(lock) {
                    if (socket === target) disconnectLocked()
                }
            }
            cb.onConnectError(errorCode = code, message = message, fatal = fatal)
        }

        target.on(EVENT_MESSAGE) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImMessageEvent::class.java)?.let(cb::onMessage)
        }
        target.on(EVENT_MESSAGE_UPDATED) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImMessageUpdatedEvent::class.java)?.let(cb::onMessageUpdated)
        }
        target.on(EVENT_CONVERSATION_UPDATED) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImConversationUpdatedEvent::class.java)?.let(cb::onConversationUpdated)
        }
        target.on(EVENT_READ_UPDATED) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImReadUpdatedEvent::class.java)?.let(cb::onReadUpdated)
        }
        target.on(EVENT_UNREAD_UPDATED) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImUnreadUpdatedEvent::class.java)?.let(cb::onUnreadUpdated)
        }
        target.on(EVENT_PRESENCE) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImPresenceEvent::class.java)?.let(cb::onPresence)
        }
        target.on(EVENT_CONFIG_CHANGED) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImConfigChangedEvent::class.java)?.let(cb::onConfigChanged)
        }
        target.on(EVENT_PROFILE_UPDATED) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImProfileUpdatedEvent::class.java)?.let(cb::onProfileUpdated)
        }
        target.on(EVENT_MUTE_UPDATED) { args ->
            if (socket !== target) return@on
            parsePayload(args.firstOrNull(), ImMuteUpdatedEvent::class.java)?.let(cb::onMuteUpdated)
        }
    }

    override fun emitSync(
        offset: Int,
        limit: Int,
        timeoutMs: Long,
        callback: (ImSocketAck<ImSyncAckData>) -> Unit,
    ) {
        val payload = JSONObject().apply {
            put("offset", offset.coerceAtLeast(0))
            put("limit", limit.coerceIn(1, 100))
        }
        emitWithAck(EVENT_SYNC, payload, ImSyncAckData::class.java, timeoutMs, callback)
    }

    override fun emitSend(
        conversationId: String,
        clientMessageId: String,
        content: String,
        timeoutMs: Long,
        callback: (ImSocketAck<ImSendMessageResultDto>) -> Unit,
    ) {
        val payload = JSONObject().apply {
            put("conversationId", conversationId)
            put("clientMessageId", clientMessageId)
            put("content", content)
            put("messageType", "text")
        }
        emitWithAck(EVENT_SEND, payload, ImSendMessageResultDto::class.java, timeoutMs, callback)
    }

    override fun emitRead(
        conversationId: String,
        throughSeq: Long,
        timeoutMs: Long,
        callback: (ImSocketAck<ImMarkReadResultDto>) -> Unit,
    ) {
        val payload = JSONObject().apply {
            put("conversationId", conversationId)
            put("throughSeq", throughSeq.coerceAtLeast(0L))
        }
        emitWithAck(EVENT_READ, payload, ImMarkReadResultDto::class.java, timeoutMs, callback)
    }

    private fun <T> emitWithAck(
        event: String,
        payload: JSONObject,
        dataClass: Class<T>,
        timeoutMs: Long,
        callback: (ImSocketAck<T>) -> Unit,
    ) {
        val active = socket
        if (active == null || !active.connected()) {
            callback(
                ImSocketAck(
                    success = false,
                    code = -1,
                    msg = "实时连接未建立",
                    errorCode = ImErrorCodes.SOCKET_DISCONNECTED,
                ),
            )
            return
        }

        val completed = AtomicBoolean(false)
        val timeoutJob = timeoutScope.launch {
            delay(timeoutMs.coerceAtLeast(1_000L))
            if (completed.compareAndSet(false, true)) {
                callback(
                    ImSocketAck(
                        success = false,
                        code = -1,
                        msg = "实时请求超时",
                        errorCode = ImErrorCodes.SOCKET_TIMEOUT,
                    ),
                )
            }
        }

        active.emit(event, payload, Ack { args ->
            if (completed.compareAndSet(false, true)) {
                timeoutJob.cancel()
                callback(parseAck(args.firstOrNull(), dataClass))
            }
        })
    }

    internal fun <T> parseAck(raw: Any?, dataClass: Class<T>): ImSocketAck<T> {
        val json = toJsonObject(raw) ?: return ImSocketAck(
            success = false,
            code = -1,
            msg = "服务端响应格式异常",
        )
        val success = json.get("success")?.takeIf { !it.isJsonNull }?.asBoolean == true
        val code = json.get("code")?.takeIf { !it.isJsonNull }?.asInt ?: -1
        val msg = json.get("msg")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val errorCode = json.get("errorCode")?.takeIf { !it.isJsonNull }?.asString
        val dataElement = json.get("data")
        val data = if (success && dataElement != null && !dataElement.isJsonNull) {
            runCatching { gson.fromJson(dataElement, dataClass) }.getOrNull()
        } else {
            null
        }
        val errorDetails = if (!success && dataElement != null && dataElement.isJsonObject) {
            buildMap<String, Any?> {
                dataElement.asJsonObject.entrySet().forEach { (k, v) ->
                    put(k, jsonElementToPrimitive(v))
                }
            }
        } else {
            emptyMap()
        }
        return ImSocketAck(
            success = success,
            code = code,
            msg = msg,
            data = data,
            errorCode = errorCode,
            errorDetails = errorDetails,
        )
    }

    internal fun parseConnectError(raw: Any?): Pair<String?, String> {
        val rawMessage = when (raw) {
            is JSONObject -> raw.optString("message").ifBlank { raw.toString() }
            is Throwable -> raw.message.orEmpty().ifBlank { raw.javaClass.simpleName }
            is String -> raw
            else -> raw?.toString().orEmpty()
        }.trim()
        val knownCode = KNOWN_CONNECT_CODES.firstOrNull { code ->
            rawMessage.equals(code, ignoreCase = true) || rawMessage.contains(code, ignoreCase = true)
        }
        return knownCode to rawMessage.ifBlank { "IM 实时连接失败" }
    }

    private fun <T> parsePayload(raw: Any?, clazz: Class<T>): T? {
        val json = toJsonObject(raw) ?: return null
        return runCatching { gson.fromJson(json, clazz) }.getOrNull()
    }

    private fun toJsonObject(raw: Any?): JsonObject? = when (raw) {
        is JsonObject -> raw
        is JSONObject -> runCatching { gson.fromJson(raw.toString(), JsonObject::class.java) }.getOrNull()
        is String -> runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull()
        null -> null
        else -> runCatching { gson.fromJson(gson.toJson(raw), JsonObject::class.java) }.getOrNull()
    }

    private fun jsonElementToPrimitive(element: JsonElement?): Any? {
        if (element == null || element.isJsonNull) return null
        if (element.isJsonPrimitive) {
            val prim = element.asJsonPrimitive
            return when {
                prim.isBoolean -> prim.asBoolean
                prim.isNumber -> prim.asLong
                else -> prim.asString
            }
        }
        return element.toString()
    }

    companion object {
        const val EVENT_SYNC = "im:sync"
        const val EVENT_SEND = "im:send"
        const val EVENT_READ = "im:read"

        const val EVENT_MESSAGE = "im:message"
        const val EVENT_MESSAGE_UPDATED = "im:message_updated"
        const val EVENT_CONVERSATION_UPDATED = "im:conversation_updated"
        const val EVENT_READ_UPDATED = "im:read_updated"
        const val EVENT_UNREAD_UPDATED = "im:unread_updated"
        const val EVENT_PRESENCE = "im:presence"
        const val EVENT_CONFIG_CHANGED = "im:config_changed"
        const val EVENT_PROFILE_UPDATED = "im:profile_updated"
        const val EVENT_MUTE_UPDATED = "im:mute_updated"

        private val KNOWN_CONNECT_CODES = listOf(
            ImErrorCodes.IM_UNAUTHORIZED,
            ImErrorCodes.ACCOUNT_BANNED,
            ImErrorCodes.IM_DISABLED,
            ImErrorCodes.IM_AUTHOR_UNAVAILABLE,
            ImErrorCodes.SETUP_REQUIRED,
            ImErrorCodes.SERVICE_UNAVAILABLE,
        )
    }
}
