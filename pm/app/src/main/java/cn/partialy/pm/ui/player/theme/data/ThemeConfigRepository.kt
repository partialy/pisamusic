package cn.partialy.pm.ui.player.theme.data

import android.content.Context
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeOverride
import cn.partialy.pm.ui.player.theme.model.ThemeParamValue
import cn.partialy.pm.ui.player.theme.model.ThemePerformanceConfig
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.localdata.AppConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * 播放器主题配置核心存储（可纯 JVM 单测）：
 * - 落库 AppConfigStore（namespace="player.theme", key="player.theme.profile"）
 * - 首次读取默认冬日初雪，幂等保留旧 isDynamicLyricBackgroundEnabled 对应的经典背景（不删旧 key）
 * - 通过内存 StateFlow 提供热更新，避免 onDraw / 生命周期热路径触碰 SQLite
 */
class ThemeConfigStore(
    private val configStore: AppConfigStore,
    private val legacyDynamicBackgroundProvider: () -> Boolean,
    val registry: PlayerThemeRegistry,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString().replace("-", "").take(12) },
) {
    private val lock = Any()

    @Volatile
    private var initialized = false
    private val _profileFlow = MutableStateFlow(PlayerThemeProfile.DEFAULT)
    val profileFlow: StateFlow<PlayerThemeProfile> = _profileFlow.asStateFlow()

    fun read(): PlayerThemeProfile {
        if (initialized) return _profileFlow.value
        synchronized(lock) {
            if (initialized) return _profileFlow.value
            val migratedRecord = configStore.migrateOnce(
                key = CONFIG_KEY,
                namespace = NAMESPACE,
                schemaVersion = SCHEMA_VERSION,
            ) {
                val legacyDynamicEnabled = runCatching { legacyDynamicBackgroundProvider() }.getOrDefault(true)
                PlayerThemeProfile.fromLegacyDynamicBackground(legacyDynamicEnabled).toJson()
            }
            val parsed = PlayerThemeProfile.fromJson(migratedRecord?.valueJson)
            _profileFlow.value = parsed
            initialized = true
            return parsed
        }
    }

    fun write(profile: PlayerThemeProfile): PlayerThemeProfile {
        val normalized = profile.normalized()
        synchronized(lock) {
            configStore.write(
                key = CONFIG_KEY,
                valueJson = normalized.toJson(),
                namespace = NAMESPACE,
                schemaVersion = SCHEMA_VERSION,
            )
            _profileFlow.value = normalized
            initialized = true
            return normalized
        }
    }

    fun update(transform: (PlayerThemeProfile) -> PlayerThemeProfile): PlayerThemeProfile {
        synchronized(lock) {
            val current = read()
            val next = transform(current).normalized()
            configStore.write(
                key = CONFIG_KEY,
                valueJson = next.toJson(),
                namespace = NAMESPACE,
                schemaVersion = SCHEMA_VERSION,
            )
            _profileFlow.value = next
            initialized = true
            return next
        }
    }

    fun resolvePlan(userCoverLinkageEnabled: Boolean = true): ResolvedThemePlan =
        ThemeResolver.resolve(
            profile = read(),
            registry = registry,
            userCoverLinkageEnabled = userCoverLinkageEnabled,
        )

    fun isCoverLinkageAllowed(userCoverLinkageEnabled: Boolean): Boolean =
        resolvePlan(userCoverLinkageEnabled).isCoverLinkageAllowed

    /**
     * 切换经典/焕新模式，切回经典时完整保留 refreshed 选中主题与 customThemes[]。
     */
    fun setMode(mode: PlayerThemeMode): PlayerThemeProfile =
        update { it.copy(mode = mode.id) }

    fun setClassicBackground(style: ClassicBackgroundStyle): PlayerThemeProfile =
        update {
            it.copy(
                mode = PlayerThemeMode.CLASSIC.id,
                classic = it.classic.copy(background = style.id),
            )
        }

    fun selectRefreshedTheme(themeId: String): PlayerThemeProfile =
        update {
            it.copy(
                mode = PlayerThemeMode.REFRESHED.id,
                refreshed = it.refreshed.copy(selectedThemeId = themeId),
            )
        }

    fun updateThemeOverride(
        themeId: String,
        presetId: String? = null,
        parameters: Map<String, ThemeParamValue>? = null,
    ): PlayerThemeProfile = update { current ->
        if (themeId.isBlank()) return@update current
        val existing = current.refreshed.themeOverrides[themeId] ?: ThemeOverride()
        val updated = existing.copy(
            presetId = presetId ?: existing.presetId,
            parameters = parameters ?: existing.parameters,
        ).normalized()
        current.copy(
            refreshed = current.refreshed.copy(
                themeOverrides = current.refreshed.themeOverrides + (themeId to updated),
            ),
        )
    }

    fun updatePerformance(performance: ThemePerformanceConfig): PlayerThemeProfile =
        update { it.copy(performance = performance.normalized()) }

    fun createCustomTheme(
        name: String,
        config: PlayerThemeConfigSpec,
        selectImmediately: Boolean = true,
        performance: ThemePerformanceConfig? = null,
    ): CustomThemeEntry {
        lateinit var created: CustomThemeEntry
        update { current ->
            val now = clockMs()
            val newId = generateUniqueCustomId(current)
            val resolvedName = name.trim().ifEmpty { "自定义搭配 ${current.customThemes.size + 1}" }
            created = CustomThemeEntry(
                id = newId,
                name = resolvedName,
                createdAt = now,
                updatedAt = now,
                config = config.normalized(),
            ).normalized()
            val nextList = current.customThemes + created
            if (selectImmediately) {
                current.copy(
                    mode = PlayerThemeMode.REFRESHED.id,
                    refreshed = current.refreshed.copy(selectedThemeId = created.id),
                    customThemes = nextList,
                    performance = performance?.normalized() ?: current.performance,
                )
            } else {
                current.copy(customThemes = nextList, performance = performance?.normalized() ?: current.performance)
            }
        }
        return created
    }

    fun updateCustomTheme(
        id: String,
        name: String? = null,
        config: PlayerThemeConfigSpec? = null,
        selectImmediately: Boolean = false,
        performance: ThemePerformanceConfig? = null,
    ): CustomThemeEntry? {
        var updatedEntry: CustomThemeEntry? = null
        update { current ->
            val index = current.customThemes.indexOfFirst { it.id == id }
            if (index < 0) return@update current
            val existing = current.customThemes[index]
            val next = existing.copy(
                name = name?.trim()?.takeIf { it.isNotEmpty() } ?: existing.name,
                updatedAt = clockMs().coerceAtLeast(existing.createdAt),
                config = (config ?: existing.config).normalized(),
            ).normalized()
            updatedEntry = next
            val nextList = current.customThemes.toMutableList().apply { set(index, next) }
            if (selectImmediately) {
                current.copy(
                    mode = PlayerThemeMode.REFRESHED.id,
                    refreshed = current.refreshed.copy(selectedThemeId = next.id),
                    customThemes = nextList,
                    performance = performance?.normalized() ?: current.performance,
                )
            } else {
                current.copy(customThemes = nextList, performance = performance?.normalized() ?: current.performance)
            }
        }
        return updatedEntry
    }

    fun renameCustomTheme(id: String, newName: String): CustomThemeEntry? =
        updateCustomTheme(id = id, name = newName, config = null, selectImmediately = false)

    fun duplicateCustomTheme(id: String): CustomThemeEntry? {
        val source = read().customThemes.firstOrNull { it.id == id } ?: return null
        val copyName = "${source.name} 副本".take(CustomThemeEntry.MAX_NAME_LENGTH)
        return createCustomTheme(
            name = copyName,
            config = source.config,
            selectImmediately = false,
        )
    }

    /**
     * 删除指定自定义搭配；若正在使用该搭配，自动安全回退到默认内置主题。
     */
    fun deleteCustomTheme(id: String): Boolean {
        var deleted = false
        update { current ->
            val nextList = current.customThemes.filterNot { it.id == id }
            if (nextList.size == current.customThemes.size) return@update current
            deleted = true
            val nextSelected = if (current.refreshed.selectedThemeId == id) {
                registry.defaultRefreshedThemeId()
            } else {
                current.refreshed.selectedThemeId
            }
            current.copy(
                refreshed = current.refreshed.copy(selectedThemeId = nextSelected),
                customThemes = nextList,
            )
        }
        return deleted
    }

    fun invalidateCache() {
        synchronized(lock) {
            initialized = false
        }
    }

    private fun generateUniqueCustomId(profile: PlayerThemeProfile): String {
        val existingIds = profile.customThemes.mapTo(hashSetOf()) { it.id }
        repeat(8) {
            val candidate = "${ThemeIds.CUSTOM_PREFIX}${idGenerator()}"
            if (candidate !in existingIds) return candidate
        }
        return "${ThemeIds.CUSTOM_PREFIX}${clockMs()}_${existingIds.size + 1}"
    }

    companion object {
        const val NAMESPACE = "player.theme"
        const val CONFIG_KEY = "player.theme.profile"
        const val SCHEMA_VERSION = ThemeIds.PROFILE_SCHEMA_VERSION
    }
}

