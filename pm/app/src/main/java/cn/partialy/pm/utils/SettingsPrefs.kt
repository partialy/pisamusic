package cn.partialy.pm.utils

import android.content.Context
import android.os.Environment
import android.os.StatFs
import androidx.appcompat.app.AppCompatDelegate
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.player.background.PlayerFlowBackgroundConfig
import cn.partialy.pm.ui.player.background.PlayerFlowColorMode
import cn.partialy.pm.ui.widget.MiniPlayerAppearanceConfig
import org.json.JSONObject

object SettingsPrefs {
    private const val PREFS_NAME = "user_settings"

    private const val KEY_FILE_NAMING_RULE = "file_naming_rule"
    private const val KEY_DOWNLOAD_LYRIC_MODE = "download_lyric_mode"
    private const val KEY_WRITE_COVER = "write_cover"
    private const val KEY_WRITE_TAGS = "write_tags"
    private const val KEY_WRITE_LYRICS = "write_lyrics"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_LOCAL_MODE_PRIORITY = "local_mode_priority"
    private const val KEY_SCREEN_ORIENTATION_MODE = "screen_orientation_mode"
    private const val KEY_PLAY_MODE = "play_mode"
    private const val KEY_AUDIO_CACHE_MAX_MB = "audio_cache_max_mb"
    private const val KEY_AUDIO_CACHE_MODE = "audio_cache_mode"
    private const val KEY_AUTO_SWITCH_LIST_MODE = "auto_switch_list_mode"
    private const val KEY_AUTO_NEXT_NO_SOURCE = "auto_next_no_source"
    private const val KEY_PLAYER_KEEP_SCREEN_ON = "player_keep_screen_on"
    private const val KEY_PLAYER_LANDSCAPE_AUTO_IMMERSIVE = "player_landscape_auto_immersive"
    private const val KEY_PLAYER_LANDSCAPE_IMMERSIVE_CONTROLS = "player_landscape_immersive_controls"
    private const val KEY_AUDIO_COEXISTENCE_MODE = "audio_coexistence_mode"
    private const val KEY_DYNAMIC_LYRIC_BACKGROUND = "dynamic_lyric_background"
    private const val KEY_PLAYER_INTERFACE_STYLE = "player_interface_style"
    private const val KEY_APPLE_MUSIC_LYRICS_EXPANDED = "apple_music_lyrics_expanded"
    private const val KEY_APPLE_MUSIC_REMAINING_TIME_MODE = "apple_music_remaining_time_mode"
    private const val KEY_APPLE_MUSIC_SIDE_TRANSPORT_BUTTONS = "apple_music_side_transport_buttons"
    private const val KEY_CLASSIC_CD_SWITCHER_AUTO_CLOSE = "classic_cd_switcher_auto_close"
    private const val KEY_REALISTIC_CD_PLAYER = "realistic_cd_player"
    private const val KEY_HEADER_FROSTED_GLASS = "header_frosted_glass_enabled"
    private const val KEY_BOTTOM_NAV_FROSTED_GLASS = "bottom_nav_frosted_glass_enabled"
    private const val KEY_BOTTOM_NAV_EFFECT = "bottom_nav_effect"
    private const val KEY_BOTTOM_NAV_LIQUID_SENSOR_HIGHLIGHT = "bottom_nav_liquid_sensor_highlight"
    private const val KEY_BOTTOM_NAV_CONFIG_VERSION = "bottom_nav_config_version"
    private const val KEY_BOTTOM_NAV_STYLE = "bottom_nav_style"
    private const val KEY_LANDSCAPE_NAV_POSITION = "landscape_nav_position"
    private const val KEY_LANDSCAPE_IMMERSIVE_FULLSCREEN = "landscape_immersive_fullscreen"
    private const val KEY_BOTTOM_NAV_COVER_POSITION = "bottom_nav_cover_position"
    private const val KEY_FLOATING_NAV_MINI_PLAYER_PERSISTENT = "floating_nav_mini_player_persistent"
    private const val KEY_BOTTOM_NAV_COVER_OPEN_PLAYER_MODE = "bottom_nav_cover_open_player_mode"
    private const val KEY_BOTTOM_NAV_TAP_HAPTIC = "bottom_nav_tap_haptic_enabled"
    private const val KEY_BOTTOM_NAV_LONG_PRESS_HAPTIC = "bottom_nav_long_press_haptic_enabled"
    private const val KEY_BOTTOM_NAV_DRAG_HAPTIC = "bottom_nav_drag_haptic_enabled"
    private const val KEY_MINI_PLAYER_FROSTED_GLASS = "mini_player_frosted_glass_enabled"

