package cn.partialy.pm.lanlink.discovery

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import cn.partialy.pm.lanlink.protocol.LanLinkNowPlayingBrief
import cn.partialy.pm.lanlink.protocol.LanLinkProtocol
import cn.partialy.pm.lanlink.protocol.UdpClientProbe
import cn.partialy.pm.lanlink.protocol.UdpHostAnnounce
import cn.partialy.pm.lanlink.protocol.UdpHostBye
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

data class DiscoveredLanHost(
    val hostId: String,
    val deviceName: String,
    val platform: String,
    val appVersion: String,
    val ip: String,
    val wsPort: Int,
    val pinRequired: Boolean,
    val clientCount: Int,
    val maxClients: Int,
    val nowPlaying: LanLinkNowPlayingBrief?,
    val lastSeenAtMs: Long,
)

data class HostAnnounceInfo(
    val hostId: String,
    val deviceName: String,
    val platform: String = "android",
    val appVersion: String = "",
    val wsPort: Int = LanLinkProtocol.DEFAULT_WS_PORT,
    val pinRequired: Boolean = true,
    val clientCount: Int = 0,
    val maxClients: Int = 8,
    val nowPlaying: LanLinkNowPlayingBrief? = null,
)

/**
 * Android 局域网 UDP 发现服务（端口 41234）：
 * - 按需持有/释放 WifiManager.MulticastLock；
 * - HOST 模式周期广播 host_announce 并对 client_probe 立即单播回复；
 * - CLIENT 扫描模式快发 0/300/1000ms + 3000ms 稳态探测，超时 5000ms 自动移除离线主设备。
 */
