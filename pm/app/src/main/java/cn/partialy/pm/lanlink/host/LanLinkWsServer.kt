package cn.partialy.pm.lanlink.host

import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

interface LanWsConnection {
    val id: String
    val remoteAddress: String
    val isClosed: Boolean
    fun sendText(text: String): Boolean
    fun enqueueAudioFrame(frame: ByteArray, maxQueueFrames: Int, deadlineUs: Long): Int
    fun clearAudio()
    fun close(code: Int = 1000, reason: String = "")
    fun setListener(listener: Listener)

    interface Listener {
        fun onText(conn: LanWsConnection, text: String) {}
        fun onBinary(conn: LanWsConnection, bytes: ByteArray) {}
        fun onClose(conn: LanWsConnection) {}
    }
}

data class LanHttpResponse(
    val statusCode: Int,
    val contentType: String = "text/plain; charset=utf-8",
    val body: ByteArray = ByteArray(0),
)

/**
 * 零外部依赖的纯 Kotlin HTTP + RFC 6455 WebSocket 单端口复用服务器。
 * - 支持 `/lan-link/v1` WebSocket 文本/二进制双向帧；
 * - 每台设备一个串行写线程，控制消息优先，队列过载时丢弃过期音频；
 * - 支持 `/lan-link/v1/cover/{id}` 本地封面代理 HTTP GET。
 */