    const val CURRENT_BOTTOM_NAV_CONFIG_VERSION = 2
    private const val KEY_MINI_PLAYER_APPEARANCE = "mini_player_appearance_config"
    private const val KEY_HEADER_EDGE_FEATHER = "header_edge_feather_enabled"
    private const val KEY_HEADER_FEATHER_HEIGHT_DP = "header_feather_height_dp"
    private const val KEY_SPLASH_COLOR_SCHEME = "splash_color_scheme"
    private const val KEY_PLAYBACK_QUALITY_KG = "playback_quality_kg"
    private const val KEY_PLAYBACK_QUALITY_KGL = "playback_quality_kg_lite"
    private const val KEY_PLAYBACK_QUALITY_WY = "playback_quality_wy"
    private const val KEY_PLAYBACK_QUALITY_KW = "playback_quality_kw"
    private const val KEY_PLAYBACK_QUALITY_CLOUD = "playback_quality_cloud"
    private const val KEY_DOWNLOAD_QUALITY_KG = "download_quality_kg"
    private const val KEY_DOWNLOAD_QUALITY_WY = "download_quality_wy"
    private const val KEY_FEEDBACK_REALTIME_GUIDE_DISMISSED = "feedback_realtime_guide_dismissed"

    private const val DEFAULT_AUDIO_CACHE_MAX_MB = 2048L
    private const val MIN_AUDIO_CACHE_MAX_MB = 100L
    private const val MAX_AUDIO_CACHE_MAX_MB = 20_480L

    const val MIN_HEADER_FEATHER_DP = 10
    const val MAX_HEADER_FEATHER_DP = 40
    const val DEFAULT_HEADER_FEATHER_DP = 16
    val HEADER_FEATHER_DP_RANGE: IntRange = MIN_HEADER_FEATHER_DP..MAX_HEADER_FEATHER_DP

    enum class FileNamingRule(val prefValue: Int) {
        TitleDashArtist(0),
        ArtistDashTitle(1),
    }

    enum class DownloadLyricMode(val prefValue: Int) {
        Off(0),
        Word(1),
        Line(2),
        All(3),
    }

    enum class ThemeMode(val prefValue: Int) {
        System(0),
        Light(1),
        Dark(2),
    }

    enum class ScreenOrientationMode(val prefValue: Int) {
        Auto(0),
        Landscape(1),
        Portrait(2),
        ;

        companion object {
            fun fromPrefValue(value: Int): ScreenOrientationMode =
                entries.firstOrNull { it.prefValue == value } ?: Auto
        }
    }

    enum class PlayerInterfaceStyle(val prefValue: Int, val key: String) {
        Classic(0, "classic"),
        AppleMusic(1, "apple_music"),

        ;

        companion object {
            fun fromPrefValue(value: Int): PlayerInterfaceStyle =
                values().firstOrNull { it.prefValue == value } ?: Classic

            fun fromKey(key: String?): PlayerInterfaceStyle =
                values().firstOrNull { it.key == key } ?: Classic
        }
    }

    enum class BottomNavStyle(val prefValue: Int) {
        Classic(0),
        SingleIsland(1),
        DualIsland(2),

        ;

        val isFloating: Boolean
            get() = this != Classic

        companion object {
            fun fromPrefValue(value: Int): BottomNavStyle =
                values().firstOrNull { it.prefValue == value } ?: SingleIsland
        }
    }

    enum class LandscapeNavPosition(val prefValue: Int) {
        Bottom(0),
        Left(1),

        ;

        companion object {
            fun fromPrefValue(value: Int): LandscapeNavPosition =
                values().firstOrNull { it.prefValue == value } ?: Bottom
        }
    }

    enum class BottomNavEffect(val prefValue: Int) {
        Frosted(1),
        LiquidGlass(2),
        Classic(0),
    }

    enum class BottomNavCoverPosition(val prefValue: Int) {
        Left(0),
        Right(1),

        ;

        companion object {
            fun fromPrefValue(value: Int): BottomNavCoverPosition =
                values().firstOrNull { it.prefValue == value } ?: Right
        }
    }

    enum class BottomNavCoverOpenPlayerMode(val prefValue: Int) {
        Off(0),
        DoubleTap(1),
        LongPress(2),

        ;

        companion object {
            fun fromPrefValue(value: Int): BottomNavCoverOpenPlayerMode =
                values().firstOrNull { it.prefValue == value } ?: LongPress
        }
    }

    enum class SplashColorScheme(val prefValue: Int) {
        Sky(0),
        Violet(1),
        Emerald(2),
        Rose(3),

        ;