/**
 * Android 进程级播放器主题配置单例门面。
 */
object ThemeConfigRepository {
    @Volatile
    private var sharedStore: ThemeConfigStore? = null

    @Volatile
    private var remoteThemesProvider: () -> List<PlayerThemeDefinition> = { emptyList() }

    /**
     * 供后续阶段 F 主题包仓库挂载已安装在线主题来源（避免 data -> pkg 循环依赖）。
     */
    fun registerRemoteThemesProvider(provider: () -> List<PlayerThemeDefinition>) {
        remoteThemesProvider = provider
    }

    internal fun store(context: Context): ThemeConfigStore =
        sharedStore ?: synchronized(this) {
            sharedStore ?: createStore(context.applicationContext).also { sharedStore = it }
        }

    private fun createStore(appContext: Context): ThemeConfigStore {
        val registry = PlayerThemeRegistry(
            builtinCatalog = BuiltinThemeCatalog.fromContext(appContext),
            installedRemoteProvider = { remoteThemesProvider() },
        )
        return ThemeConfigStore(
            configStore = AppConfigStore.shared(appContext),
            legacyDynamicBackgroundProvider = {
                SettingsPrefs.getLegacyDynamicLyricBackgroundForThemeMigration(appContext)
            },
            registry = registry,
        )
    }

