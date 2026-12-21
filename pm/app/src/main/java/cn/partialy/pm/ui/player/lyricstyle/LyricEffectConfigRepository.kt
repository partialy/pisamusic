package cn.partialy.pm.ui.player.lyricstyle

import android.content.Context
import cn.partialy.pm.ui.player.LyricSettingsScope
import cn.partialy.pm.utils.localdata.AppConfigStore

/**
 * 主歌词特效与帧率配置仓库：底层落库 SQLite app_config，热路径走内存快照缓存。
 */
class LyricEffectConfigStore(
    private val configStore: AppConfigStore,
    private val key: String = CONFIG_KEY,
    private val namespace: String = NAMESPACE,
    private val defaultConfig: LyricEffectConfig = LyricEffectConfig.DEFAULT,
    private val normalizer: (LyricEffectConfig) -> LyricEffectConfig = { it.normalized() },
) {
    @Volatile
    private var cached: LyricEffectConfig? = null
    private val lock = Any()

    fun read(): LyricEffectConfig {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val record = configStore.read(key)
            val parsed = normalizer(LyricEffectConfig.fromJson(record?.valueJson, defaultConfig))
            cached = parsed
            return parsed
        }
    }

    fun write(config: LyricEffectConfig): LyricEffectConfig {
        val normalized = normalizer(config)
        synchronized(lock) {
            configStore.write(
                key = key,
                valueJson = normalized.toJson(),
                namespace = namespace,
                schemaVersion = SCHEMA_VERSION,
            )
            cached = normalized
        }
        return normalized
    }

    fun update(transform: (LyricEffectConfig) -> LyricEffectConfig): LyricEffectConfig {
        synchronized(lock) {
            val current = read()
            val next = normalizer(transform(current))
            if (current == next) return current
            configStore.write(
                key = key,
                valueJson = next.toJson(),
                namespace = namespace,
                schemaVersion = SCHEMA_VERSION,
            )
            cached = next
            return next
        }
    }

    fun resetStyle(styleId: LyricEffectStyleId): LyricEffectConfig =
        update { it.resetStyle(styleId) }

    fun invalidateCache() {
        cached = null
    }

    companion object {
        const val CONFIG_KEY = "lyric.effect_config"
        const val APPLE_MUSIC_CONFIG_KEY = "lyric.effect_config.apple_music"
        const val NAMESPACE = "lyric"
        const val SCHEMA_VERSION = 1
    }
}

object LyricEffectConfigRepository {
    @Volatile
    private var sharedStore: LyricEffectConfigStore? = null

    @Volatile
    private var appleMusicStore: LyricEffectConfigStore? = null

    private fun store(
        context: Context,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ): LyricEffectConfigStore = when (scope) {
        LyricSettingsScope.CLASSIC -> sharedStore ?: synchronized(this) {
            sharedStore ?: LyricEffectConfigStore(AppConfigStore.shared(context.applicationContext))
                .also { sharedStore = it }
        }
        LyricSettingsScope.APPLE_MUSIC -> appleMusicStore ?: synchronized(this) {
            appleMusicStore ?: LyricEffectConfigStore(
                configStore = AppConfigStore.shared(context.applicationContext),
                key = LyricEffectConfigStore.APPLE_MUSIC_CONFIG_KEY,
            ).also { appleMusicStore = it }
        }
    }

    internal fun sharedStore(
        context: Context,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ): LyricEffectConfigStore = store(context, scope)

    fun read(
        context: Context,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ): LyricEffectConfig = store(context, scope).read()

    fun write(
        context: Context,
        config: LyricEffectConfig,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ): LyricEffectConfig = store(context, scope).write(config)

    fun update(
        context: Context,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
        transform: (LyricEffectConfig) -> LyricEffectConfig,
    ): LyricEffectConfig = store(context, scope).update(transform)

    fun resetStyle(
        context: Context,
        styleId: LyricEffectStyleId,
        scope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ): LyricEffectConfig = store(context, scope).resetStyle(styleId)

    fun invalidateCache() {
        sharedStore?.invalidateCache()
        appleMusicStore?.invalidateCache()
    }
}