        companion object {
            fun fromPrefValue(value: Int): SplashColorScheme =
                values().firstOrNull { it.prefValue == value } ?: Sky
        }
    }

    enum class PlayMode(val prefValue: Int) {
        /** 顺序播放（列表循环） */
        Order(0),
        /** 随机播放（列表循环） */
        Shuffle(1),
        /** 单曲循环（循环当前曲目） */
        Single(2),
    }

    enum class AudioCacheMode(val prefValue: Int) {
        Manual(0),
        Auto(1),
    }

    enum class AutoSwitchListMode(val prefValue: Int) {
        Off(0),
        Local(1),
        Cached(2),
        Downloaded(3),
    }

    enum class AudioCoexistenceMode(val prefValue: Int) {
        Off(0),
        Partial(1),
        All(2),

        ;

        companion object {
            fun fromPrefValue(value: Int): AudioCoexistenceMode =
                values().firstOrNull { it.prefValue == value } ?: Off
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFileNamingRule(context: Context): FileNamingRule {
        val v = prefs(context).getInt(KEY_FILE_NAMING_RULE, FileNamingRule.ArtistDashTitle.prefValue)
        return FileNamingRule.values().firstOrNull { it.prefValue == v } ?: FileNamingRule.ArtistDashTitle
    }

    fun setFileNamingRule(context: Context, rule: FileNamingRule) {
        prefs(context).edit().putInt(KEY_FILE_NAMING_RULE, rule.prefValue).apply()
    }

    fun getDownloadLyricMode(context: Context): DownloadLyricMode {
        val value = prefs(context).getInt(KEY_DOWNLOAD_LYRIC_MODE, DownloadLyricMode.Off.prefValue)
        return DownloadLyricMode.values().firstOrNull { it.prefValue == value } ?: DownloadLyricMode.Off
    }

    fun setDownloadLyricMode(context: Context, mode: DownloadLyricMode) {
        prefs(context).edit().putInt(KEY_DOWNLOAD_LYRIC_MODE, mode.prefValue).apply()
    }

    fun isWriteCoverEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WRITE_COVER, true)

