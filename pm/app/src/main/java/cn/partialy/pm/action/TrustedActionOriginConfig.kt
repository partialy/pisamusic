package cn.partialy.pm.action

import android.os.SystemClock
import cn.partialy.pm.network.config.ConfigManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray

private object TrustedActionOriginsCache {
    private const val SUCCESS_TTL_MS = 60_000L
    private const val FAILURE_COOLDOWN_MS = 5_000L

    private val mutex = Mutex()
    private var cachedOrigins: Set<String> = emptySet()
    private var lastSuccessAtMs = 0L
    private var lastFailureAtMs = 0L

    suspend fun get(config: ConfigManager): Set<String> = mutex.withLock {
        val now = SystemClock.elapsedRealtime()
        if (lastSuccessAtMs != 0L && now - lastSuccessAtMs < SUCCESS_TTL_MS) {
            return@withLock cachedOrigins
        }
        if (lastFailureAtMs != 0L && now - lastFailureAtMs < FAILURE_COOLDOWN_MS) {
            return@withLock cachedOrigins
        }
        val fetched = withTimeoutOrNull(2500) {
            try {
                val data = config.getDynamicConfigInfo("trusted_action_origins")
                require(data.id == "trusted_action_origins" && data.type == "string_array")
                val array = JSONArray(data.content)
                require(array.length() <= 32)
                TrustedActionOrigins.normalizeList((0 until array.length()).map { array.get(it) as String })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        if (fetched != null) {
            cachedOrigins = fetched
            lastSuccessAtMs = SystemClock.elapsedRealtime()
            lastFailureAtMs = 0L
            fetched
        } else {
            lastFailureAtMs = SystemClock.elapsedRealtime()
            cachedOrigins
        }
    }
}

/** Retrieve policy only through the authenticated native system client; never from page JS. */
suspend fun readTrustedActionOrigins(config: ConfigManager): Set<String> =
    TrustedActionOriginsCache.get(config)
