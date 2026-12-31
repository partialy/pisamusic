package cn.partialy.pm.action

import cn.partialy.pm.R
import cn.partialy.pm.activity.*
import cn.partialy.pm.nfc.ui.NfcCenterFragment
import cn.partialy.pm.ui.settings.SettingsNavigator
import cn.partialy.pm.ui.settings.SettingsSearchIndex.Entry

internal object PmSettingActionRouter {

    private val entries: Map<Pair<String, String>, Entry> = mapOf(
        // playback
        ("playback" to "auto_next_no_source") to Entry("无源自动下一曲", "播放设置", destination = PlaybackSettingsFragment::class.java, itemId = "auto_next_no_source"),
        ("playback" to "keep_screen_on") to Entry("保持屏幕常亮", "播放设置", destination = PlaybackSettingsFragment::class.java, itemId = "keep_screen_on"),
        ("playback" to "audio_coexistence") to Entry("音频焦点与共存", "播放设置", destination = PlaybackSettingsFragment::class.java, itemId = "audio_coexistence"),
        ("playback" to "auto_switch_list") to Entry("自动切换播放列表", "播放设置", destination = PlaybackSettingsFragment::class.java, itemId = "auto_switch_list"),
        ("playback" to "playback_quality_kg") to Entry("KG 播放音质", "播放设置", destination = PlaybackSettingsFragment::class.java, itemId = "playback_quality_kg"),
        ("playback" to "playback_quality_wy") to Entry("WY 播放音质", "播放设置", destination = PlaybackSettingsFragment::class.java, itemId = "playback_quality_wy"),

        // download
        ("download" to "download_location") to Entry("下载目录", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "download_location"),
        ("download" to "file_naming_rule") to Entry("文件命名规则", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "file_naming_rule"),
        ("download" to "download_lyrics") to Entry("同时下载歌词", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "download_lyrics"),
        ("download" to "write_cover") to Entry("写入音频封面", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "write_cover"),
        ("download" to "write_tags") to Entry("写入音频标签", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "write_tags"),
        ("download" to "write_lyrics") to Entry("写入内嵌歌词", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "write_lyrics"),
        ("download" to "folder_access") to Entry("目录访问权限", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "folder_access"),
        ("download" to "storage_mode") to Entry("下载存储模式", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "storage_mode"),
        ("download" to "download_quality_kg") to Entry("KG 下载音质", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "download_quality_kg"),
        ("download" to "download_quality_wy") to Entry("WY 下载音质", "下载设置", destination = DownloadSettingsFragment::class.java, itemId = "download_quality_wy"),

        // appearance
        ("appearance" to "local_mode_priority") to Entry("本地模式优先", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "local_mode_priority"),
        ("appearance" to "screen_orientation") to Entry("屏幕方向", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "screen_orientation"),
        ("appearance" to "theme_mode") to Entry("深浅色主题", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "theme_mode"),
        ("appearance" to "bottom_nav_style") to Entry("底部导航栏样式", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "bottom_nav_style"),
        ("appearance" to "landscape_nav_position") to Entry("横屏导航栏位置", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "landscape_nav_position"),
        ("appearance" to "landscape_immersive_fullscreen") to Entry("横屏沉浸式全屏", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "landscape_immersive_fullscreen"),
        ("appearance" to "splash_color_scheme") to Entry("启动页配色", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "splash_color_scheme"),
        ("appearance" to "header_frosted_glass") to Entry("顶栏磨砂", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "header_frosted_glass"),
        ("appearance" to "bottom_nav_frosted_glass") to Entry("底栏效果", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "bottom_nav_frosted_glass"),
        ("appearance" to "bottom_nav_liquid_sensor_highlight") to Entry("液态高光跟随设备方向", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "bottom_nav_liquid_sensor_highlight"),
        ("appearance" to "header_edge_feather") to Entry("边缘羽化", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "header_edge_feather"),
        ("appearance" to "header_feather_height") to Entry("边缘羽化高度", "外观设置", destination = AppearanceSettingsFragment::class.java, itemId = "header_feather_height"),

        // player
        ("player" to "player_interface_style") to Entry("播放页风格", "播放器设置", destination = PlayerSettingsFragment::class.java, itemId = "player_interface_style"),
        ("player" to "player_appearance") to Entry("播放页外观", "播放器设置", destination = PlayerSettingsFragment::class.java, itemId = "player_appearance"),
        ("player" to "dynamic_background_settings") to Entry("动态背景设置", "播放器设置", destination = PlayerSettingsFragment::class.java, itemId = "dynamic_background_settings"),
        ("player" to "mini_player_backdrop") to Entry("迷你播放器底盘", "播放器设置", destination = PlayerSettingsFragment::class.java, itemId = "mini_player_backdrop"),
        ("player" to "mini_player_water_tint") to Entry("气泡水色调", "播放器设置", destination = PlayerSettingsFragment::class.java, itemId = "mini_player_water_tint"),
        ("player" to "mini_player_water_advanced") to Entry("气泡水高级设置", "播放器设置", destination = PlayerSettingsFragment::class.java, itemId = "mini_player_water_advanced"),

        // lyric
        ("lyric" to "lyric_style") to Entry("歌词样式", "歌词设置", destination = LyricSettingsFragment::class.java, itemId = "style"),
        ("lyric" to "lyric_colors") to Entry("歌词配色预设", "歌词设置", destination = LyricSettingsFragment::class.java, itemId = "colors"),
        ("lyric" to "status_bar_lyric") to Entry("状态栏歌词", "歌词设置", destination = LyricSettingsFragment::class.java, itemId = "status_bar"),
        ("lyric" to "bluetooth_lyric") to Entry("车载蓝牙歌词", "歌词设置", destination = LyricSettingsFragment::class.java, itemId = "bluetooth"),

        // storage
        ("storage" to "song_cache") to Entry("歌曲媒体缓存", "存储与缓存", destination = CacheManagementFragment::class.java, targetView = R.id.cardSongCache),
        ("storage" to "request_cache") to Entry("公共请求缓存", "存储与缓存", destination = CacheManagementFragment::class.java, targetView = R.id.cardRequestCache),
        ("storage" to "local_media_scan") to Entry("本地音乐扫描", "存储与缓存", destination = CacheManagementFragment::class.java, targetView = R.id.cardLocalMedia),
        ("storage" to "lyric_cache") to Entry("歌词缓存", "存储与缓存", destination = CacheManagementFragment::class.java, targetView = R.id.cardLyricCache),
        ("storage" to "downloaded_storage") to Entry("已下载存储空间", "存储与缓存", destination = CacheManagementFragment::class.java, targetView = R.id.cardDownloaded),

        // data
        ("data" to "account_sync") to Entry("账号与收藏同步", "数据与同步", destination = FavoritesSyncSettingsFragment::class.java, targetView = R.id.cardSyncControl),
        ("data" to "backup_restore") to Entry("本地备份与恢复", "数据与同步", destination = DataManagementFragment::class.java, targetView = R.id.btnExportBackup),

        // diagnostics
        ("diagnostics" to "custom_source") to Entry("自定义音源", "诊断与实验室", destination = CustomSourceFragment::class.java),
        ("diagnostics" to "audio_analysis") to Entry("音频分析", "诊断与实验室", destination = LabsSettingsFragment::class.java, itemId = "audio_analysis"),
        ("diagnostics" to "log_center") to Entry("诊断日志中心", "诊断与实验室", destination = DiagnosticsSettingsFragment::class.java, targetView = R.id.openLogCenterButton),
        ("diagnostics" to "fault_report") to Entry("立即故障上报", "诊断与实验室", destination = DiagnosticsSettingsFragment::class.java, targetView = R.id.reportNowButton),
        ("diagnostics" to "nfc_center") to Entry("NFC 音乐贴纸", "诊断与实验室", destination = NfcCenterFragment::class.java, itemId = "hardware"),
    )

    fun supports(section: String?, item: String?): Boolean =
        section != null && item != null && entries.containsKey(section to item)

    fun execute(ctx: PmActionDispatcher.Context, params: Map<String, String>) {
        val section = params.getValue("section")
        val item = params.getValue("item")
        val entry = entries[section to item]
            ?: throw PmActionException("UNSUPPORTED_PLATFORM", "当前平台不支持该设置项")
        SettingsNavigator.open(ctx.activity, entry)
    }
}
