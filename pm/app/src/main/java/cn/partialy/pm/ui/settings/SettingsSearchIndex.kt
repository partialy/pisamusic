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
    const val EXTRA_VIEW = "settings_target_view"
    data class Entry(val title: String, val path: String, val homeRow: Int? = null,
        val destination: Class<*>? = null, val itemId: String? = null, val targetView: Int? = null, val keywords: String = "")

    fun search(context: Context, query: String): List<Entry> {
        val items = mutableListOf<Entry>()
        fun home(row: Int, title: Int) { items += Entry(context.getString(title), context.getString(R.string.settings), homeRow = row) }
        fun item(page: Class<*>, category: Int, id: String, title: Int, source: String = "", summary: Int = 0, aliases: String = "") {
            val name = context.getString(title) + if (source.isNotEmpty()) " · $source" else ""
            items += Entry(name, context.getString(category), destination = page, itemId = id,
                keywords = aliases + (if (source == "KG") " 酷狗" else if (source == "WY") " 网易云" else "") +
                    (if (summary != 0) " " + context.getString(summary) else ""))
        }
        home(R.id.playbackSettings, R.string.settings_playback_title)
        home(R.id.lyricSettings, R.string.settings_lyrics_title)
        home(R.id.downloadSettings, R.string.settings_download_title)
        home(R.id.themeMode, R.string.settings_appearance_theme)
        home(R.id.appearanceSettings, R.string.settings_appearance_title)
        home(R.id.dataManagement, R.string.settings_data_management)
        items += Entry("实验室", context.getString(R.string.settings), homeRow = R.id.moreSettings)
        items += Entry("NFC 音乐贴纸", "实验室", destination = cn.partialy.pm.nfc.ui.NfcCenterActivity::class.java, keywords = "碰一碰 写入标签")
        if (BuildConfig.DEBUG) home(R.id.devDebugEntry, R.string.settings_dev_debug_title)
        home(R.id.feedbackEntry, R.string.feedback_title)
        home(R.id.announcementEntry, R.string.settings_announcements)
        home(R.id.checkUpdateEntry, R.string.check_update)
        home(R.id.aboutEntry, R.string.about)
        home(R.id.appShareEntry, R.string.app_share_title)
        if (MusicSourceRuntime.can(SongType.KG, MusicCapability.QUALITY)) item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "playback_quality_kg", R.string.settings_default_playback_quality, "KG")
        if (MusicSourceRuntime.can(SongType.WY, MusicCapability.QUALITY)) item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "playback_quality_wy", R.string.settings_default_playback_quality, "WY")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "auto_switch_list", R.string.settings_playback_switch, aliases = "自动切歌 播放列表")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "audio_coexistence", R.string.settings_audio_coexistence, aliases = "音频焦点 混音")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "dynamic_lyric_background", R.string.settings_dynamic_lyric_background, summary = R.string.settings_dynamic_lyric_background_summary)
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "dynamic_background_settings", R.string.dynamic_background_settings_title)
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "player_cover_linkage", R.string.settings_player_cover_linkage, summary = R.string.settings_player_cover_linkage_summary)
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "sleep_timer_config", R.string.settings_sleep_timer_config, aliases = "睡眠 定时 停止")
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "folder_access", R.string.settings_folder_access_title, summary = if (DownloadStorageRollout.enabled) R.string.download_storage_legacy_permission_summary else R.string.settings_folder_access_summary)
        if (DownloadStorageRollout.enabled) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "storage_mode", R.string.download_storage_mode, summary = R.string.download_storage_mode_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_location", R.string.download_location, summary = R.string.settings_download_directory_summary, aliases = "保存路径 目录 文件夹")
        if (DownloadStorageRollout.enabled) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "probe_directory", R.string.download_storage_probe, summary = R.string.download_storage_probe_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "file_naming_rule", R.string.settings_file_naming_title, summary = R.string.settings_file_naming_summary)
        if (MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD)) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_quality_kg", R.string.settings_default_download_quality, "KG")
        if (MusicSourceRuntime.can(SongType.WY, MusicCapability.DOWNLOAD)) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_quality_wy", R.string.settings_default_download_quality, "WY")
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_lyrics", R.string.settings_download_lyrics, summary = R.string.settings_download_lyrics_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "write_cover", R.string.settings_write_cover, summary = R.string.settings_write_cover_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "write_tags", R.string.settings_write_tag, summary = R.string.settings_write_tags_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "write_lyrics", R.string.settings_write_lyric, summary = R.string.settings_write_lyrics_summary)
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "layout_mode", R.string.settings_appearance_layout_mode_title, summary = R.string.settings_appearance_layout_mode_summary)
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "splash_color_scheme", R.string.settings_appearance_splash_color_scheme_title, summary = R.string.settings_appearance_splash_color_scheme_summary)
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "header_frosted_glass", R.string.settings_appearance_frosted_glass_title, summary = R.string.settings_appearance_frosted_glass_summary, aliases = "毛玻璃 模糊")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "bottom_nav_frosted_glass", R.string.settings_appearance_bottom_nav_frosted_glass_title, summary = R.string.settings_appearance_bottom_nav_frosted_glass_summary)
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "header_edge_feather", R.string.settings_appearance_edge_feather_title, summary = R.string.settings_appearance_edge_feather_summary, aliases = "渐隐 渐变")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "header_feather_height", R.string.settings_appearance_feather_height_title, summary = R.string.settings_appearance_feather_height_summary)
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "mini_player_backdrop", R.string.settings_appearance_mini_player_backdrop_title)
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "mini_player_water_tint", R.string.settings_appearance_mini_player_tint_title)
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "mini_player_water_advanced", R.string.settings_appearance_mini_player_water_advanced_title, aliases = "波纹 气泡 渲染 帧率")
        item(LyricSettingsActivity::class.java, R.string.settings_lyrics_title, "status_bar_lyric", R.string.settings_status_bar_lyric_title, summary = R.string.settings_status_bar_lyric_summary, aliases = "悬浮歌词 桌面歌词")
        item(LyricSettingsActivity::class.java, R.string.settings_lyrics_title, "lyric_color_presets", R.string.settings_lyric_color_presets_title, summary = R.string.settings_lyrics_color_summary)
        item(DataSettingsActivity::class.java, R.string.settings_data_management, "favorites_sync", R.string.settings_sync_title, summary = R.string.settings_sync_summary)
        item(DataSettingsActivity::class.java, R.string.settings_data_management, "cache_management", R.string.settings_cache_title, summary = R.string.settings_cache_summary, aliases = "存储 清理 容量")
        item(DataSettingsActivity::class.java, R.string.settings_data_management, "import_export", R.string.settings_import_export_title, summary = R.string.settings_import_export_summary, aliases = "备份 恢复 诊断")
        fun deep(page: Class<*>, category: Int, view: Int, title: Int, aliases: String = "") {
            items += Entry(context.getString(title),
                context.getString(R.string.settings_data_management) + " / " + context.getString(category),
                destination = page, targetView = view, keywords = aliases)
        }
        deep(CacheManagementActivity::class.java, R.string.settings_cache_title, R.id.cardSongCache, R.string.cache_category_song, "音频缓存 清理 容量")
        deep(CacheManagementActivity::class.java, R.string.settings_cache_title, R.id.cardLyricCache, R.string.cache_category_lyric, "清理")
        deep(CacheManagementActivity::class.java, R.string.settings_cache_title, R.id.cardLocalMedia, R.string.cache_category_local_media, "批量词图 歌词 封面 清理 任务")
        deep(CacheManagementActivity::class.java, R.string.settings_cache_title, R.id.cardRequestCache, R.string.cache_category_request, "请求缓存 搜索 歌单 清理 容量")
        deep(CacheManagementActivity::class.java, R.string.settings_cache_title, R.id.cardDownloaded, R.string.cache_category_downloaded, "下载文件 管理")
        deep(FavoritesSyncSettingsActivity::class.java, R.string.settings_sync_title, R.id.cardSyncControl, R.string.sync_now_button, "云端同步")
        deep(DataManagementActivity::class.java, R.string.settings_import_export_title, R.id.btnImportBackup, R.string.data_import_button, "恢复 备份")
        deep(DataManagementActivity::class.java, R.string.settings_import_export_title, R.id.btnExportBackup, R.string.data_export_button, "备份")
        deep(DataManagementActivity::class.java, R.string.settings_import_export_title, R.id.btnExportDiagnostics, R.string.data_diagnostics_export_button, "播放日志")
        deep(DataManagementActivity::class.java, R.string.settings_import_export_title, R.id.reportNowButton, R.string.fault_report_now, "故障 上报")
        deep(DataManagementActivity::class.java, R.string.settings_import_export_title, R.id.openLogCenterButton, R.string.log_center_open, "日志中心")
        return match(items, query)
    }

    internal fun match(items: List<Entry>, query: String): List<Entry> {
        if (query.isBlank()) return emptyList()
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return items.filter { entry -> terms.all { (entry.title + " " + entry.path + " " + entry.keywords).contains(it, ignoreCase = true) } }
            .sortedByDescending { it.title.contains(query.trim(), ignoreCase = true) }
    }
}
