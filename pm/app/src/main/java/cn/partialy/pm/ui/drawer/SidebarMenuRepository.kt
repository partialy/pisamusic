package cn.partialy.pm.ui.drawer

import cn.partialy.pm.action.PmActionProtocol

import android.content.Context
import cn.partialy.pm.model.SidebarBuiltinItemDto
import cn.partialy.pm.model.SIDEBAR_GRID_COLUMNS
import cn.partialy.pm.model.SidebarGridSectionDto
import cn.partialy.pm.model.SidebarListSectionDto
import cn.partialy.pm.model.SidebarMenuConfigDto
import cn.partialy.pm.model.SidebarMenuItemDto
import cn.partialy.pm.utils.localdata.AppConfigStore
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

private const val BADGE_CLOCK_INTERVAL_MS = 60_000L

interface SidebarMenuCache {
    fun readConfigJson(): String?
    fun writeConfigJson(json: String)
    fun readDismissedBadgeKeys(): Set<String>
    fun writeDismissedBadgeKeys(keys: Set<String>)
}

class NoOpSidebarMenuCache : SidebarMenuCache {
    override fun readConfigJson(): String? = null
    override fun writeConfigJson(json: String) = Unit
    override fun readDismissedBadgeKeys(): Set<String> = emptySet()
    override fun writeDismissedBadgeKeys(keys: Set<String>) = Unit
}

private class AppConfigSidebarMenuCache(context: Context) : SidebarMenuCache {
    private val store = AppConfigStore.shared(context.applicationContext)

    override fun readConfigJson(): String? = store.read(KEY_MENU_CONFIG)?.valueJson

    override fun writeConfigJson(json: String) {
        store.write(
            key = KEY_MENU_CONFIG,
            valueJson = json,
            namespace = NAMESPACE,
            schemaVersion = 2,
        )
    }

