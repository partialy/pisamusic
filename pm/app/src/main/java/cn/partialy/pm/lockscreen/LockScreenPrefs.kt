package cn.partialy.pm.lockscreen

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LockScreenPrefs @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _config = MutableStateFlow(readStored())
    val config: StateFlow<LockScreenConfig> = _config.asStateFlow()

    fun current(): LockScreenConfig = _config.value

    fun update(transform: (LockScreenConfig) -> LockScreenConfig): LockScreenConfig {
        val next = transform(_config.value)
        if (next == _config.value) return next
        _config.value = next
        persist(next)
        return next
    }

    fun reset(): LockScreenConfig {
        val keepEnabled = _config.value.enabled
        val next = LockScreenConfig(enabled = keepEnabled)
        _config.value = next
        persist(next)
        return next
    }

    private fun readStored(): LockScreenConfig {
        val raw = prefs.getString(KEY_CONFIG_JSON, null)?.takeIf { it.isNotBlank() }
            ?: return LockScreenConfig()
        return runCatching { json.decodeFromString<LockScreenConfig>(raw) }
            .getOrDefault(LockScreenConfig())
    }

    private fun persist(config: LockScreenConfig) {
        val encoded = runCatching { json.encodeToString(config) }.getOrNull() ?: return
        prefs.edit().putString(KEY_CONFIG_JSON, encoded).apply()
    }

    private companion object {
        const val PREFS_NAME = "pm_lock_screen_lyric_prefs"
        const val KEY_CONFIG_JSON = "config_v1"
    }
}
