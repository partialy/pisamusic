package cn.partialy.pm.ui.settings

import android.content.Context
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.R
import cn.partialy.pm.activity.*
import cn.partialy.pm.download.storage.DownloadStorageRollout
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime

object SettingsSearchIndex {
    const val EXTRA_ITEM = "settings_target_item"
    internal const val EXTRA_ITEM_BLINK = "settings_target_item_blink"
    const val EXTRA_VIEW = "settings_target_view"
    data class Entry(val title: String, val path: String, val homeRow: Int? = null,
        val destination: Class<*>? = null, val itemId: String? = null, val targetView: Int? = null, val keywords: String = "", val dspPage: String? = null, val sheetTarget: Int? = null)

    fun search(context: Context, query: String): List<Entry> =
        if (query.isBlank()) emptyList() else match(SettingsRegistry.searchableEntries(context), query)

    internal fun match(items: List<Entry>, query: String): List<Entry> {
        if (query.isBlank()) return emptyList()
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return items.filter { entry -> terms.all { (entry.title + " " + entry.path + " " + entry.keywords).contains(it, ignoreCase = true) } }
            .sortedByDescending { it.title.contains(query.trim(), ignoreCase = true) }
    }
}
