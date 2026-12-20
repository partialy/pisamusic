package cn.partialy.pm.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Surface
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 液态玻璃重力传感器光源控制器。
 * - 默认光源对应左上 30° 迎光与右下 210° 内壁反射。
 * - 单例引用计数共享监听；省电模式或系统关闭动画时不注册传感器并保持默认光源。
 */
internal object PmGlassLightController : SensorEventListener {

    const val DEFAULT_X = 0.866f
    const val DEFAULT_Y = 0.5f

    private const val SMOOTHING = 0.14f
    private const val NOTIFY_EPSILON = 0.005f

    fun interface Listener {
        fun onLightDirectionChanged(x: Float, y: Float)
    }

    private class Registration(
        val appContext: Context,
        val displayRotationProvider: () -> Int,
    )

    @Volatile
    var lightDirX: Float = DEFAULT_X
        private set

    @Volatile
    var lightDirY: Float = DEFAULT_Y
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashMap<Listener, Registration>()
    private var sensorManager: SensorManager? = null
    private var registered = false
    private var lastNotifiedX = DEFAULT_X
    private var lastNotifiedY = DEFAULT_Y

    fun register(
        context: Context,
        listener: Listener,
        displayRotationProvider: () -> Int = { Surface.ROTATION_0 },
    ) {
        val appContext = context.applicationContext
        val powerSave = (appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isPowerSaveMode == true
        val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
        if (powerSave || !animatorsEnabled) {
            unregister(listener)
            resetToDefault(listener)
            return
        }

        synchronized(listeners) {
            listeners[listener] = Registration(appContext, displayRotationProvider)
            if (!registered) {
                val sm = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                    ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                if (sm != null && sensor != null) {
                    sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
                    sensorManager = sm
                    registered = true
                }
            }
        }
        listener.onLightDirectionChanged(lightDirX, lightDirY)
    }

    fun unregister(listener: Listener) {
        synchronized(listeners) {
            listeners.remove(listener)
            if (listeners.isEmpty() && registered) {
                sensorManager?.unregisterListener(this)
                sensorManager = null
                registered = false
            }
        }
    }

    private fun resetToDefault(listener: Listener) {
        lightDirX = DEFAULT_X
        lightDirY = DEFAULT_Y
        lastNotifiedX = DEFAULT_X
        lastNotifiedY = DEFAULT_Y
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener.onLightDirectionChanged(DEFAULT_X, DEFAULT_Y)
        } else {
            mainHandler.post { listener.onLightDirectionChanged(DEFAULT_X, DEFAULT_Y) }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val gx = event.values[0]
        val gy = event.values[1]

        val rotation = synchronized(listeners) {
            listeners.values.firstOrNull()?.displayRotationProvider?.invoke() ?: Surface.ROTATION_0
        }

        val ux: Float
        val uy: Float
        when (rotation) {
            Surface.ROTATION_90 -> {
                ux = -gy
                uy = gx
            }
            Surface.ROTATION_180 -> {
                ux = -gx
                uy = -gy
            }
            Surface.ROTATION_270 -> {
                ux = gy
                uy = -gx
            }
            else -> {
                ux = gx
                uy = gy
            }
        }

        val planar = hypot(ux, uy)
        val tilt = (planar / SensorManager.GRAVITY_EARTH).coerceIn(0f, 1f)

        var tx = DEFAULT_X
        var ty = DEFAULT_Y
        if (planar > 0.5f) {
            val inv = 1f / planar
            val sx = -ux * inv
            val sy = uy * inv
            tx = sx * tilt + DEFAULT_X * (1f - tilt)
            ty = sy * tilt + DEFAULT_Y * (1f - tilt)
        }
        val targetLen = sqrt(tx * tx + ty * ty)
        if (targetLen > 1e-4f) {
            tx /= targetLen
            ty /= targetLen
        }

        var nx = lightDirX + (tx - lightDirX) * SMOOTHING
        var ny = lightDirY + (ty - lightDirY) * SMOOTHING
        val normLen = sqrt(nx * nx + ny * ny)
        if (normLen > 1e-4f) {
            nx /= normLen
            ny /= normLen
        } else {
            nx = DEFAULT_X
            ny = DEFAULT_Y
        }

        lightDirX = nx
        lightDirY = ny

        if (abs(nx - lastNotifiedX) >= NOTIFY_EPSILON || abs(ny - lastNotifiedY) >= NOTIFY_EPSILON) {
            lastNotifiedX = nx
            lastNotifiedY = ny
            mainHandler.post {
                val snapshot = synchronized(listeners) { listeners.keys.toList() }
                for (item in snapshot) {
                    item.onLightDirectionChanged(nx, ny)
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
