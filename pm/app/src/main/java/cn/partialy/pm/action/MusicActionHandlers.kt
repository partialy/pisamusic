package cn.partialy.pm.action

import android.app.Activity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.*
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.ui.dialog.PlaylistLinkImportDialog
import cn.partialy.pm.ui.dialog.SleepTimerBottomSheet
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.utils.SettingsPrefs
import androidx.appcompat.app.AppCompatDelegate
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch

internal object MusicActionHandlers {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun roomManager(): ListenTogetherManager
        fun sleepTimer(): SleepTimerManager
        fun wyRepository(): WyCookieRepository
        fun kgRepository(): KgRepository
        fun musicService(): MusicServiceRepository
    }
    private fun deps(activity: Activity) = EntryPointAccessors.fromApplication(activity.applicationContext, Dependencies::class.java)
    private fun type(source: String) = SongType.entries.firstOrNull {
        it.toCanonicalSource().equals(source.trim(), true) || it.name.equals(source.trim(), true)
    }
        ?: throw PmActionException("INVALID_PARAMS", "未知音源")
    private fun requireCapability(source: String, capability: MusicCapability) {
        if (!MusicSourceRuntime.can(type(source), capability))
            throw PmActionException("PERMISSION_DENIED", "当前音源未开启该能力")
    }

    fun search(activity: Activity, keyword: String, source: String?) {
        if (source != null) requireCapability(source, MusicCapability.SEARCH)
        SearchActivity.start(activity, keyword, source)
    }

    fun openPlaylist(activity: Activity, source: String, id: String) {
        requireCapability(source, if (source in setOf("kg","wy")) MusicCapability.PLAYLIST else MusicCapability.PLAYLIST_TRACKS)
        when(source) {
            "kg" -> PlaylistDetailActivity.start(activity,id,"","","")
            "wy" -> WyPlaylistDetailActivity.start(activity,id,"","","",0,CollectedPlaylistType.WY)
            else -> {
                val service = MusicServiceSource.entries.firstOrNull { it.platform == source }
                    ?: throw PmActionException("UNSUPPORTED_PLATFORM","当前音源不支持歌单详情")
                if (deps(activity).musicService().runtimeFor(service, MusicCapability.PLAYLIST_TRACKS) == null)
                    throw PmActionException("PERMISSION_DENIED","当前音源不支持歌单详情")
                MusicServicePlaylistDetailActivity.start(activity,source,id,"","","",0)
            }
        }
    }

    fun playback(activity: Activity, command: String) {
        val host = activity as? BaseActivity ?: throw PmActionException("CONTEXT_UNAVAILABLE","当前环境无法控制播放")
        val manager = deps(activity).roomManager()
        val state = manager.state.value
        if (state.enabled && (!state.socketConnected || !(state.isHost || state.room?.memberOperation == true)))
            throw PmActionException("PERMISSION_DENIED","当前一起听房间无法控制播放")
        when(command) {
            "play" -> if (!host.musicController.isPlaying.value) manager.requestTogglePlayPause()
            "pause" -> if (host.musicController.isPlaying.value) manager.requestTogglePlayPause()
            "toggle" -> manager.requestTogglePlayPause()
            "next" -> manager.requestNext()
            "previous" -> manager.requestPrevious()
        }
    }

    fun dialog(activity: Activity, name: String) {
        val host = activity as? BaseActivity ?: throw PmActionException("CONTEXT_UNAVAILABLE","当前环境无法打开弹窗")
        when(name) {
            "sleep_timer" -> SleepTimerBottomSheet.show(host,deps(host).sleepTimer())
            "link_import" -> deps(host).let { PlaylistLinkImportDialog.show(host,it.wyRepository(),it.kgRepository(),it.musicService()) }
            "theme" -> host.lifecycleScope.launch {
                val modes = listOf(SettingsPrefs.ThemeMode.Dark,SettingsPrefs.ThemeMode.Light,SettingsPrefs.ThemeMode.System)
                val choice = showSettingsOptionPicker(host,host.getString(R.string.drawer_theme_appearance),listOf(
                    SettingsOption("dark",host.getString(R.string.settings_theme_dark)),
                    SettingsOption("light",host.getString(R.string.settings_theme_light)),
                    SettingsOption("system",host.getString(R.string.settings_theme_system))
                ),selectedIndex=modes.indexOf(SettingsPrefs.getThemeMode(host))) ?: return@launch
                val mode = when(choice.id) {
                    "dark" -> SettingsPrefs.ThemeMode.Dark
                    "light" -> SettingsPrefs.ThemeMode.Light
                    "system" -> SettingsPrefs.ThemeMode.System
                    else -> return@launch
                }
                if(!host.isDestroyed&&!host.isFinishing&&SettingsPrefs.getThemeMode(host)!=mode){
                    SettingsPrefs.setThemeMode(host,mode)
                    AppCompatDelegate.setDefaultNightMode(SettingsPrefs.toNightMode(mode))
                }
            }
        }
    }
}
