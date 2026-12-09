package cn.partialy.pm.statusbarlyric

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import cn.partialy.pm.ui.player.lyricstyle.*
import cn.partialy.pm.utils.localdata.AppConfigStore
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture

internal object StatusBarLyricEffectConfigRepository {
    const val KEY = "status_bar_lyric.effect_config"
    const val NAMESPACE = "status_bar_lyric"
    val DEFAULT = LyricEffectConfig(fps = 30, bounce = BounceEffectConfig(jumpHeightDp = 4),
        ocean = OceanEffectConfig(jumpHeightDp = 4))
    fun normalize(config: LyricEffectConfig): LyricEffectConfig = config.copy(
        fps = config.fps.takeIf { it in LyricRenderFps.ALLOWED_VALUES } ?: 30
    ).normalized().let {
        it.copy(style = it.styleId.takeIf { id -> id in LyricEffectStyleId.STATUS_BAR_STYLES }?.id
            ?: LyricEffectStyleId.DEFAULT.id,
            bounce = it.bounce.copy(jumpHeightDp = 4),
            ocean = it.ocean.copy(jumpHeightDp = 4),
            ink = it.ink.copy(liftOffsetDp = it.ink.liftOffsetDp.coerceIn(0f, 4f)))
    }

    private val lock = Any()
    private val persistenceLock = Any()
    private val listeners = CopyOnWriteArraySet<(LyricEffectConfig) -> Unit>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val worker by lazy { Executors.newSingleThreadScheduledExecutor() }
    private var store: LyricEffectConfigStore? = null
    private var snapshot: LyricEffectConfig? = null
    private var pending: ScheduledFuture<*>? = null
    private var version = 0L
    private var dirty = false

    private fun storeLocked(context: Context): LyricEffectConfigStore =
        store ?: LyricEffectConfigStore(AppConfigStore.shared(context.applicationContext), KEY,
            NAMESPACE, DEFAULT, ::normalize).also { store = it }

    fun read(context: Context): LyricEffectConfig = synchronized(lock) {
        snapshot ?: storeLocked(context).read().also { snapshot = it }
    }

    fun update(context: Context, defer: Boolean = false,
        transform: (LyricEffectConfig) -> LyricEffectConfig): LyricEffectConfig {
        val next: LyricEffectConfig
        synchronized(lock) {
            val current = read(context)
            next = normalize(transform(current))
            if (next == current) return current
            snapshot = next
            dirty = true
            scheduleLocked(context.applicationContext, if (defer) 150 else 0)
        }
        notifyChanged(next)
        return next
    }

    private fun scheduleLocked(context: Context, delayMs: Long) {
        pending?.cancel(false)
        val ticket = ++version
        pending = worker.schedule({
            synchronized(persistenceLock) {
                val payload = synchronized(lock) {
                    if (ticket == version && dirty) snapshot?.let { storeLocked(context) to it } else null
                } ?: return@synchronized
                try {
                    payload.first.write(payload.second)
                    synchronized(lock) { if (ticket == version) dirty = false }
                } catch (error: Exception) {
                    Log.e("StatusBarLyricConfig", "状态栏歌词配置保存失败", error)
                }
            }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    fun flush(context: Context) = synchronized(lock) {
        if (dirty) scheduleLocked(context.applicationContext, 0)
    }

    fun resetAll(context: Context): LyricEffectConfig = update(context) { DEFAULT }.also { flush(context) }
    fun resetStyle(context: Context, style: LyricEffectStyleId): LyricEffectConfig =
        update(context) { it.resetStyle(style) }

    fun addListener(listener: (LyricEffectConfig) -> Unit) { listeners.add(listener) }
    fun removeListener(listener: (LyricEffectConfig) -> Unit) { listeners.remove(listener) }

    fun invalidateCache(context: Context) {
        val value = synchronized(persistenceLock) {
            synchronized(lock) {
                ++version
                pending?.cancel(false)
                dirty = false
                snapshot = null
                AppConfigStore.shared(context).clearCache()
                store?.invalidateCache()
                read(context)
            }
        }
        notifyChanged(value)
    }

    private fun notifyChanged(value: LyricEffectConfig) {
        if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it(value) }
        else main.post {
            if (synchronized(lock) { snapshot == value }) listeners.forEach { it(value) }
        }
    }
}