    override fun readDismissedBadgeKeys(): Set<String> {
        val raw = store.read(KEY_DISMISSED_BADGES)?.valueJson ?: return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            buildSet {
                for (i in 0 until array.length()) {
                    val value = array.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(emptySet())
    }

    override fun writeDismissedBadgeKeys(keys: Set<String>) {
        val array = JSONArray()
        keys.sorted().forEach { array.put(it) }
        store.write(
            key = KEY_DISMISSED_BADGES,
            valueJson = array.toString(),
            namespace = NAMESPACE,
            schemaVersion = 2,
        )
    }

    private companion object {
        const val NAMESPACE = "sidebar_menu"
        const val KEY_MENU_CONFIG = "sidebar.menu_config"
        const val KEY_DISMISSED_BADGES = "sidebar.dismissed_badges"
    }
}

object SidebarBuiltinKeys {
    const val IMPORT_PLAYLISTS = "import_playlists"
    const val FIREFLY = "firefly"
    const val KL_AUTO = "kl_auto"
    const val CONTACT_AUTHOR = "contact_author"
    const val LINK_IMPORT = "link_import"
    const val SLEEP_TIMER = "sleep_timer"
    const val THEME = "theme"

    val ORDERED = listOf(IMPORT_PLAYLISTS, FIREFLY, KL_AUTO, CONTACT_AUTHOR, LINK_IMPORT, SLEEP_TIMER, THEME)

    fun defaultItems(): List<SidebarBuiltinItemDto> = ORDERED.map(::defaultItem)

    fun defaultEnabled(key: String): Boolean = key != KL_AUTO && key != CONTACT_AUTHOR

    fun defaultItem(key: String): SidebarBuiltinItemDto = SidebarBuiltinItemDto(
        key = key,
        enabled = defaultEnabled(key),
        name = "",
        iconType = "default",
        iconValue = "",
    )
}

data class SidebarMenuUiState(
    val isLocalMode: Boolean = false,
    val builtinItems: List<SidebarBuiltinItemDto> = SidebarBuiltinKeys.defaultItems(),
    val listSections: List<SidebarListSectionDto> = emptyList(),
    val gridSection: SidebarGridSectionDto = SidebarGridSectionDto(),
    val dismissedBadgeKeys: Set<String> = emptySet(),
    val imShowEntryBubble: Boolean = false,
    val imUnreadCount: Int = 0,
    val notificationUnreadCount: Int = 0,
    val nowMillis: Long = System.currentTimeMillis(),
    val updatedAt: Long = 0L,
) {
    val hasListSections: Boolean
        get() = !isLocalMode && listSections.any { it.enabled && it.items.isNotEmpty() }

    val hasGridItems: Boolean
        get() = !isLocalMode && gridSection.enabled && gridSection.items.isNotEmpty()

    /** 侧栏横栏与宫格按规则计算的可见红点（不含 IM 与站内通知未读数字）。 */
    val hasRuleRedDot: Boolean
        get() {
            if (isLocalMode) return false
            val visibleItems = buildList {
                if (hasListSections) {
                    listSections.forEach { sec ->
                        if (sec.enabled) addAll(sec.items)
                    }
                }
                if (hasGridItems) addAll(gridSection.items)
            }
            return visibleItems.any { item -> shouldShowRedDot(item) }
        }

    /** 站内通知 + 联系作者（入口气泡有效时）合并未读消息数，驱动三条杠与底部导航栏数字角标。 */
    val messageBadgeCount: Int
        get() {
            if (isLocalMode) return 0
            val imCount = if (imShowEntryBubble) imUnreadCount.coerceAtLeast(0) else 0
            return imCount + notificationUnreadCount.coerceAtLeast(0)
        }

    /** 三条杠汇总提示（保留兼容）：存在未读数字消息或规则红点时为 true。 */
    val hasUnreadOnceRedDot: Boolean
        get() = !isLocalMode && (messageBadgeCount > 0 || imShowEntryBubble || hasRuleRedDot)

    fun findBuiltin(key: String): SidebarBuiltinItemDto {
        return builtinItems.firstOrNull { it.key == key }
            ?: SidebarBuiltinKeys.defaultItem(key)
    }

    /** 红点显隐唯一入口：规则命中窗口且本周期未点击才显示，否则兼容旧 badgeType。 */
    fun shouldShowRedDot(item: SidebarMenuItemDto): Boolean {
        if (isLocalMode) return false
        if (SidebarBadgeRuleResolver.isRuleMode(item.badgeRule)) {
            if (!SidebarBadgeRuleResolver.isVisible(item.badgeRule, nowMillis)) return false
            val dismissKey = SidebarBadgeRuleResolver.dismissKey(item, nowMillis)
            // scheduled：点击后本周期隐藏，跨周期键失效自动重现；always：恒显示、不受点击影响
            return dismissKey == null || dismissKey !in dismissedBadgeKeys
        }
        return when (item.badgeType) {
            BADGE_DOT_ALWAYS -> true
            BADGE_DOT_ONCE -> badgeKey(item) !in dismissedBadgeKeys
            else -> false
        }
    }

    companion object {
        const val BADGE_NONE = "none"
        const val BADGE_TEXT = "text"
        const val BADGE_DOT_ONCE = "dot_once"
        const val BADGE_DOT_ALWAYS = "dot_always"

        fun badgeKey(item: SidebarMenuItemDto): String = "${item.id}:${item.badgeVersion}"
    }
}

@Singleton
class SidebarMenuRepository(
    private val cache: SidebarMenuCache,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(AppConfigSidebarMenuCache(context))

    private val gson = Gson()
    private val lock = Any()
    private var cachedConfig: SidebarMenuConfigDto = loadCachedConfig()
    private var dismissedKeys: Set<String> = cache.readDismissedBadgeKeys()
    private var localMode: Boolean = false
    private var imShowEntryBubble: Boolean = false
    private var imUnreadCount: Int = 0
    private var notificationUnreadCount: Int = 0

    private val _state = MutableStateFlow(buildUiState())
    val state: StateFlow<SidebarMenuUiState> = _state.asStateFlow()

    private val badgeClockScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        // 进程内定时重算：红点按小时/天/周/月窗口显隐，不请求网络、不落盘
        badgeClockScope.launch {
            while (isActive) {
                delay(BADGE_CLOCK_INTERVAL_MS)
                recomputeForNow()
            }
        }
    }

    /** 按当前时间重算全部红点规则并重发状态（回前台、定时 tick 后调用）。 */
    fun recomputeForNow() {
        synchronized(lock) {
            _state.value = buildUiState()
        }
    }

    fun setLocalMode(enabled: Boolean) {
        synchronized(lock) {
            if (localMode == enabled) return
            localMode = enabled
            _state.value = buildUiState()
        }
    }

    fun setImShowEntryBubble(visible: Boolean) {
        setImEntryUnread(visible, if (visible) imUnreadCount else 0)
    }

    fun setImEntryUnread(showBubble: Boolean, unreadCount: Int) {
        val safeCount = if (showBubble) unreadCount.coerceAtLeast(0) else 0
        synchronized(lock) {
            if (imShowEntryBubble == showBubble && imUnreadCount == safeCount) return
            imShowEntryBubble = showBubble
            imUnreadCount = safeCount
            _state.value = buildUiState()
        }
    }

    fun setNotificationUnreadCount(count: Int) {
        val safeCount = count.coerceAtLeast(0)
        synchronized(lock) {
            if (notificationUnreadCount == safeCount) return
            notificationUnreadCount = safeCount
            _state.value = buildUiState()
        }
    }

    fun updateFromServer(config: SidebarMenuConfigDto?) {
        if (config == null) return
        val normalized = normalizeConfig(config)
        synchronized(lock) {
            cachedConfig = normalized
            runCatching { cache.writeConfigJson(gson.toJson(normalized)) }
            _state.value = buildUiState()
        }
    }

    fun markItemClicked(item: SidebarMenuItemDto) {
        // 先刷新状态时间，保证判定与写入使用同一时刻（0 点 / 整点边界）
        recomputeForNow()
        val nowMs = _state.value.nowMillis
        val ruleKey = SidebarBadgeRuleResolver.dismissKey(item, nowMs)
        if (ruleKey != null) {
            synchronized(lock) {
                val prefix = "${item.id}:${item.badgeVersion}:"
                // 同一 item 只保留当前周期消除键，跨周期旧键自动清理
                val updated = dismissedKeys.filterNot { it.startsWith(prefix) }.toSet() + ruleKey
                dismissedKeys = updated
                runCatching { cache.writeDismissedBadgeKeys(updated) }
                _state.value = buildUiState()
            }
            return
        }
        if (item.badgeRule.mode == SidebarBadgeRuleResolver.MODE_ALWAYS) return
        if (item.badgeType != SidebarMenuUiState.BADGE_DOT_ONCE) return
        val key = SidebarMenuUiState.badgeKey(item)
        synchronized(lock) {
            if (key in dismissedKeys) return
            val updated = dismissedKeys + key
            dismissedKeys = updated
            runCatching { cache.writeDismissedBadgeKeys(updated) }
            _state.value = buildUiState()
        }
    }

    private fun loadCachedConfig(): SidebarMenuConfigDto {
        val json = cache.readConfigJson()?.takeIf { it.isNotBlank() } ?: return SidebarMenuConfigDto()
        return runCatching {
            val parsed = gson.fromJson(json, SidebarMenuConfigDto::class.java) ?: return@runCatching SidebarMenuConfigDto()
            normalizeConfig(parsed)
        }.getOrDefault(SidebarMenuConfigDto())
    }

    private fun isValidItem(item: SidebarMenuItemDto): Boolean {
        if (item.id.isBlank() || item.name.isBlank()) return false
        val uri = item.action?.select("android") ?: return false
        return runCatching { PmActionProtocol.supports(PmActionProtocol.parse(uri), "android") }.getOrDefault(false)
    }

    private fun normalizeConfig(raw: SidebarMenuConfigDto): SidebarMenuConfigDto {
        if (raw.schemaVersion != 3) return SidebarMenuConfigDto()
        val rawBuiltinByKey = raw.builtinItems.associateBy { it.key }
        val builtinItems = SidebarBuiltinKeys.ORDERED.map { key ->
            val found = rawBuiltinByKey[key]
            if (found == null) {
                SidebarBuiltinKeys.defaultItem(key)
            } else {
                found.copy(
                    name = found.name.trim(),
                    iconType = found.iconType.ifBlank { "default" },
                    iconValue = found.iconValue.trim(),
                )
            }
        }

        val sourceSections = if (raw.listSections.isNotEmpty()) {
            raw.listSections
        } else if (raw.listSection.enabled && raw.listSection.items.isNotEmpty()) {
            listOf(raw.listSection.copy(id = raw.listSection.id.ifBlank { "default" }))
        } else {
            emptyList()
        }

        val listSections = sourceSections
            .sortedBy { it.sortOrder }
            .mapNotNull { sec ->
                if (!sec.enabled) return@mapNotNull null
                val validItems = sec.items.filter(::isValidItem).sortedBy { it.sortOrder }
                if (validItems.isEmpty()) return@mapNotNull null
                sec.copy(
                    enabled = true,
                    title = sec.title.trim(),
                    items = validItems,
                )
            }

        val gridItems = raw.gridSection.items
            .filter(::isValidItem)
            .sortedBy { it.sortOrder }

        return SidebarMenuConfigDto(
            schemaVersion = 3,
            builtinItems = builtinItems,
            listSections = listSections,
            gridSection = raw.gridSection.copy(
                enabled = raw.gridSection.enabled && gridItems.isNotEmpty(),
                position = if (raw.gridSection.position == "bottom") "bottom" else "top",
                columns = SIDEBAR_GRID_COLUMNS,
                items = gridItems,
            ),
            updatedAt = raw.updatedAt,
        )
    }

    private fun buildUiState(): SidebarMenuUiState {
        if (localMode) {
            return SidebarMenuUiState(
                isLocalMode = true,
                builtinItems = SidebarBuiltinKeys.defaultItems(),
                listSections = emptyList(),
                gridSection = SidebarGridSectionDto(),
                dismissedBadgeKeys = dismissedKeys,
                nowMillis = System.currentTimeMillis(),
                updatedAt = cachedConfig.updatedAt,
            )
        }
        val effectiveBuiltins = if (cachedConfig.builtinItems.isNotEmpty()) {
            cachedConfig.builtinItems
        } else {
            SidebarBuiltinKeys.defaultItems()
        }
        val effectiveGrid = if (!cachedConfig.gridSection.enabled) {
            SidebarGridSectionDto()
        } else {
            cachedConfig.gridSection
        }
        return SidebarMenuUiState(
            isLocalMode = false,
            builtinItems = effectiveBuiltins,
            listSections = cachedConfig.listSections,
            gridSection = effectiveGrid,
            dismissedBadgeKeys = dismissedKeys,
            imShowEntryBubble = imShowEntryBubble,
            imUnreadCount = imUnreadCount,
            notificationUnreadCount = notificationUnreadCount,
            nowMillis = System.currentTimeMillis(),
            updatedAt = cachedConfig.updatedAt,
        )
    }
}
