package cn.partialy.pm.action

import cn.partialy.pm.network.config.ConfigManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray

/** Retrieve policy only through the authenticated native system client; never from page JS. */
suspend fun readTrustedActionOrigins(config: ConfigManager): Set<String> =
    withTimeoutOrNull(2500) {
        try {
            val data = config.getDynamicConfigInfo("trusted_action_origins")
            require(data.id == "trusted_action_origins" && data.type == "string_array")
            val array = JSONArray(data.content)
            require(array.length() <= 32)
            TrustedActionOrigins.normalizeList((0 until array.length()).map { array.get(it) as String })
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { emptySet() }
    }.orEmpty()