class LanDiscoveryManager(
    context: Context? = null,
    private val udpPort: Int = LanLinkProtocol.UDP_DISCOVERY_PORT,
    private val bindPort: Int = udpPort,
    private val hostOfflineTtlMs: Long = 5_000L,
    private val clockUsProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtimeNanos() / 1000L }.getOrElse { System.nanoTime() / 1000L }
    },
    private val overrideTargets: List<String>? = null,
) {
    private val appContext = context?.applicationContext
    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _discoveredHosts = MutableStateFlow<List<DiscoveredLanHost>>(emptyList())
    val discoveredHosts: StateFlow<List<DiscoveredLanHost>> = _discoveredHosts.asStateFlow()

    private val hostMap = ConcurrentHashMap<String, DiscoveredLanHost>()
    private val recentProbers = ConcurrentHashMap<String, ProberEndpoint>()

    private var multicastLock: WifiManager.MulticastLock? = null
    private var socket: DatagramSocket? = null
    private var receiveJob: Job? = null
    private var announceJob: Job? = null
    private var scanJob: Job? = null
    private var pruneJob: Job? = null

    @Volatile private var hostProvider: (() -> HostAnnounceInfo?)? = null
    @Volatile private var scanning: Boolean = false

    private data class ProberEndpoint(val address: InetAddress, val port: Int, val seenAtMs: Long)

    @Synchronized
    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        val wifi = appContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        multicastLock = wifi.createMulticastLock("pm_lan_link_discovery").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    @Synchronized
    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }

    @Synchronized
    private fun ensureSocket(allowEphemeralFallback: Boolean): DatagramSocket {
        socket?.takeIf { !it.isClosed }?.let { return it }
        acquireMulticastLock()
        val created = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(bindPort))
            }
        } catch (err: Exception) {
            if (allowEphemeralFallback && bindPort != 0) {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(0))
                }
            } else {
                throw err
            }
        }
        socket = created
        receiveJob?.cancel()
        receiveJob = scope.launch { receiveLoop(created) }
        return created
    }

    fun startHostAnnounce(provider: () -> HostAnnounceInfo?) {
        hostProvider = provider
        ensureSocket(allowEphemeralFallback = false)
        announceJob?.cancel()
        announceJob = scope.launch {
            while (isActive && hostProvider != null) {
                sendHostAnnounce(replyAddress = null, replyPort = udpPort)
                val jitter = Random.nextLong(-150L, 151L)
                delay((1500L + jitter).coerceAtLeast(250L))
            }
        }
    }

    fun stopHostAnnounce(hostId: String? = null) {
        announceJob?.cancel()
        announceJob = null
        val id = hostId ?: hostProvider?.invoke()?.hostId
        hostProvider = null
        if (!id.isNullOrBlank()) {
            scope.launch {
                val byeJson = gson.toJson(UdpHostBye(hostId = id))
                repeat(2) { idx ->
                    if (idx > 0) delay(100L)
                    sendRawBroadcast(byeJson)
                    val now = System.currentTimeMillis()
                    recentProbers.entries.removeIf { now - it.value.seenAtMs > 15_000L }
                    for (p in recentProbers.values) {
                        sendRawUnicast(byeJson, p.address, p.port)
                    }
                }
                recentProbers.clear()
                closeIfIdle()
            }
        } else {
            closeIfIdle()
        }
    }

    fun startScanning(clientId: String) {
        scanning = true
        hostMap.clear()
        publishHosts()
        ensureSocket(allowEphemeralFallback = true)
        scanJob?.cancel()
        pruneJob?.cancel()
        val probeJson = gson.toJson(UdpClientProbe(clientId = clientId, platform = "android"))
        scanJob = scope.launch {
            sendRawBroadcast(probeJson)
            delay(300L)
            if (isActive && scanning) sendRawBroadcast(probeJson)
            delay(700L)
            if (isActive && scanning) sendRawBroadcast(probeJson)
            while (isActive && scanning) {
                delay(3000L)
                if (scanning) sendRawBroadcast(probeJson)
            }
        }
        pruneJob = scope.launch {
            while (isActive && scanning) {
                delay(1000L)
                val now = System.currentTimeMillis()
                var changed = false
                val it = hostMap.entries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    if (now - entry.value.lastSeenAtMs > hostOfflineTtlMs) {
                        it.remove()
                        changed = true
                    }
                }
                if (changed) publishHosts()
            }
        }
    }

    fun stopScanning() {
        scanning = false
        scanJob?.cancel()
        scanJob = null
        pruneJob?.cancel()
        pruneJob = null
        closeIfIdle()
    }

    fun dispose() {
        scanning = false
        scanJob?.cancel()
        pruneJob?.cancel()
        announceJob?.cancel()
        hostProvider = null
        closeSocketNow()
        scope.cancel()
    }

    private fun sendHostAnnounce(replyAddress: InetAddress?, replyPort: Int) {
        val info = hostProvider?.invoke() ?: return
        val packet = UdpHostAnnounce(
            hostId = info.hostId,
            deviceName = info.deviceName,
            platform = info.platform,
            appVersion = info.appVersion,
            wsPort = info.wsPort,
            pinRequired = info.pinRequired,
            clientCount = info.clientCount,
            maxClients = info.maxClients,
            nowPlaying = info.nowPlaying,
            sentAtUs = clockUsProvider(),
        )
        val json = gson.toJson(packet)
        if (replyAddress != null) {
            sendRawUnicast(json, replyAddress, replyPort)
        } else {
            sendRawBroadcast(json)
        }
    }

    private fun sendRawBroadcast(json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size > 1024) return
        val sock = socket?.takeIf { !it.isClosed } ?: return
        val targets = overrideTargets ?: resolveBroadcastTargets()
        for (target in targets) {
            runCatching {
                val addr = InetAddress.getByName(target)
                sock.send(DatagramPacket(bytes, bytes.size, addr, udpPort))
            }
        }
    }

    private fun sendRawUnicast(json: String, address: InetAddress, port: Int) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size > 1024) return
        val sock = socket?.takeIf { !it.isClosed } ?: return
        runCatching {
            sock.send(DatagramPacket(bytes, bytes.size, address, port))
        }
    }

    private fun receiveLoop(sock: DatagramSocket) {
        val buf = ByteArray(1536)
        while (!sock.isClosed) {
            val pkt = DatagramPacket(buf, buf.size)
            try {
                sock.receive(pkt)
            } catch (_: Exception) {
                break
            }
            if (pkt.length <= 0 || pkt.length > 1024) continue
            val text = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
            handlePacket(text, pkt.address, pkt.port)
        }
    }

    private fun handlePacket(text: String, remoteAddr: InetAddress, remotePort: Int) {
        val obj = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return
        val magic = obj.get("magic")?.asString
        val version = obj.get("v")?.asInt
        if (magic != LanLinkProtocol.UDP_MAGIC || version != LanLinkProtocol.VERSION) return

        when (obj.get("type")?.asString) {
            "client_probe" -> {
                if (hostProvider != null) {
                    val key = "${remoteAddr.hostAddress}:$remotePort"
                    recentProbers[key] = ProberEndpoint(remoteAddr, remotePort, System.currentTimeMillis())
                    sendHostAnnounce(remoteAddr, remotePort)
                }
            }
            "host_bye" -> {
                if (!scanning) return
                val id = obj.get("hostId")?.asString ?: return
                if (hostMap.remove(id) != null) publishHosts()
            }
            "host_announce" -> {
                if (!scanning) return
                val id = obj.get("hostId")?.asString ?: return
                val selfId = hostProvider?.invoke()?.hostId
                if (selfId != null && selfId == id) return
                val announce = runCatching { gson.fromJson(obj, UdpHostAnnounce::class.java) }.getOrNull() ?: return
                val ip = remoteAddr.hostAddress ?: return
                hostMap[id] = DiscoveredLanHost(
                    hostId = id,
                    deviceName = announce.deviceName.ifBlank { "Pisa Music" },
                    platform = announce.platform.ifBlank { "android" },
                    appVersion = announce.appVersion,
                    ip = ip,
                    wsPort = announce.wsPort,
                    pinRequired = announce.pinRequired,
                    clientCount = announce.clientCount,
                    maxClients = announce.maxClients,
                    nowPlaying = announce.nowPlaying,
                    lastSeenAtMs = System.currentTimeMillis(),
                )
                publishHosts()
            }
        }
    }

    private fun publishHosts() {
        _discoveredHosts.value = hostMap.values.sortedByDescending { it.lastSeenAtMs }
    }

    @Synchronized
    private fun closeIfIdle() {
        if (hostProvider != null || scanning) return
        closeSocketNow()
    }

    @Synchronized
    private fun closeSocketNow() {
        receiveJob?.cancel()
        receiveJob = null
        runCatching { socket?.close() }
        socket = null
        releaseMulticastLock()
    }

    companion object {
        fun resolvePrimaryLanIpv4(): String? = resolveLanInterfaces().firstOrNull()?.first

        fun resolveBroadcastTargets(): List<String> {
            val out = LinkedHashSet<String>()
            out.add("255.255.255.255")
            resolveLanInterfaces().forEach { (_, bcast) -> if (bcast != null) out.add(bcast) }
            return out.toList()
        }

        private fun resolveLanInterfaces(): List<Pair<String, String?>> {
            val list = mutableListOf<Pair<String, String?>>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (ifaces.hasMoreElements()) {
                    val ni = ifaces.nextElement()
                    if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                    val name = ni.name.lowercase()
                    if (name.contains("tun") || name.contains("tap") || name.contains("rmnet") || name.contains("dummy")) continue
                    for (ia in ni.interfaceAddresses) {
                        val addr = ia.address
                        if (addr is Inet4Address && !addr.isLoopbackAddress && isPrivateLan(addr)) {
                            val ip = addr.hostAddress ?: continue
                            val bcast = ia.broadcast?.hostAddress
                            list.add(ip to bcast)
                        }
                    }
                }
            }
            return list.sortedByDescending { if (it.first.startsWith("192.168.")) 2 else 1 }
        }

        private fun isPrivateLan(addr: Inet4Address): Boolean {
            val b = addr.address
            val a = b[0].toInt() and 0xFF
            val second = b[1].toInt() and 0xFF
            if (a == 198 && (second == 18 || second == 19)) return false
            if (a == 100 && second in 64..127) return false
            return a == 10 || (a == 172 && second in 16..31) || (a == 192 && second == 168)
        }
    }
}
