package cn.partialy.pm.bluetoothlyric

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RouteStatus(val label: String) {
    DISCONNECTED("未连接"), CONNECTED_NOT_ROUTED("未使用蓝牙媒体输出"),
    ROUTE_CONFIRMED("蓝牙媒体输出"), ROUTE_UNCERTAIN("无法确认媒体输出"), PERMISSION_REQUIRED("需要附近设备权限")
}
data class BluetoothLyricDevice(val address: String, val name: String, val car: Boolean)
data class BluetoothRouteState(
    val status: RouteStatus = RouteStatus.DISCONNECTED,
    val device: BluetoothLyricDevice? = null,
    // null 表示尚无法查询连接集合，不等同于没有连接。
    val connectedAddresses: Set<String>? = null,
)

@Singleton
class BluetoothRouteMonitor @Inject constructor(@ApplicationContext private val context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private var a2dp: BluetoothA2dp? = null
    private var started = false
    private var requested = false
    private var generation = 0L
    private val _state = MutableStateFlow(BluetoothRouteState())
    val state = _state.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }
    private fun profileListener(expectedGeneration: Long) = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            handler.post {
                if (!started || expectedGeneration != generation) {
                    runCatching { adapter?.closeProfileProxy(profile, proxy) }
                    return@post
                }
                a2dp = proxy as? BluetoothA2dp
                requested = false
                refresh()
            }
        }
        override fun onServiceDisconnected(profile: Int) {
            handler.post {
                if (!started || expectedGeneration != generation) return@post
                val previous = a2dp
                a2dp = null
                requested = false
                generation++
                previous?.let { runCatching { adapter?.closeProfileProxy(profile, it) } }
                refresh()
            }
        }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }
    fun hasPermission(): Boolean = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun pairedDevices(): List<BluetoothLyricDevice> {
        if (!hasPermission()) return emptyList()
        return runCatching { adapter?.bondedDevices.orEmpty().map(::describe).sortedBy { it.name } }.getOrDefault(emptyList())
    }
    private fun describe(device: BluetoothDevice) = BluetoothLyricDevice(
        device.address, device.name ?: "蓝牙设备",
        device.bluetoothClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
    )

    fun start() {
        if (started) { refresh(); return }
        started = true
        generation++
        runCatching { manager.registerAudioDeviceCallback(callback, handler) }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
        }
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED) }
        refresh()
    }

    fun stop() {
        if (!started) return
        started = false
        generation++
        runCatching { manager.unregisterAudioDeviceCallback(callback) }
        runCatching { context.unregisterReceiver(receiver) }
        a2dp?.let { runCatching { adapter?.closeProfileProxy(BluetoothProfile.A2DP, it) } }
        a2dp = null
        requested = false
        _state.value = BluetoothRouteState()
    }

    fun refresh() {
        if (!started) return
        if (!hasPermission()) {
            _state.value = BluetoothRouteState(RouteStatus.PERMISSION_REQUIRED)
            return
        }
        _state.value = runCatching { resolve() }.getOrElse { BluetoothRouteState(RouteStatus.ROUTE_UNCERTAIN) }
    }

    private fun resolve(): BluetoothRouteState {
        val bt = adapter ?: return BluetoothRouteState()
        if (!bt.isEnabled) return BluetoothRouteState()
        val profile = a2dp
        if (profile == null) {
            if (!requested) {
                generation++
                requested = bt.getProfileProxy(context, profileListener(generation), BluetoothProfile.A2DP)
            }
            return BluetoothRouteState(RouteStatus.ROUTE_UNCERTAIN)
        }
        val connected = profile.connectedDevices
        if (connected.isEmpty()) return BluetoothRouteState()
        val addresses = connected.map { it.address }.toSet()
        if (Build.VERSION.SDK_INT >= 33) {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val routed = runCatching { manager.getAudioDevicesForAttributes(attributes) }.getOrNull()
            if (!routed.isNullOrEmpty()) {
                val bluetooth = routed.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
                if (bluetooth.isEmpty()) return BluetoothRouteState(RouteStatus.CONNECTED_NOT_ROUTED, connected.singleOrNull()?.let(::describe), addresses)
                if (routed.size != 1) return BluetoothRouteState(RouteStatus.ROUTE_UNCERTAIN, connected.singleOrNull()?.let(::describe), addresses)
                val match = connected.filter { d -> bluetooth.any { it.address.equals(d.address, true) } }
                if (match.size == 1) return BluetoothRouteState(RouteStatus.ROUTE_CONFIRMED, describe(match.single()), addresses)
                if (connected.size == 1 && bluetooth.single().address.isBlank())
                    return BluetoothRouteState(RouteStatus.ROUTE_CONFIRMED, describe(connected.single()), addresses)
            }
        }
        // 旧系统不把“已连接”视为实际媒体路由；只有唯一正在 A2DP 播放的设备才允许激活。
        val playing = connected.filter { profile.isA2dpPlaying(it) }
        return if (playing.size == 1) BluetoothRouteState(RouteStatus.ROUTE_CONFIRMED, describe(playing.single()), addresses)
        else BluetoothRouteState(RouteStatus.ROUTE_UNCERTAIN, connected.singleOrNull()?.let(::describe), addresses)
    }
}