class LanLinkWsServer(
    private val wsPath: String,
    private val httpHandler: ((method: String, rawTarget: String) -> LanHttpResponse)? = null,
    private val clockUs: () -> Long = { System.nanoTime() / 1000L },
    private val onConnection: (LanWsConnection) -> Unit,
) {
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
    private var closeExecutor: ScheduledExecutorService? = null
    private val handshakes = CopyOnWriteArraySet<Socket>()
    private val connections = CopyOnWriteArraySet<SocketLanWsConnection>()
    private val running = AtomicBoolean(false)

    val port: Int
        get() = serverSocket?.localPort ?: 0

    @Synchronized
    fun start(preferredPort: Int, bindHost: String = "0.0.0.0"): Int {
        if (running.get()) return port
        val ss = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindHost, preferredPort))
            }
        } catch (err: Exception) {
            if (preferredPort != 0) {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindHost, 0))
                }
            } else {
                throw err
            }
        }
        serverSocket = ss
        running.set(true)
        acceptExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "LanLinkWsAccept").apply { isDaemon = true } }
        clientExecutor = Executors.newCachedThreadPool { r -> Thread(r, "LanLinkWsClient").apply { isDaemon = true } }
        closeExecutor = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "LanLinkWsClose").apply { isDaemon = true } }
        acceptExecutor?.execute { acceptLoop(ss) }
        return ss.localPort
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        handshakes.forEach { runCatching { it.close() } }
        handshakes.clear()
        connections.forEach { it.close(1001, "Server closing") }
        connections.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptExecutor?.shutdownNow()
        acceptExecutor = null
        clientExecutor?.shutdown()
        clientExecutor = null
        closeExecutor?.shutdown()
        closeExecutor = null
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            val socket = try {
                ss.accept()
            } catch (_: Exception) {
                break
            }
            synchronized(this) {
                if (!running.get() || ss !== serverSocket || handshakes.size + connections.size >= 32) {
                    socket.close()
                } else {
                    handshakes.add(socket)
                    clientExecutor?.execute { handleSocket(socket) }
                }
            }
        }
    }

    private fun handleSocket(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 10_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val requestLine = readAsciiLine(input) ?: run {
                socket.close()
                return
            }
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                socket.close()
                return
            }
            val method = parts[0]
            val rawTarget = parts[1]
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }

            val upgrade = headers["upgrade"]?.lowercase()
            val pathOnly = rawTarget.substringBefore('?')
            if (upgrade == "websocket" && pathOnly == wsPath) {
                val secKey = headers["sec-websocket-key"]
                if (secKey.isNullOrBlank()) {
                    writeHttp(output, LanHttpResponse(400, body = "Missing Sec-WebSocket-Key".toByteArray()))
                    socket.close()
                    return
                }
                val accept = computeWebSocketAccept(secKey)
                val handshake = buildString {
                    append("HTTP/1.1 101 Switching Protocols\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Accept: ").append(accept).append("\r\n\r\n")
                }
                output.write(handshake.toByteArray(Charsets.US_ASCII))
                output.flush()
                // 即使没有音乐，子设备也会周期性上报时钟与指标；留 30s 容忍息屏切换 Wi-Fi 省电毛刺。
                socket.soTimeout = 30_000
                val conn = synchronized(this) {
                    if (!running.get() || !handshakes.remove(socket)) {
                        socket.close()
                        return
                    }
                    SocketLanWsConnection(socket, input, output, clockUs, checkNotNull(closeExecutor)) {
                        connections.remove(it)
                    }.also {
                        connections.add(it)
                        it.startWriter(checkNotNull(clientExecutor))
                    }
                }
                onConnection(conn)
                conn.readLoop()
            } else {
                val resp = httpHandler?.invoke(method, rawTarget)
                    ?: LanHttpResponse(404, body = "Not Found".toByteArray())
                writeHttp(output, resp)
                socket.close()
            }
        } catch (_: Exception) {
            runCatching { socket.close() }
        } finally {
            handshakes.remove(socket)
        }
    }

    private fun writeHttp(output: BufferedOutputStream, resp: LanHttpResponse) {
        val reason = when (resp.statusCode) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            else -> "Internal Server Error"
        }
        val header = buildString {
            append("HTTP/1.1 ").append(resp.statusCode).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(resp.contentType).append("\r\n")
            append("Content-Length: ").append(resp.body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        if (resp.body.isNotEmpty()) output.write(resp.body)
        output.flush()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val out = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString("US-ASCII")
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.US_ASCII)
            }
            out.write(b)
            if (out.size() > 8192) throw IllegalStateException("Header line too long")
        }
    }

    companion object {
        fun computeWebSocketAccept(secKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((secKey + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }

        fun encodeServerFrame(opcode: Int, payload: ByteArray): ByteArray {
            val len = payload.size
            val headerLen = when {
                len < 126 -> 2
                len <= 0xFFFF -> 4
                else -> 10
            }
            val out = ByteArray(headerLen + len)
            out[0] = (0x80 or (opcode and 0x0F)).toByte()
            when {
                len < 126 -> out[1] = len.toByte()
                len <= 0xFFFF -> {
                    out[1] = 126.toByte()
                    out[2] = ((len ushr 8) and 0xFF).toByte()
                    out[3] = (len and 0xFF).toByte()
                }
                else -> {
                    out[1] = 127.toByte()
                    val longLen = len.toLong()
                    for (i in 0 until 8) {
                        out[2 + i] = ((longLen ushr ((7 - i) * 8)) and 0xFFL).toByte()
                    }
                }
            }
            if (len > 0) System.arraycopy(payload, 0, out, headerLen, len)
            return out
        }
    }
}

private class SocketLanWsConnection(
    private val socket: Socket,
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
    private val clockUs: () -> Long,
    private val closeExecutor: ScheduledExecutorService,
    private val onClosedInternal: (SocketLanWsConnection) -> Unit,
) : LanWsConnection {
    override val id: String = UUID.randomUUID().toString()
    override val remoteAddress: String = socket.inetAddress?.hostAddress.orEmpty()

    private val closedFlag = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val queueLock = Object()
    private data class Outbound(val opcode: Int, val bytes: ByteArray, val deadlineUs: Long = Long.MAX_VALUE)
    private val controls = ArrayDeque<Outbound>()
    private val audio = ArrayDeque<Outbound>()
    private var gap = false
    @Volatile private var listener: LanWsConnection.Listener? = null

    override val isClosed: Boolean
        get() = closedFlag.get()

    override fun setListener(listener: LanWsConnection.Listener) {
        this.listener = listener
    }

    fun startWriter(executor: ExecutorService) {
        executor.execute {
            try {
                while (!finished.get()) {
                    val item = nextOutbound() ?: break
                    output.write(LanLinkWsServer.encodeServerFrame(item.opcode, item.bytes))
                    output.flush()
                    if (item.opcode == 0x8) break
                }
            } catch (_: Exception) {
                // 对端断开或写超时，由 finally 收口。
            } finally {
                finish()
            }
        }
    }

    override fun sendText(text: String) = sendControl(0x1, text.toByteArray(Charsets.UTF_8))

    private fun sendControl(opcode: Int, payload: ByteArray): Boolean = synchronized(queueLock) {
        if (closedFlag.get()) return false
        if (controls.size >= 64) {
            close(1013, "Queue overflow")
            return false
        }
        controls.addLast(Outbound(opcode, payload))
        queueLock.notify()
        true
    }

    override fun enqueueAudioFrame(frame: ByteArray, maxQueueFrames: Int, deadlineUs: Long): Int =
        synchronized(queueLock) {
            if (closedFlag.get()) return 0
            var dropped = 0
            while (audio.size >= maxQueueFrames) {
                audio.removeFirst()
                dropped++
                gap = true
            }
            audio.addLast(Outbound(0x2, frame, deadlineUs))
            queueLock.notify()
            dropped
        }

    override fun clearAudio() {
        synchronized(queueLock) {
            audio.clear()
            gap = false
        }
    }

    private fun nextOutbound(): Outbound? {
        synchronized(queueLock) {
            while (!finished.get()) {
                if (controls.isNotEmpty()) return controls.removeFirst()
                if (audio.isEmpty()) {
                    queueLock.wait()
                    continue
                }
                val item = audio.removeFirst()
                if (item.deadlineUs <= clockUs()) {
                    gap = true
                    continue
                }
                if (!gap) return item
                // 同一底层帧会被多台设备共用。只在本连接实际送出缺口后的第一帧时克隆并置位。
                gap = false
                val bytes = item.bytes.copyOf()
                bytes[5] = (bytes[5].toInt() or LanLinkProtocol.FLAG_DISCONTINUITY).toByte()
                return item.copy(bytes = bytes)
            }
        }
        return null
    }

    override fun close(code: Int, reason: String) {
        if (!closedFlag.compareAndSet(false, true)) return
        val reasonBytes = reason.toByteArray(Charsets.UTF_8)
        val payload = ByteArray(2 + reasonBytes.size)
        payload[0] = (code ushr 8).toByte()
        payload[1] = code.toByte()
        reasonBytes.copyInto(payload, 2)
        synchronized(queueLock) {
            audio.clear()
            controls.addLast(Outbound(0x8, payload))
            queueLock.notify()
        }
        // 给已排队的拒绝、踢出、关闭消息一次送达机会，慢连接最多保留 300ms。
        runCatching { closeExecutor.schedule({ finish() }, 300L, TimeUnit.MILLISECONDS) }.onFailure { finish() }
    }

    private fun finish() {
        if (!finished.compareAndSet(false, true)) return
        closedFlag.set(true)
        runCatching { socket.close() }
        synchronized(queueLock) { queueLock.notifyAll() }
        onClosedInternal(this)
        runCatching { listener?.onClose(this) }
    }

    fun readLoop() {
        try {
            var fragOpcode = -1
            val fragStream = ByteArrayOutputStream()
            while (!closedFlag.get()) {
                val b0 = input.read()
                if (b0 == -1) break
                val b1 = input.read()
                if (b1 == -1) break
                val fin = (b0 and 0x80) != 0
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    val hi = readByteOrEof()
                    val lo = readByteOrEof()
                    len = ((hi shl 8) or lo).toLong()
                } else if (len == 127L) {
                    len = 0L
                    repeat(8) { len = (len shl 8) or readByteOrEof().toLong() }
                }
                if (!masked || len !in 0L..65_536L || fragStream.size() + len > 65_536L) {
                    close(1009, "Message too big")
                    break
                }
                val mask = if (masked) ByteArray(4) { readByteOrEof().toByte() } else null
                val payload = ByteArray(len.toInt())
                readFully(payload)
                if (mask != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                    }
                }

                when (opcode) {
                    0x8 -> {
                        close(1000)
                        break
                    }
                    0x9 -> sendControl(0xA, payload)
                    0xA -> Unit
                    0x0 -> {
                        if (fragOpcode != -1) {
                            fragStream.write(payload)
                            if (fin) {
                                dispatchMessage(fragOpcode, fragStream.toByteArray())
                                fragStream.reset()
                                fragOpcode = -1
                            }
                        }
                    }
                    else -> {
                        if (fin) {
                            dispatchMessage(opcode, payload)
                        } else {
                            fragOpcode = opcode
                            fragStream.reset()
                            fragStream.write(payload)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // 正常断开或 IO 异常统一收口
        } finally {
            close(1000)
        }
    }

    private fun dispatchMessage(opcode: Int, payload: ByteArray) {
        when (opcode) {
            0x1 -> listener?.onText(this, String(payload, Charsets.UTF_8))
            0x2 -> listener?.onBinary(this, payload)
        }
    }

    private fun readByteOrEof(): Int {
        val b = input.read()
        if (b == -1) throw EOFException()
        return b
    }

    private fun readFully(buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n == -1) throw EOFException()
            off += n
        }
    }
}