    fun profileFlow(context: Context): StateFlow<PlayerThemeProfile> {
        val s = store(context)
        s.read()
        return s.profileFlow
    }

    fun read(context: Context): PlayerThemeProfile = store(context).read()

    fun registry(context: Context): PlayerThemeRegistry = store(context).registry

    fun resolvePlan(context: Context): ResolvedThemePlan =
        store(context).resolvePlan(SettingsPrefs.isPlayerCoverLinkageEnabled(context))

    /**
     * 硬门控入口：仅当非类 Apple Music 样式、用户开启封面联动且当前生效封面舞台为默认 classic-disc 时返回 true。
     */
    fun isCoverLinkageAllowed(context: Context): Boolean =
        !SettingsPrefs.isAppleMusicPlayerEnabled(context) &&
            store(context).isCoverLinkageAllowed(SettingsPrefs.isPlayerCoverLinkageEnabled(context))

    fun setMode(context: Context, mode: PlayerThemeMode): PlayerThemeProfile =
        store(context).setMode(mode)

    fun setClassicBackground(context: Context, style: ClassicBackgroundStyle): PlayerThemeProfile =
        store(context).setClassicBackground(style)

    fun selectRefreshedTheme(context: Context, themeId: String): PlayerThemeProfile =
        store(context).selectRefreshedTheme(themeId)

    fun updateThemeOverride(
        context: Context,
        themeId: String,
        presetId: String? = null,
        parameters: Map<String, ThemeParamValue>? = null,
    ): PlayerThemeProfile = store(context).updateThemeOverride(themeId, presetId, parameters)

    fun updatePerformance(context: Context, performance: ThemePerformanceConfig): PlayerThemeProfile =
        store(context).updatePerformance(performance)

    fun createCustomTheme(
        context: Context,
        name: String,
        config: PlayerThemeConfigSpec,
        selectImmediately: Boolean = true,
        performance: ThemePerformanceConfig? = null,
    ): CustomThemeEntry = store(context).createCustomTheme(name, config, selectImmediately, performance)

    fun updateCustomTheme(
        context: Context,
        id: String,
        name: String? = null,
        config: PlayerThemeConfigSpec? = null,
        selectImmediately: Boolean = false,
        performance: ThemePerformanceConfig? = null,
    ): CustomThemeEntry? = store(context).updateCustomTheme(id, name, config, selectImmediately, performance)

    fun renameCustomTheme(context: Context, id: String, newName: String): CustomThemeEntry? =
        store(context).renameCustomTheme(id, newName)

    fun duplicateCustomTheme(context: Context, id: String): CustomThemeEntry? =
        store(context).duplicateCustomTheme(id)

    fun deleteCustomTheme(context: Context, id: String): Boolean =
        store(context).deleteCustomTheme(id)

    fun invalidateCache() {
        sharedStore?.invalidateCache()
    }
}
