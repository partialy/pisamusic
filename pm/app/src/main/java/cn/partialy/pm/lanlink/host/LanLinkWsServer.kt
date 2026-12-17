package cn.partialy.pm.lanlink.host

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
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean

private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

interface LanWsConnection {
    val id: String
    val remoteAddress: String
    val isClosed: Boolean
    fun sendText(text: String): Boolean
    fun enqueueAudioFrame(frame: ByteArray, maxQueueFrames: Int): Int
    fun consumeDiscontinuityFlag(): Boolean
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
 * - 为每个子设备连接维护独立发送线程与有界 15 帧音频队列，彻底隔离弱网背压；
 * - 支持 `/lan-link/v1/cover/{id}` 本地封面代理 HTTP GET。
 */
class LanLinkWsServer(
    private val wsPath: String,
    private val httpHandler: ((method: String, rawTarget: String) -> LanHttpResponse)? = null,
    private val onConnection: (LanWsConnection) -> Unit,
) {
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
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
        acceptExecutor?.execute { acceptLoop(ss) }
        return ss.localPort
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        connections.forEach { it.close(1001, "Server closing") }
        connections.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptExecutor?.shutdownNow()
        acceptExecutor = null
        clientExecutor?.shutdownNow()
        clientExecutor = null
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            val socket = try {
                ss.accept()
            } catch (_: Exception) {
                break
            }
            clientExecutor?.execute { handleSocket(socket) }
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
                socket.soTimeout = 0

                val conn = SocketLanWsConnection(socket, input, output) { closedConn ->
                    connections.remove(closedConn)
                }
                connections.add(conn)
                onConnection(conn)
                conn.startLoops(clientExecutor)
            } else {
                val resp = httpHandler?.invoke(method, rawTarget)
                    ?: LanHttpResponse(404, body = "Not Found".toByteArray())
                writeHttp(output, resp)
                socket.close()
            }
        } catch (_: Exception) {
            runCatching { socket.close() }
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
    private val onClosedInternal: (SocketLanWsConnection) -> Unit,
) : LanWsConnection {
    override val id: String = UUID.randomUUID().toString()
    override val remoteAddress: String = socket.inetAddress?.hostAddress.orEmpty()

    private val closedFlag = AtomicBoolean(false)
    private val writeLock = Any()
    private val audioQueue = LinkedBlockingDeque<ByteArray>()
    private val discontinuityFlag = AtomicBoolean(false)
    @Volatile private var writerThread: Thread? = null
    @Volatile private var listener: LanWsConnection.Listener? = null

    override val isClosed: Boolean
        get() = closedFlag.get()

    override fun setListener(listener: LanWsConnection.Listener) {
        this.listener = listener
    }

    fun startLoops(executor: ExecutorService?) {
        executor?.execute {
            writerThread = Thread.currentThread()
            try {
                audioWriterLoop()
            } finally {
                writerThread = null
            }
        }
        readLoop()
    }

    override fun sendText(text: String): Boolean {
        if (closedFlag.get()) return false
        return writeFrame(0x1, text.toByteArray(Charsets.UTF_8))
    }

    override fun enqueueAudioFrame(frame: ByteArray, maxQueueFrames: Int): Int {
        if (closedFlag.get()) return 0
        var dropped = 0
        while (audioQueue.size >= maxQueueFrames) {
            if (audioQueue.pollFirst() != null) {
                dropped++
                discontinuityFlag.set(true)
            } else {
                break
            }
        }
        audioQueue.offerLast(frame)
        return dropped
    }

    override fun consumeDiscontinuityFlag(): Boolean = discontinuityFlag.getAndSet(false)

    override fun close(code: Int, reason: String) {
        if (!closedFlag.compareAndSet(false, true)) return
        val reasonBytes = reason.toByteArray(Charsets.UTF_8)
        val payload = ByteArray(2 + reasonBytes.size)
        payload[0] = ((code ushr 8) and 0xFF).toByte()
        payload[1] = (code and 0xFF).toByte()
        if (reasonBytes.isNotEmpty()) System.arraycopy(reasonBytes, 0, payload, 2, reasonBytes.size)
        runCatching { writeFrame(0x8, payload) }
        audioQueue.clear()
        writerThread?.interrupt()
        runCatching { socket.close() }
        onClosedInternal(this)
        runCatching { listener?.onClose(this) }
    }

    private fun writeFrame(opcode: Int, payload: ByteArray): Boolean {
        val frame = LanLinkWsServer.encodeServerFrame(opcode, payload)
        return try {
            synchronized(writeLock) {
                output.write(frame)
                output.flush()
            }
            true
        } catch (_: Exception) {
            close(1006, "Write failed")
            false
        }
    }

    private fun audioWriterLoop() {
        while (!closedFlag.get()) {
            val frame = try {
                audioQueue.takeFirst()
            } catch (_: InterruptedException) {
                break
            }
            if (closedFlag.get()) break
            if (!writeFrame(0x2, frame)) break
        }
    }

    private fun readLoop() {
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
                if (len > 4L * 1024L * 1024L) {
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
                    0x9 -> writeFrame(0xA, payload)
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
