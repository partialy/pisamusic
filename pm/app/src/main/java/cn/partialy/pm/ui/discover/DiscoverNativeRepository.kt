package cn.partialy.pm.ui.discover

import android.content.Context
import cn.partialy.pm.model.DiscoverNativeDefaults
import cn.partialy.pm.model.DiscoverNativeLayoutDto
import cn.partialy.pm.model.DiscoverServiceEntryDto
import cn.partialy.pm.model.SidebarMenuItemDto
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.ui.drawer.SidebarBadgeRuleResolver
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DiscoverNativeRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SystemApiService,
    private val requestCache: RequestCacheManager,
) {
    private val gson = Gson()
    private val prefs by lazy {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun readCachedLayout(): DiscoverNativeLayoutDto {
        val unified = runCatching {
            requestCache.peek<DiscoverNativeLayoutDto>(
                operation = PublicCacheOperation.DISCOVER_LAYOUT,
                namespace = CACHE_NAMESPACE,
                params = CACHE_PARAMS,
                source = CACHE_SOURCE,
            )?.normalized()
        }.getOrNull()
        if (unified != null) return unified

        val raw = prefs.getString(KEY_LAYOUT_JSON, null) ?: return DiscoverNativeDefaults.createDefaultLayout()
        return runCatching {
            gson.fromJson(raw, DiscoverNativeLayoutDto::class.java)?.normalized()
        }.getOrNull() ?: DiscoverNativeDefaults.createDefaultLayout()
    }

    suspend fun refreshLayout(): Result<DiscoverNativeLayoutDto> = withContext(Dispatchers.IO) {
        runCatching {
            requestCache.load<DiscoverNativeLayoutDto>(
                operation = PublicCacheOperation.DISCOVER_LAYOUT,
                namespace = CACHE_NAMESPACE,
                params = CACHE_PARAMS,
                valid = { it.modules.isNotEmpty() || it.serviceEntries.isNotEmpty() },
                source = CACHE_SOURCE,
            ) {
                val response = api.getDiscover()
                val remote = response.data.nativeLayout?.normalized()
                if (remote != null) {
                    prefs.edit().putString(KEY_LAYOUT_JSON, gson.toJson(remote)).apply()
                    remote
                } else {
                    readCachedLayout()
                }
            }
        }
    }

    fun isServiceBadgeVisible(entry: DiscoverServiceEntryDto, nowMs: Long = System.currentTimeMillis()): Boolean {
        val rule = entry.badgeRule
        if (!SidebarBadgeRuleResolver.isVisible(rule, nowMs)) return false
        if (rule.mode == SidebarBadgeRuleResolver.MODE_ALWAYS) return true
        val dto = SidebarMenuItemDto(
            id = entry.id,
            badgeRule = rule,
            badgeVersion = entry.badgeVersion,
        )
        val dismissKey = SidebarBadgeRuleResolver.dismissKey(dto, nowMs) ?: return false
        val dismissed = prefs.getStringSet(KEY_DISMISSED_BADGES, emptySet()) ?: emptySet()
        return dismissKey !in dismissed
    }

    fun markServiceBadgeClicked(entry: DiscoverServiceEntryDto, nowMs: Long = System.currentTimeMillis()) {
        val rule = entry.badgeRule
        if (rule.mode != SidebarBadgeRuleResolver.MODE_SCHEDULED) return
        val dto = SidebarMenuItemDto(
            id = entry.id,
            badgeRule = rule,
            badgeVersion = entry.badgeVersion,
        )
        val dismissKey = SidebarBadgeRuleResolver.dismissKey(dto, nowMs) ?: return
        val current = prefs.getStringSet(KEY_DISMISSED_BADGES, emptySet()).orEmpty()
        val prefix = "${entry.id}:"
        val next = current.filterNot { it.startsWith(prefix) }.toMutableSet().apply { add(dismissKey) }
        prefs.edit().putStringSet(KEY_DISMISSED_BADGES, next).apply()
    }

    companion object {
        private const val PREFS_NAME = "pm_discover_native_cache"
        private const val KEY_LAYOUT_JSON = "native_layout_json"
        private const val KEY_DISMISSED_BADGES = "dismissed_service_badges"
        private const val CACHE_NAMESPACE = "system|discover"
        private const val CACHE_SOURCE = "system"
        private val CACHE_PARAMS = listOf("native_layout_v1")
    }
}
