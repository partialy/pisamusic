package cn.partialy.pm.ui.settings

import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.R
import cn.partialy.pm.BuildConfig
import android.content.Context
import cn.partialy.pm.activity.*
import cn.partialy.pm.download.storage.DownloadStorageRollout
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.settings.SettingsSearchIndex.Entry

/** 首页及搜索共享同一入口元数据；业务操作仍在各自页面。 */
internal object SettingsRegistry {
    data class HomeEntry(val row: Int, val title: Int, val icon: Int, val tint: Int, val group: Int)

    val playbackHome = HomeEntry(R.id.playbackSettings, R.string.settings_playback_title, R.drawable.ic_play_24, R.color.settings_home_icon_playback, R.string.settings_group_music)
    val regularHome = listOf(
        playbackHome,
        HomeEntry(R.id.audioEffectsSettings, R.string.audio_effects_title, R.drawable.ic_equalizer_24, R.color.settings_home_icon_audio, R.string.settings_group_music),
        HomeEntry(R.id.lyricSettings, R.string.settings_lyrics_center, R.drawable.ic_status_bar_lyric_24, R.color.settings_home_icon_lyrics, R.string.settings_group_music),
        HomeEntry(R.id.downloadSettings, R.string.settings_download_title, R.drawable.ic_download_24, R.color.settings_home_icon_download, R.string.settings_group_music),
        HomeEntry(R.id.appearanceSettings, R.string.settings_appearance_title, R.drawable.ic_sider_theme_24, R.color.settings_home_icon_appearance, R.string.settings_group_personal),
        HomeEntry(R.id.playerSettings, R.string.settings_player_title, R.drawable.ic_settings_player_v2, R.color.settings_home_icon_player, R.string.settings_group_personal),
        HomeEntry(R.id.dataManagement, R.string.settings_data_management, R.drawable.ic_library_24, R.color.settings_home_icon_data, R.string.settings_group_data_v2),
        HomeEntry(R.id.storageSettings, R.string.settings_storage_title, R.drawable.ic_settings_storage_v2, R.color.settings_home_icon_storage, R.string.settings_group_data_v2),
        HomeEntry(R.id.diagnosticsSettings, R.string.settings_diagnostics_title, R.drawable.ic_settings_diagnostics_v2, R.color.settings_home_icon_diagnostics, R.string.settings_group_data_v2),
        HomeEntry(R.id.moreSettings, R.string.settings_labs_title, R.drawable.ic_wrench_24, R.color.settings_home_icon_more, R.string.settings_group_data_v2),
        HomeEntry(R.id.feedbackEntry, R.string.feedback_title, R.drawable.ic_sider_feedback_24, R.color.settings_home_icon_feedback, R.string.settings_group_support),
        HomeEntry(R.id.announcementEntry, R.string.settings_announcements, R.drawable.ic_sider_announcement_24, R.color.settings_home_icon_announcement, R.string.settings_group_support),
        HomeEntry(R.id.checkUpdateEntry, R.string.check_update, R.drawable.ic_sider_update_24, R.color.settings_home_icon_update, R.string.settings_group_support),
        HomeEntry(R.id.appShareEntry, R.string.app_share_title, R.drawable.ic_share_24, R.color.settings_home_icon_share, R.string.settings_group_support),
        HomeEntry(R.id.permissionEntry, R.string.permission_settings_title, R.drawable.ic_permission_24, R.color.settings_home_icon_playback, R.string.settings_group_support),
        HomeEntry(R.id.aboutEntry, R.string.about, R.drawable.ic_detail_24, R.color.settings_home_icon_about, R.string.settings_group_support),
    )
    val debug = HomeEntry(R.id.devDebugEntry, R.string.settings_dev_debug_title,
        R.drawable.ic_equalizer_24, R.color.settings_home_icon_debug, R.string.settings_dev_debug_title)
    fun visibleHome() = regularHome + if (BuildConfig.DEBUG) listOf(debug) else emptyList()
    fun searchableEntries(context: Context): List<Entry> {
        val items = mutableListOf<Entry>()
        fun home(row: Int, title: Int, aliases: String = "") { items += Entry(context.getString(title), context.getString(R.string.settings), homeRow = row, keywords = aliases) }
        fun item(page: Class<*>, category: Int, id: String, title: Int, source: String = "", summary: Int = 0, aliases: String = "") {
            val name = context.getString(title) + if (source.isNotEmpty()) " · $source" else ""
            items += Entry(name, context.getString(category), destination = page, itemId = id,
                keywords = aliases + (if (source == "KG") " 酷狗" else if (source == "WY") " 网易云" else "") +
                    (if (summary != 0) " " + context.getString(summary) else ""))
        }
        SettingsRegistry.visibleHome().forEach {
            home(it.row, it.title, if (it.row == R.id.lyricSettings) "悬浮歌词 桌面歌词 状态栏歌词 锁屏歌词 车载蓝牙歌词" else "")
        }
        cn.partialy.pm.permission.PmPermission.entries.forEach { permission ->
            item(PermissionSettingsActivity::class.java, R.string.permission_settings_title, permission.name, permission.title, summary = permission.summary)
        }
        items += Entry(context.getString(R.string.custom_source_title), context.getString(R.string.settings_labs_title),
            destination = CustomSourceActivity::class.java, keywords = "脚本 导入 LX 取链 JS 音源")
        items += Entry(context.getString(R.string.audio_analysis_title), context.getString(R.string.settings_labs_title),
            destination = AudioAnalysisActivity::class.java, keywords = "PCM FFT BPM spectrum waveform beat rhythm")
        items += Entry("NFC 音乐贴纸", context.getString(R.string.settings_labs_title), destination = cn.partialy.pm.nfc.ui.NfcCenterActivity::class.java, keywords = "碰一碰 写入标签")
        items += Entry(context.getString(R.string.settings_bluetooth_lyrics), context.getString(R.string.settings_lyrics_center), destination = BluetoothLyricSettingsActivity::class.java, keywords = "AVRCP 车机 蓝牙 歌词")
        items += Entry(context.getString(R.string.settings_status_bar_lyric_title), context.getString(R.string.settings_lyrics_center), destination = StatusBarLyricSettingsActivity::class.java, keywords = "悬浮歌词 桌面歌词")
        items += Entry(context.getString(R.string.settings_lock_screen_lyric_title), context.getString(R.string.settings_lyrics_center), destination = LockScreenSettingsActivity::class.java, keywords = "锁屏 常驻锁屏 锁屏显示 农历 时钟 日期 解锁 Apple Music")
        items += Entry("歌词样式", context.getString(R.string.settings_lyrics_center), destination = LyricSettingsActivity::class.java, itemId = "style")
        items += Entry("歌词颜色预设", context.getString(R.string.settings_lyrics_center), destination = LyricColorPresetsActivity::class.java)
        items += Entry("个人账号", context.getString(R.string.settings), homeRow = R.id.settingsAccountRow, keywords = "个人资料 账号安全 登录")
        if (MusicSourceRuntime.can(SongType.KG, MusicCapability.QUALITY)) item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "playback_quality_kg", R.string.settings_default_playback_quality, "KG")
        if (MusicSourceRuntime.can(SongType.WY, MusicCapability.QUALITY)) item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, "playback_quality_wy", R.string.settings_default_playback_quality, "WY")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, PlaybackSettingsControls.KEEP_SCREEN_ON, R.string.settings_playback_keep_screen_on, summary = R.string.settings_playback_keep_screen_on_summary, aliases = "亮屏 熄屏 锁屏")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, PlaybackSettingsControls.REALISTIC_CD_PLAYER, R.string.settings_realistic_cd_player, summary = R.string.settings_realistic_cd_player_summary, aliases = "CD 唱片 换碟 切歌")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, PlaybackSettingsControls.LANDSCAPE_AUTO_IMMERSIVE, R.string.settings_playback_landscape_auto_immersive, summary = R.string.settings_playback_landscape_auto_immersive_summary, aliases = "横屏 沉浸 自动隐藏 平板 5秒")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, PlaybackSettingsControls.LANDSCAPE_IMMERSIVE_CONTROLS, R.string.settings_playback_landscape_immersive_controls, summary = R.string.settings_playback_landscape_immersive_controls_summary, aliases = "横屏 沉浸 进度条 封面控件 播控")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, PlaybackSettingsControls.AUTO_SWITCH_LIST, R.string.settings_playback_switch, aliases = "自动切歌 播放列表 歌曲切换 播放切换")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, PlaybackSettingsControls.AUTO_NEXT_NO_SOURCE, R.string.settings_auto_next_no_source, summary = R.string.settings_auto_next_no_source_summary, aliases = "无源 换源 自动下一曲")
        item(PlaybackSettingsActivity::class.java, R.string.settings_playback_title, PlaybackSettingsControls.AUDIO_COEXISTENCE, R.string.settings_audio_coexistence, aliases = "音频焦点 混音")
        item(PlayerSettingsActivity::class.java, R.string.settings_player_title, "player_appearance", R.string.settings_player_appearance_title, aliases = "播放器主题 播放页皮肤 背景 黑胶 按钮 动态流光 气泡水 星球 冬日")
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "folder_access", R.string.settings_folder_access_title, summary = if (DownloadStorageRollout.enabled) R.string.download_storage_legacy_permission_summary else R.string.settings_folder_access_summary)
        if (DownloadStorageRollout.enabled) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "storage_mode", R.string.download_storage_mode, summary = R.string.download_storage_mode_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_location", R.string.download_location, aliases = "保存路径 目录 文件夹")
        if (DownloadStorageRollout.enabled) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "probe_directory", R.string.download_storage_probe, summary = R.string.download_storage_probe_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "file_naming_rule", R.string.settings_file_naming_title, aliases = "文件名 格式 命名")
        if (MusicSourceRuntime.can(SongType.KG, MusicCapability.DOWNLOAD)) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_quality_kg", R.string.settings_default_download_quality, "KG")
        if (MusicSourceRuntime.can(SongType.WY, MusicCapability.DOWNLOAD)) item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_quality_wy", R.string.settings_default_download_quality, "WY")
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "download_lyrics", R.string.settings_download_lyrics, summary = R.string.settings_download_lyrics_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "write_cover", R.string.settings_write_cover, aliases = "内嵌封面")
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "write_tags", R.string.settings_write_tag, summary = R.string.settings_write_tags_summary)
        item(DownloadSettingsActivity::class.java, R.string.settings_download_title, "write_lyrics", R.string.settings_write_lyric, aliases = "内嵌歌词")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "local_mode_priority", R.string.settings_appearance_local_mode_priority_title, summary = R.string.settings_appearance_local_mode_priority_summary, aliases = "本地模式 离线 启动 优先 整体设置")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "screen_orientation", R.string.settings_appearance_screen_orientation_title, aliases = "横屏 竖屏 自动 旋转 陀螺仪 锁定 方向 整体设置")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "theme_mode", R.string.settings_appearance_theme, aliases = "浅色 深色 跟随系统")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "bottom_nav_style", R.string.settings_appearance_bottom_nav_style_title, aliases = "导航栏 底部导航 经典 单岛 双岛 悬浮 胶囊 封面位置 常驻 自动收起 打开播放界面 双击 长按 点击触感 长按触感 拖动触感 震动")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "landscape_nav_position", R.string.settings_appearance_landscape_nav_position_title, aliases = "横屏 左侧 底部 导航栏 侧边栏 竖排 对联 封面岛")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "landscape_immersive_fullscreen", R.string.settings_appearance_immersive_fullscreen_title, aliases = "沉浸 沉浸式 全屏 横屏 隐藏 状态栏 导航栏 安全区 挖孔 刘海")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "splash_color_scheme", R.string.settings_appearance_splash_color_scheme_title, aliases = "启动页 品牌 动效 配色")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "header_frosted_glass", R.string.settings_appearance_frosted_glass_title, aliases = "毛玻璃 模糊 顶栏")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "bottom_nav_frosted_glass", R.string.settings_bottom_nav_effect_title, aliases = "底栏 底部导航 底栏磨砂 磨砂 液态玻璃 经典")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "bottom_nav_liquid_sensor_highlight", R.string.settings_bottom_nav_liquid_sensor_highlight_title, aliases = "液态玻璃 高光 重力 传感器 陀螺仪 反光")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "header_edge_feather", R.string.settings_appearance_edge_feather_title, aliases = "渐隐 渐变")
        item(AppearanceSettingsActivity::class.java, R.string.settings_appearance_title, "header_feather_height", R.string.settings_appearance_feather_height_title, aliases = "羽化高度 程度")
        item(PlayerSettingsActivity::class.java, R.string.settings_player_title, "mini_player_backdrop", R.string.settings_appearance_mini_player_backdrop_title, aliases = "毛玻璃 液态玻璃 气泡水 底盘 实底")
        if (cn.partialy.pm.utils.SettingsPrefs.isAppleMusicPlayerEnabled(context)) item(PlayerSettingsActivity::class.java, R.string.settings_player_title, "apple_music_side_transport_buttons", R.string.settings_player_apple_side_buttons_title, aliases = "大控件 收藏 播放模式 播控 三大金刚 底部 按钮 AM 苹果")
        if (cn.partialy.pm.utils.SettingsPrefs.getMiniPlayerAppearanceConfig(context).backdropMode.isWaterEnabled) item(PlayerSettingsActivity::class.java, R.string.settings_player_title, "mini_player_water_tint", R.string.settings_appearance_mini_player_tint_title)
        if (cn.partialy.pm.utils.SettingsPrefs.getMiniPlayerAppearanceConfig(context).backdropMode.isWaterEnabled) item(PlayerSettingsActivity::class.java, R.string.settings_player_title, "mini_player_water_advanced", R.string.settings_appearance_mini_player_water_advanced_title, aliases = "波纹 气泡 渲染 帧率")
        fun deep(page: Class<*>, category: Int, view: Int, title: Int, aliases: String = "") {
            items += Entry(context.getString(title),
                context.getString(category),
                destination = page, targetView = view, keywords = aliases)
        }
        deep(CacheManagementActivity::class.java, R.string.settings_storage_title, R.id.cardSongCache, R.string.cache_category_song, "音频缓存 清理 容量")
        deep(CacheManagementActivity::class.java, R.string.settings_storage_title, R.id.cardImageCache, R.string.cache_category_image, "封面 图片缓存 清理 容量")
        deep(CacheManagementActivity::class.java, R.string.settings_storage_title, R.id.cardLyricCache, R.string.cache_category_lyric, "清理")
        deep(CacheManagementActivity::class.java, R.string.settings_storage_title, R.id.cardLocalMedia, R.string.cache_category_local_media, if (ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) "批量词图 歌词 封面 清理 任务" else "歌词 封面 清理")
        deep(CacheManagementActivity::class.java, R.string.settings_storage_title, R.id.cardRequestCache, R.string.cache_category_request, "请求缓存 搜索 歌单 清理 容量")
        deep(CacheManagementActivity::class.java, R.string.settings_storage_title, R.id.cardDownloaded, R.string.cache_category_downloaded, "下载文件 管理")
        deep(DataManagementActivity::class.java, R.string.settings_data_management, R.id.syncEntry, R.string.settings_sync_title, "收藏 云端同步")
        deep(FavoritesSyncSettingsActivity::class.java, R.string.settings_sync_title, R.id.cardSyncControl, R.string.sync_now_button, "云端同步")
        deep(DataManagementActivity::class.java, R.string.settings_data_management, R.id.btnImportBackup, R.string.data_import_button, "恢复 备份")
        deep(DataManagementActivity::class.java, R.string.settings_data_management, R.id.btnExportBackup, R.string.data_export_button, "备份")
        deep(DiagnosticsSettingsActivity::class.java, R.string.settings_diagnostics_title, R.id.reportNowButton, R.string.fault_report_now, "故障 上报")
        deep(DiagnosticsSettingsActivity::class.java, R.string.settings_diagnostics_title, R.id.openLogCenterButton, R.string.log_center_open, "日志中心")
        if (cn.partialy.pm.utils.SettingsPrefs.getMiniPlayerAppearanceConfig(context).backdropMode.isWaterEnabled) {
            items += Entry("气泡数量", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.bubbleCountSlider)
            items += Entry("上浮速度倍率", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.riseSpeedSlider)
            items += Entry("气泡清透显色", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.bubbleAlphaSlider)
            items += Entry("单波扩散时长", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.rippleDurationSlider)
            items += Entry("涟漪清晰度", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.rippleAlphaSlider)
            items += Entry("波前推开气泡力度", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.pushStrengthSlider)
            items += Entry("渲染帧率", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.fpsGroup)
            items += Entry("定时波纹频率", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.autoRippleGroup)
            items += Entry("色调选择", "播放器设置 / 迷你播放器 / 气泡水高级设置", destination = PlayerSettingsActivity::class.java, itemId = "mini_player_water_advanced", sheetTarget = R.id.tintModeGroup)
        }
        if (cn.partialy.pm.utils.SettingsPrefs.isDynamicLyricBackgroundEnabled(context)) {
            items += Entry("流动速度", "播放器设置 / 全屏播放器 / 动态背景设置", destination = PlayerSettingsActivity::class.java, itemId = "dynamic_background_settings", sheetTarget = R.id.speedSlider)
            items += Entry("运动幅度", "播放器设置 / 全屏播放器 / 动态背景设置", destination = PlayerSettingsActivity::class.java, itemId = "dynamic_background_settings", sheetTarget = R.id.motionSlider)
            items += Entry("光晕强度", "播放器设置 / 全屏播放器 / 动态背景设置", destination = PlayerSettingsActivity::class.java, itemId = "dynamic_background_settings", sheetTarget = R.id.glowSlider)
            items += Entry("亮度", "播放器设置 / 全屏播放器 / 动态背景设置", destination = PlayerSettingsActivity::class.java, itemId = "dynamic_background_settings", sheetTarget = R.id.brightnessSlider)
            items += Entry("饱和度", "播放器设置 / 全屏播放器 / 动态背景设置", destination = PlayerSettingsActivity::class.java, itemId = "dynamic_background_settings", sheetTarget = R.id.saturationSlider)
            items += Entry("颜色模式", "播放器设置 / 全屏播放器 / 动态背景设置", destination = PlayerSettingsActivity::class.java, itemId = "dynamic_background_settings", sheetTarget = R.id.colorModeGroup)
        }
        items += Entry("基础调音", "音效设置 / 基础调音", destination = AudioEffectModuleActivity::class.java, dspPage = "BASIC", keywords = "基础调音")
        items += Entry("10 段均衡器", "音效设置 / 基础调音", destination = AudioEffectModuleActivity::class.java, dspPage = "BASIC", keywords = "10 段均衡器")
        items += Entry("低音", "音效设置 / 基础调音", destination = AudioEffectModuleActivity::class.java, dspPage = "BASIC", keywords = "低音")
        items += Entry("人声", "音效设置 / 基础调音", destination = AudioEffectModuleActivity::class.java, dspPage = "BASIC", keywords = "人声")
        items += Entry("声场宽度", "音效设置 / 基础调音", destination = AudioEffectModuleActivity::class.java, dspPage = "BASIC", keywords = "声场宽度")
        items += Entry("参数均衡器 PEQ", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "参数均衡器 PEQ")
        items += Entry("滤波类型", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "滤波类型")
        items += Entry("频率", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "频率")
        items += Entry("增益", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "增益")
        items += Entry("Q 值", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "Q 值")
        items += Entry("高通滤波", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "高通滤波")
        items += Entry("低通滤波", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "低通滤波")
        items += Entry("重置均衡器", "音效设置 / 高级调音 / 参数均衡器 PEQ", destination = AudioEffectModuleActivity::class.java, dspPage = "PEQ", keywords = "重置均衡器")
        items += Entry("音色增强", "音效设置 / 高级调音 / 音色增强", destination = AudioEffectModuleActivity::class.java, dspPage = "TONE", keywords = "音色增强")
        items += Entry("低音频率", "音效设置 / 高级调音 / 音色增强", destination = AudioEffectModuleActivity::class.java, dspPage = "TONE", keywords = "低音频率")
        items += Entry("低音冲击", "音效设置 / 高级调音 / 音色增强", destination = AudioEffectModuleActivity::class.java, dspPage = "TONE", keywords = "低音冲击")
        items += Entry("瞬态增强", "音效设置 / 高级调音 / 音色增强", destination = AudioEffectModuleActivity::class.java, dspPage = "TONE", keywords = "瞬态增强")
        items += Entry("齿音衰减", "音效设置 / 高级调音 / 音色增强", destination = AudioEffectModuleActivity::class.java, dspPage = "TONE", keywords = "齿音衰减")
        items += Entry("空气感", "音效设置 / 高级调音 / 音色增强", destination = AudioEffectModuleActivity::class.java, dspPage = "TONE", keywords = "空气感")
        items += Entry("暖度", "音效设置 / 高级调音 / 音色增强", destination = AudioEffectModuleActivity::class.java, dspPage = "TONE", keywords = "暖度")
        items += Entry("空间音效", "音效设置 / 高级调音 / 空间音效", destination = AudioEffectModuleActivity::class.java, dspPage = "SPATIAL", keywords = "空间音效")
        items += Entry("中心保留", "音效设置 / 高级调音 / 空间音效", destination = AudioEffectModuleActivity::class.java, dspPage = "SPATIAL", keywords = "中心保留")
        items += Entry("空间延迟", "音效设置 / 高级调音 / 空间音效", destination = AudioEffectModuleActivity::class.java, dspPage = "SPATIAL", keywords = "空间延迟")
        items += Entry("低频保护", "音效设置 / 高级调音 / 空间音效", destination = AudioEffectModuleActivity::class.java, dspPage = "SPATIAL", keywords = "低频保护")
        items += Entry("耳机交叉馈送", "音效设置 / 高级调音 / 空间音效", destination = AudioEffectModuleActivity::class.java, dspPage = "SPATIAL", keywords = "耳机交叉馈送")
        items += Entry("纵深", "音效设置 / 高级调音 / 空间音效", destination = AudioEffectModuleActivity::class.java, dspPage = "SPATIAL", keywords = "纵深")
        items += Entry("声像旋转", "音效设置 / 高级调音 / 空间音效", destination = AudioEffectModuleActivity::class.java, dspPage = "SPATIAL", keywords = "声像旋转")
        items += Entry("环境混响", "音效设置 / 高级调音 / 环境混响", destination = AudioEffectModuleActivity::class.java, dspPage = "REVERB", keywords = "环境混响")
        items += Entry("房型", "音效设置 / 高级调音 / 环境混响", destination = AudioEffectModuleActivity::class.java, dspPage = "REVERB", keywords = "房型")
        items += Entry("干湿比", "音效设置 / 高级调音 / 环境混响", destination = AudioEffectModuleActivity::class.java, dspPage = "REVERB", keywords = "干湿比")
        items += Entry("预延迟", "音效设置 / 高级调音 / 环境混响", destination = AudioEffectModuleActivity::class.java, dspPage = "REVERB", keywords = "预延迟")
        items += Entry("高频阻尼", "音效设置 / 高级调音 / 环境混响", destination = AudioEffectModuleActivity::class.java, dspPage = "REVERB", keywords = "高频阻尼")
        items += Entry("输出与保护", "音效设置 / 高级调音 / 输出与保护", destination = AudioEffectModuleActivity::class.java, dspPage = "OUTPUT", keywords = "输出与保护")
        items += Entry("前级", "音效设置 / 高级调音 / 输出与保护", destination = AudioEffectModuleActivity::class.java, dspPage = "OUTPUT", keywords = "前级")
        items += Entry("响度", "音效设置 / 高级调音 / 输出与保护", destination = AudioEffectModuleActivity::class.java, dspPage = "OUTPUT", keywords = "响度")
        items += Entry("左右平衡", "音效设置 / 高级调音 / 输出与保护", destination = AudioEffectModuleActivity::class.java, dspPage = "OUTPUT", keywords = "左右平衡")
        items += Entry("静态等响度补偿", "音效设置 / 高级调音 / 输出与保护", destination = AudioEffectModuleActivity::class.java, dspPage = "OUTPUT", keywords = "静态等响度补偿")
        items += Entry("包络归一化", "音效设置 / 高级调音 / 输出与保护", destination = AudioEffectModuleActivity::class.java, dspPage = "OUTPUT", keywords = "包络归一化")
        items += Entry("输出防削波", "音效设置 / 高级调音 / 输出与保护", destination = AudioEffectModuleActivity::class.java, dspPage = "OUTPUT", keywords = "输出防削波")
        items += Entry("高级调音", "音效设置", destination = AudioEffectAdvancedActivity::class.java)
        items += Entry("音效总开关", "音效设置", homeRow = R.id.audioEffectsSettings)
        items += Entry("预设音效", "音效设置", homeRow = R.id.audioEffectsSettings)
        items += Entry("设置缓存上限", "存储与缓存 / 歌曲缓存", destination = CacheManagementActivity::class.java, targetView = R.id.cardSongCache, keywords = "容量")
        items += Entry("清空数据", "数据管理", destination = DataManagementActivity::class.java, targetView = R.id.btnDeleteAll)
        items += Entry("导入与导出", "数据管理", homeRow = R.id.dataManagement, keywords = "备份")
        items += Entry("缓存管理", "存储与缓存", homeRow = R.id.storageSettings)
        items += Entry("修改密码", "个人账号 / 账号安全", homeRow = R.id.settingsAccountRow)
        items += Entry("登录名", "个人账号 / 账号安全", homeRow = R.id.settingsAccountRow)
        items += Entry("绑定邮箱", "个人账号 / 账号安全", homeRow = R.id.settingsAccountRow)
        items += Entry("绑定手机号", "个人账号 / 账号安全", homeRow = R.id.settingsAccountRow)
        items += Entry("退出登录", "个人账号 / 个人资料", homeRow = R.id.settingsAccountRow)
        items += Entry("性别", "个人账号 / 个人资料", homeRow = R.id.settingsAccountRow)
        items += Entry("生日", "个人账号 / 个人资料", homeRow = R.id.settingsAccountRow)
        items += Entry("个性签名", "个人账号 / 个人资料", homeRow = R.id.settingsAccountRow)
        items += Entry("昵称", "个人账号 / 个人资料", homeRow = R.id.settingsAccountRow)
        items += Entry("头像", "个人账号 / 个人资料", homeRow = R.id.settingsAccountRow)
        return items
    }

    fun groupsFor(sectionId: String): List<Pair<Int, Set<String>>> = when (sectionId) {
        "playback" -> listOf(
            R.string.settings_group_quality to setOf("playback_quality_kg", "playback_quality_wy"),
            R.string.settings_group_playback_behavior to setOf(
                PlaybackSettingsControls.KEEP_SCREEN_ON,
                PlaybackSettingsControls.REALISTIC_CD_PLAYER,
                PlaybackSettingsControls.LANDSCAPE_AUTO_IMMERSIVE,
                PlaybackSettingsControls.LANDSCAPE_IMMERSIVE_CONTROLS,
                PlaybackSettingsControls.AUTO_SWITCH_LIST,
                PlaybackSettingsControls.AUTO_NEXT_NO_SOURCE,
                PlaybackSettingsControls.AUDIO_COEXISTENCE,
            ),
            R.string.settings_group_timer to setOf("sleep_timer_config"))
        "download" -> listOf(
            R.string.settings_group_quality to setOf("download_quality_kg", "download_quality_wy"),
            R.string.settings_group_storage to setOf("folder_access", "storage_mode", "download_location", "probe_directory"),
            R.string.settings_group_files to setOf("file_naming_rule", "download_lyrics", "write_cover", "write_tags", "write_lyrics"))
        "appearance" -> listOf(
            R.string.settings_group_overall to setOf("local_mode_priority", "screen_orientation"),
            R.string.settings_group_appearance to setOf("theme_mode", "bottom_nav_style", "landscape_nav_position", "landscape_immersive_fullscreen", "splash_color_scheme"),
            R.string.settings_group_glass to setOf("header_frosted_glass", "bottom_nav_frosted_glass", "bottom_nav_liquid_sensor_highlight", "header_edge_feather", "header_feather_height"))
        else -> emptyList()
    }
}