    fun setWriteCoverEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WRITE_COVER, enabled).apply()
    }

    fun isWriteTagsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WRITE_TAGS, true)

    fun setWriteTagsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WRITE_TAGS, enabled).apply()
    }

    fun isWriteLyricsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WRITE_LYRICS, true)

    fun setWriteLyricsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WRITE_LYRICS, enabled).apply()
    }

    fun getThemeMode(context: Context): ThemeMode {
        val v = prefs(context).getInt(KEY_THEME_MODE, ThemeMode.System.prefValue)
        return ThemeMode.values().firstOrNull { it.prefValue == v } ?: ThemeMode.System
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        prefs(context).edit().putInt(KEY_THEME_MODE, mode.prefValue).apply()
    }

    fun toNightMode(mode: ThemeMode): Int = when (mode) {
        ThemeMode.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        ThemeMode.Light -> AppCompatDelegate.MODE_NIGHT_NO
        ThemeMode.Dark -> AppCompatDelegate.MODE_NIGHT_YES
    }

    fun getPlaybackTuningConfig(context: Context): cn.partialy.pm.player.tuning.PlaybackTuningConfig {
        val values = prefs(context).all
        return cn.partialy.pm.player.tuning.PlaybackTuningConfig(
            enabled = values["playback_tuning_enabled"] as? Boolean ?: false,
            speedStep = values["playback_tuning_speed_step"] as? Int ?: 10,
            pitchSemitones = values["playback_tuning_pitch_semitones"] as? Int ?: 0,
        ).normalized()
    }

    fun setPlaybackTuningConfig(context: Context, config: cn.partialy.pm.player.tuning.PlaybackTuningConfig) {
        val value = config.normalized()
        prefs(context).edit()
            .putBoolean("playback_tuning_enabled", value.enabled)
            .putInt("playback_tuning_speed_step", value.speedStep)
            .putInt("playback_tuning_pitch_semitones", value.pitchSemitones)
            .apply()
    }

    fun getPlayMode(context: Context): PlayMode {
        val v = prefs(context).getInt(KEY_PLAY_MODE, PlayMode.Order.prefValue)
        return PlayMode.values().firstOrNull { it.prefValue == v } ?: PlayMode.Order
    }

    fun setPlayMode(context: Context, mode: PlayMode) {
        prefs(context).edit().putInt(KEY_PLAY_MODE, mode.prefValue).apply()
    }

    fun getPlaybackQualityKey(context: Context, type: SongType): String? {
        val key = playbackQualityPrefKey(type) ?: return null
        return prefs(context).getString(key, null)
    }

    fun setPlaybackQualityKey(context: Context, type: SongType, qualityKey: String) {
        val key = playbackQualityPrefKey(type) ?: return
        prefs(context).edit().putString(key, qualityKey).apply()
    }

    private fun playbackQualityPrefKey(type: SongType): String? = when (type) {
        SongType.KG -> KEY_PLAYBACK_QUALITY_KG
        SongType.KGL -> KEY_PLAYBACK_QUALITY_KGL
        SongType.WY -> KEY_PLAYBACK_QUALITY_WY
        SongType.KW -> KEY_PLAYBACK_QUALITY_KW
        SongType.CLOUD -> KEY_PLAYBACK_QUALITY_CLOUD
        SongType.LOCAL, SongType.QQ, SongType.SODA, SongType.MIGU, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> null
    }

    /** 读取指定音源的默认下载音质键；未配置或为「每次询问」时返回 null。 */
    fun getDownloadQualityKey(context: Context, type: SongType): String? {
        val key = downloadQualityPrefKey(type) ?: return null
        val saved = prefs(context).getString(key, null)?.trim()
        return saved?.takeIf {
            it.isNotEmpty() && it != cn.partialy.pm.model.MusicQualityAccessPolicy.DOWNLOAD_QUALITY_ASK
        }
    }

    /** 保存指定音源的默认下载音质；传入 null / 空白 / ask 表示恢复「每次询问」。 */
    fun setDownloadQualityKey(context: Context, type: SongType, qualityKey: String?) {
        val key = downloadQualityPrefKey(type) ?: return
        val normalized = qualityKey?.trim()
        if (normalized.isNullOrEmpty() ||
            normalized == cn.partialy.pm.model.MusicQualityAccessPolicy.DOWNLOAD_QUALITY_ASK
        ) {
            prefs(context).edit().remove(key).apply()
        } else {
            prefs(context).edit().putString(key, normalized).apply()
        }
    }

    private fun downloadQualityPrefKey(type: SongType): String? = when (type) {
        SongType.KG -> KEY_DOWNLOAD_QUALITY_KG
        SongType.WY -> KEY_DOWNLOAD_QUALITY_WY
        SongType.KGL, SongType.KW, SongType.CLOUD, SongType.LOCAL, SongType.QQ, SongType.SODA, SongType.MIGU, SongType.QIANQIAN, SongType.FIVESING, SongType.BILIBILI, SongType.APPLE, SongType.JAMENDO, SongType.JOOX -> null
    }

    fun getAudioCacheMaxMb(context: Context): Long {
        val value = prefs(context).getLong(KEY_AUDIO_CACHE_MAX_MB, DEFAULT_AUDIO_CACHE_MAX_MB)
        return value.coerceIn(MIN_AUDIO_CACHE_MAX_MB, MAX_AUDIO_CACHE_MAX_MB)
    }

    fun getAudioCacheMaxBytes(context: Context): Long =
        getAudioCacheMaxMb(context) * 1024L * 1024L

    fun setAudioCacheMaxMb(context: Context, valueMb: Long) {
        val safeValue = valueMb.coerceIn(MIN_AUDIO_CACHE_MAX_MB, MAX_AUDIO_CACHE_MAX_MB)
        prefs(context).edit().putLong(KEY_AUDIO_CACHE_MAX_MB, safeValue).apply()
    }

    fun getAudioCacheMode(context: Context): AudioCacheMode {
        val value = prefs(context).getInt(KEY_AUDIO_CACHE_MODE, AudioCacheMode.Manual.prefValue)
        return AudioCacheMode.values().firstOrNull { it.prefValue == value } ?: AudioCacheMode.Manual
    }

    fun setAudioCacheMode(context: Context, mode: AudioCacheMode) {
        prefs(context).edit().putInt(KEY_AUDIO_CACHE_MODE, mode.prefValue).apply()
    }

    fun getAutoSwitchListMode(context: Context): AutoSwitchListMode {
        val value = prefs(context).getInt(KEY_AUTO_SWITCH_LIST_MODE, AutoSwitchListMode.Off.prefValue)
        return AutoSwitchListMode.values().firstOrNull { it.prefValue == value } ?: AutoSwitchListMode.Off
    }

    fun setAutoSwitchListMode(context: Context, mode: AutoSwitchListMode) {
        prefs(context).edit().putInt(KEY_AUTO_SWITCH_LIST_MODE, mode.prefValue).apply()
    }

    fun isAutoNextNoSourceEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_NEXT_NO_SOURCE, true)

    fun setAutoNextNoSourceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_NEXT_NO_SOURCE, enabled).apply()
    }

    fun isPlayerKeepScreenOnEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PLAYER_KEEP_SCREEN_ON, false)

    fun setPlayerKeepScreenOnEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PLAYER_KEEP_SCREEN_ON, enabled).apply()
    }

    fun isPlayerLandscapeAutoImmersiveEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PLAYER_LANDSCAPE_AUTO_IMMERSIVE, true)

    fun setPlayerLandscapeAutoImmersiveEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PLAYER_LANDSCAPE_AUTO_IMMERSIVE, enabled).apply()
    }

    fun isPlayerLandscapeImmersiveControlsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PLAYER_LANDSCAPE_IMMERSIVE_CONTROLS, true)

    fun setPlayerLandscapeImmersiveControlsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PLAYER_LANDSCAPE_IMMERSIVE_CONTROLS, enabled).apply()
    }

    fun getAudioCoexistenceMode(context: Context): AudioCoexistenceMode {
        val value = prefs(context).getInt(KEY_AUDIO_COEXISTENCE_MODE, AudioCoexistenceMode.Off.prefValue)
        return AudioCoexistenceMode.fromPrefValue(value)
    }

    fun setAudioCoexistenceMode(context: Context, mode: AudioCoexistenceMode) {
        prefs(context).edit().putInt(KEY_AUDIO_COEXISTENCE_MODE, mode.prefValue).apply()
    }

    fun isDynamicLyricBackgroundEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DYNAMIC_LYRIC_BACKGROUND, true)

    /**
     * 供播放器主题引擎首次迁移读取旧「动态歌词背景」开关值，不删除旧 key、不改动流光参数。
     */
    fun getLegacyDynamicLyricBackgroundForThemeMigration(context: Context): Boolean =
        isDynamicLyricBackgroundEnabled(context)

    fun setDynamicLyricBackgroundEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DYNAMIC_LYRIC_BACKGROUND, enabled).apply()
    }

    fun clampHeaderFeatherHeightDp(valueDp: Int): Int =
        valueDp.coerceIn(MIN_HEADER_FEATHER_DP, MAX_HEADER_FEATHER_DP)

    fun isHeaderFrostedGlassEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HEADER_FROSTED_GLASS, true)

    fun setHeaderFrostedGlassEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HEADER_FROSTED_GLASS, enabled).apply()
    }

    fun getBottomNavEffect(context: Context): BottomNavEffect {
        val shared = prefs(context)
        val value = shared.getInt(KEY_BOTTOM_NAV_EFFECT, -1)
        return BottomNavEffect.entries.firstOrNull { it.prefValue == value }
            ?: if (shared.getBoolean(KEY_BOTTOM_NAV_FROSTED_GLASS, true)) {
                BottomNavEffect.Frosted
            } else {
                BottomNavEffect.Classic
            }
    }

    fun setBottomNavEffect(context: Context, effect: BottomNavEffect) {
        prefs(context).edit().putInt(KEY_BOTTOM_NAV_EFFECT, effect.prefValue).apply()
    }

    fun isBottomNavLiquidSensorHighlightEnabled(context: Context): Boolean =
        isBottomNavLiquidSensorHighlightEnabled(prefs(context))

    internal fun isBottomNavLiquidSensorHighlightEnabled(shared: android.content.SharedPreferences): Boolean =
        shared.getBoolean(KEY_BOTTOM_NAV_LIQUID_SENSOR_HIGHLIGHT, true)

    fun setBottomNavLiquidSensorHighlightEnabled(context: Context, enabled: Boolean) {
        setBottomNavLiquidSensorHighlightEnabled(prefs(context), enabled)
    }

    internal fun setBottomNavLiquidSensorHighlightEnabled(
        shared: android.content.SharedPreferences,
        enabled: Boolean,
    ) {
        shared.edit().putBoolean(KEY_BOTTOM_NAV_LIQUID_SENSOR_HIGHLIGHT, enabled).apply()
    }

    /**
     * 导航栏配置一次性版本迁移（老版本首次升级与全新安装均只执行一次）。
     * 迁移完成后即使用户主动切回经典样式或修改任意项，后续启动与升级都不会再次重置。
     */
    fun ensureBottomNavConfigMigrated(context: Context) {
        migrateBottomNavConfig(prefs(context))
    }

    internal fun migrateBottomNavConfig(shared: android.content.SharedPreferences): Boolean {
        val currentVersion = shared.getInt(KEY_BOTTOM_NAV_CONFIG_VERSION, 0)
        if (currentVersion >= CURRENT_BOTTOM_NAV_CONFIG_VERSION) return false
        shared.edit()
            .putInt(KEY_BOTTOM_NAV_STYLE, BottomNavStyle.SingleIsland.prefValue)
            .putBoolean(KEY_FLOATING_NAV_MINI_PLAYER_PERSISTENT, false)
            .putInt(KEY_BOTTOM_NAV_COVER_OPEN_PLAYER_MODE, BottomNavCoverOpenPlayerMode.LongPress.prefValue)
            .putBoolean(KEY_BOTTOM_NAV_TAP_HAPTIC, true)
            .putBoolean(KEY_BOTTOM_NAV_LONG_PRESS_HAPTIC, true)
            .putBoolean(KEY_BOTTOM_NAV_DRAG_HAPTIC, true)
            .putInt(KEY_BOTTOM_NAV_CONFIG_VERSION, CURRENT_BOTTOM_NAV_CONFIG_VERSION)
            .apply()
        return true
    }

    fun getBottomNavStyle(context: Context): BottomNavStyle {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        val value = shared.getInt(KEY_BOTTOM_NAV_STYLE, BottomNavStyle.SingleIsland.prefValue)
        return BottomNavStyle.fromPrefValue(value)
    }

    fun setBottomNavStyle(context: Context, style: BottomNavStyle) {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        shared.edit().putInt(KEY_BOTTOM_NAV_STYLE, style.prefValue).apply()
    }

    fun getLandscapeNavPosition(context: Context): LandscapeNavPosition {
        val value = prefs(context).getInt(KEY_LANDSCAPE_NAV_POSITION, LandscapeNavPosition.Bottom.prefValue)
        return LandscapeNavPosition.fromPrefValue(value)
    }

    fun setLandscapeNavPosition(context: Context, position: LandscapeNavPosition) {
        prefs(context).edit().putInt(KEY_LANDSCAPE_NAV_POSITION, position.prefValue).apply()
    }

    fun isLandscapeImmersiveFullscreenEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LANDSCAPE_IMMERSIVE_FULLSCREEN, false)

    fun setLandscapeImmersiveFullscreenEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LANDSCAPE_IMMERSIVE_FULLSCREEN, enabled).apply()
    }

    fun getBottomNavCoverPosition(context: Context): BottomNavCoverPosition {
        val value = prefs(context).getInt(KEY_BOTTOM_NAV_COVER_POSITION, BottomNavCoverPosition.Right.prefValue)
        return BottomNavCoverPosition.fromPrefValue(value)
    }

    fun setBottomNavCoverPosition(context: Context, position: BottomNavCoverPosition) {
        prefs(context).edit().putInt(KEY_BOTTOM_NAV_COVER_POSITION, position.prefValue).apply()
    }

    fun isFloatingNavMiniPlayerPersistent(context: Context): Boolean {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        return shared.getBoolean(KEY_FLOATING_NAV_MINI_PLAYER_PERSISTENT, false)
    }

    fun setFloatingNavMiniPlayerPersistent(context: Context, persistent: Boolean) {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        shared.edit().putBoolean(KEY_FLOATING_NAV_MINI_PLAYER_PERSISTENT, persistent).apply()
    }

    fun getBottomNavCoverOpenPlayerMode(context: Context): BottomNavCoverOpenPlayerMode {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        val value = shared.getInt(
            KEY_BOTTOM_NAV_COVER_OPEN_PLAYER_MODE,
            BottomNavCoverOpenPlayerMode.LongPress.prefValue,
        )
        return BottomNavCoverOpenPlayerMode.fromPrefValue(value)
    }

    fun setBottomNavCoverOpenPlayerMode(context: Context, mode: BottomNavCoverOpenPlayerMode) {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        shared.edit().putInt(KEY_BOTTOM_NAV_COVER_OPEN_PLAYER_MODE, mode.prefValue).apply()
    }

    fun isBottomNavTapHapticEnabled(context: Context): Boolean {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        return shared.getBoolean(KEY_BOTTOM_NAV_TAP_HAPTIC, true)
    }

    fun setBottomNavTapHapticEnabled(context: Context, enabled: Boolean) {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        shared.edit().putBoolean(KEY_BOTTOM_NAV_TAP_HAPTIC, enabled).apply()
    }

    fun isBottomNavLongPressHapticEnabled(context: Context): Boolean {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        return shared.getBoolean(KEY_BOTTOM_NAV_LONG_PRESS_HAPTIC, true)
    }

    fun setBottomNavLongPressHapticEnabled(context: Context, enabled: Boolean) {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        shared.edit().putBoolean(KEY_BOTTOM_NAV_LONG_PRESS_HAPTIC, enabled).apply()
    }

    fun isBottomNavDragHapticEnabled(context: Context): Boolean {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        return shared.getBoolean(KEY_BOTTOM_NAV_DRAG_HAPTIC, true)
    }

    fun setBottomNavDragHapticEnabled(context: Context, enabled: Boolean) {
        val shared = prefs(context)
        migrateBottomNavConfig(shared)
        shared.edit().putBoolean(KEY_BOTTOM_NAV_DRAG_HAPTIC, enabled).apply()
    }

    fun isLocalModePriorityEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LOCAL_MODE_PRIORITY, false)

    fun setLocalModePriorityEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LOCAL_MODE_PRIORITY, enabled).apply()
    }

    fun getScreenOrientationMode(context: Context): ScreenOrientationMode {
        val value = prefs(context).getInt(KEY_SCREEN_ORIENTATION_MODE, ScreenOrientationMode.Auto.prefValue)
        return ScreenOrientationMode.fromPrefValue(value)
    }

    fun setScreenOrientationMode(context: Context, mode: ScreenOrientationMode) {
        prefs(context).edit().putInt(KEY_SCREEN_ORIENTATION_MODE, mode.prefValue).apply()
    }

    fun isMiniPlayerFrostedGlassEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MINI_PLAYER_FROSTED_GLASS, true)

    fun setMiniPlayerFrostedGlassEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MINI_PLAYER_FROSTED_GLASS, enabled).apply()
    }

    fun getMiniPlayerAppearanceConfig(context: Context): MiniPlayerAppearanceConfig {
        val shared = prefs(context)
        val rawJson = shared.getString(KEY_MINI_PLAYER_APPEARANCE, null)
        val hasLegacy = shared.contains(KEY_MINI_PLAYER_FROSTED_GLASS)
        val legacyValue = if (hasLegacy) shared.getBoolean(KEY_MINI_PLAYER_FROSTED_GLASS, true) else true
        return MiniPlayerAppearanceConfig.fromJsonOrMigrate(
            rawJson = rawJson,
            hasLegacyGlassKey = hasLegacy,
            legacyGlassEnabled = legacyValue,
        )
    }

    fun setMiniPlayerAppearanceConfig(context: Context, config: MiniPlayerAppearanceConfig) {
        val safe = config.normalized()
        prefs(context).edit()
            .putString(KEY_MINI_PLAYER_APPEARANCE, safe.toJsonString())
            .apply()
    }

    fun isHeaderEdgeFeatherEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HEADER_EDGE_FEATHER, true)

    fun setHeaderEdgeFeatherEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HEADER_EDGE_FEATHER, enabled).apply()
    }

    fun getHeaderFeatherHeightDp(context: Context): Int =
        clampHeaderFeatherHeightDp(
            prefs(context).getInt(KEY_HEADER_FEATHER_HEIGHT_DP, DEFAULT_HEADER_FEATHER_DP),
        )

    fun setHeaderFeatherHeightDp(context: Context, valueDp: Int) {
        prefs(context).edit()
            .putInt(KEY_HEADER_FEATHER_HEIGHT_DP, clampHeaderFeatherHeightDp(valueDp))
            .apply()
    }

    fun getSplashColorScheme(context: Context): SplashColorScheme {
        val value = prefs(context).getInt(KEY_SPLASH_COLOR_SCHEME, SplashColorScheme.Sky.prefValue)
        return SplashColorScheme.fromPrefValue(value)
    }

    fun setSplashColorScheme(context: Context, scheme: SplashColorScheme) {
        prefs(context).edit().putInt(KEY_SPLASH_COLOR_SCHEME, scheme.prefValue).apply()
    }

    internal fun getPlayerFlowBackgroundConfig(context: Context): PlayerFlowBackgroundConfig = runCatching {
        val raw = prefs(context).all["player_flow_background_config"] as? String
            ?: return@runCatching PlayerFlowBackgroundConfig()
        val json = JSONObject(raw)
        fun value(key: String, fallback: Int): Int = (json.opt(key) as? Number)?.toInt() ?: fallback
        PlayerFlowBackgroundConfig(
            speedX10 = value("speedX10", 10),
            motionAmplitudePercent = value("motionAmplitudePercent", 50),
            glowIntensityPercent = value("glowIntensityPercent", 50),
            brightnessPercent = value("brightnessPercent", 50),
            saturationPercent = value("saturationPercent", 50),
            colorMode = PlayerFlowColorMode.values().firstOrNull { it.name == json.optString("colorMode") }
                ?: PlayerFlowColorMode.FOLLOW_COVER,
        ).normalized()
    }.getOrDefault(PlayerFlowBackgroundConfig())

    internal fun setPlayerFlowBackgroundConfig(context: Context, config: PlayerFlowBackgroundConfig) {
        val safe = config.normalized()
        val json = JSONObject().apply {
            put("speedX10", safe.speedX10)
            put("motionAmplitudePercent", safe.motionAmplitudePercent)
            put("glowIntensityPercent", safe.glowIntensityPercent)
            put("brightnessPercent", safe.brightnessPercent)
            put("saturationPercent", safe.saturationPercent)
            put("colorMode", safe.colorMode.name)
        }
        // 整组参数以单个值提交，观察者不会读到部分更新。
        prefs(context).edit().putString("player_flow_background_config", json.toString()).apply()
    }

    fun computeAutoAudioCacheMb(): Long {
        val availableBytes = runCatching {
            val path = Environment.getExternalStorageDirectory().absolutePath
            val stat = StatFs(path)
            stat.availableBlocksLong * stat.blockSizeLong
        }.getOrDefault(0L)
        val targetBytes = (availableBytes / 10.0).toLong()
        val targetMb = targetBytes / (1024L * 1024L)
        return targetMb.coerceIn(MIN_AUDIO_CACHE_MAX_MB, MAX_AUDIO_CACHE_MAX_MB)
    }

    fun applyAutoAudioCacheIfNeeded(context: Context): Boolean {
        if (getAudioCacheMode(context) != AudioCacheMode.Auto) return false
        setAudioCacheMaxMb(context, computeAutoAudioCacheMb())
        return true
    }

    fun getAudioCacheMinMb(): Long = MIN_AUDIO_CACHE_MAX_MB

    fun getAudioCacheMaxMbLimit(): Long = MAX_AUDIO_CACHE_MAX_MB

    fun getAudioCacheDefaultMb(): Long = DEFAULT_AUDIO_CACHE_MAX_MB

    fun isMineTabletPlaylistGridMode(context: Context): Boolean =
        prefs(context).getBoolean("mine_tablet_playlist_grid_mode", true)

    fun setMineTabletPlaylistGridMode(context: Context, isGrid: Boolean) {
        prefs(context).edit().putBoolean("mine_tablet_playlist_grid_mode", isGrid).apply()
    }

    fun getPlayerInterfaceStyle(context: Context): PlayerInterfaceStyle =
        PlayerInterfaceStyle.fromPrefValue(
            prefs(context).getInt(KEY_PLAYER_INTERFACE_STYLE, PlayerInterfaceStyle.Classic.prefValue),
        )

    fun setPlayerInterfaceStyle(context: Context, style: PlayerInterfaceStyle) {
        prefs(context).edit().putInt(KEY_PLAYER_INTERFACE_STYLE, style.prefValue).apply()
    }

    fun isAppleMusicPlayerEnabled(context: Context): Boolean =
        getPlayerInterfaceStyle(context) == PlayerInterfaceStyle.AppleMusic

    fun isAppleMusicLyricsExpanded(context: Context): Boolean =
        prefs(context).getBoolean(KEY_APPLE_MUSIC_LYRICS_EXPANDED, false)

    fun setAppleMusicLyricsExpanded(context: Context, expanded: Boolean) {
        prefs(context).edit().putBoolean(KEY_APPLE_MUSIC_LYRICS_EXPANDED, expanded).apply()
    }

    fun isAppleMusicRemainingTimeMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_APPLE_MUSIC_REMAINING_TIME_MODE, true)

    fun setAppleMusicRemainingTimeMode(context: Context, remaining: Boolean) {
        prefs(context).edit().putBoolean(KEY_APPLE_MUSIC_REMAINING_TIME_MODE, remaining).apply()
    }

    fun isAppleMusicSideTransportButtonsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_APPLE_MUSIC_SIDE_TRANSPORT_BUTTONS, true)

    fun setAppleMusicSideTransportButtonsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_APPLE_MUSIC_SIDE_TRANSPORT_BUTTONS, enabled).apply()
    }

    fun isClassicCdSwitcherAutoClose(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLASSIC_CD_SWITCHER_AUTO_CLOSE, true)

    fun setClassicCdSwitcherAutoClose(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLASSIC_CD_SWITCHER_AUTO_CLOSE, enabled).apply()
    }

    fun isRealisticCdPlayerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REALISTIC_CD_PLAYER, false)

    fun setRealisticCdPlayerEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_REALISTIC_CD_PLAYER, enabled).apply()
    }

    fun isFeedbackRealtimeGuideDismissed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FEEDBACK_REALTIME_GUIDE_DISMISSED, false)

    fun setFeedbackRealtimeGuideDismissed(context: Context, dismissed: Boolean) {
        prefs(context).edit().putBoolean(KEY_FEEDBACK_REALTIME_GUIDE_DISMISSED, dismissed).apply()
    }
}
