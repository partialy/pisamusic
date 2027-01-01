package cn.partialy.pm.action

import android.app.Activity
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.*
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.checkin.CheckinRepository
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.musicservice.MusicServiceRepository
import cn.partialy.pm.network.redemption.RedemptionRepository
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.player.SleepTimerManager
import cn.partialy.pm.ui.dialog.*
import cn.partialy.pm.ui.discover.nativeui.DiscoverNativeFragment
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.LyricSettingsSheet
import cn.partialy.pm.ui.player.background.DynamicBackgroundSettingsSheet
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch

internal object PmDialogActionRouter {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DialogDependencies {
        fun roomManager(): ListenTogetherManager
        fun sleepTimer(): SleepTimerManager
        fun wyRepository(): WyCookieRepository
        fun kgRepository(): KgRepository
        fun musicService(): MusicServiceRepository
        fun redemptionRepository(): RedemptionRepository
        fun checkinRepository(): CheckinRepository
        fun quotaRepository(): SongDownloadQuotaRepository
    }

    private fun deps(activity: Activity): DialogDependencies =
        EntryPointAccessors.fromApplication(activity.applicationContext, DialogDependencies::class.java)

    private fun requireLogin(activity: Activity) {
        if (!AccountSessionStore.read(activity).loggedIn) {
            PmMessage.info(activity, "请先登录账号")
            LoginActivity.start(activity)
            throw PmActionException("LOGIN_REQUIRED", "请先登录")
        }
    }

    fun supports(dialog: String?, ctx: PmActionDispatcher.Context): Boolean {
        if (dialog.isNullOrBlank()) return false
        return when (dialog) {
            "feedback", "my_questions", "ask_question" -> true
            "sleep_timer", "theme" -> ctx.activity is AppCompatActivity
            "listen_together" -> ctx.activity is BaseActivity
            "link_import", "play_queue" -> ctx.activity is BaseActivity
            "redemption_history", "checkin_history", "extra_quota_history",
            "mini_player_water_settings", "lyric_style", "dynamic_background_settings" ->
                ctx.activity is FragmentActivity
            else -> false
        }
    }

    fun execute(ctx: PmActionDispatcher.Context, params: Map<String, String>) {
        val dialog = params.getValue("dialog")
        val activity = ctx.activity
        val d = deps(activity)
        when (dialog) {
            "feedback" -> {
                if (!cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(activity, "feedback")) return
                FeedbackFragment.start(activity)
            }
            "sleep_timer" -> {
                val host = activity as? AppCompatActivity ?: unavailable()
                SleepTimerBottomSheet.show(host, d.sleepTimer(), ctx.onOverlayDismiss)
            }
            "link_import" -> {
                val host = activity as? BaseActivity ?: unavailable()
                PlaylistLinkImportDialog.show(
                    host, d.wyRepository(), d.kgRepository(), d.musicService(), ctx.onOverlayDismiss,
                )
            }
            "theme" -> showThemePicker(activity, ctx.onOverlayDismiss)
            "listen_together" -> {
                if (!cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(activity, "listen_together")) return
                val host = activity as? BaseActivity ?: unavailable()
                requireLogin(host)
                val openScan: () -> Unit = ctx.openScan ?: {
                    PmMessage.info(host, "请在主界面使用扫码加入房间")
                }
                ListenTogetherBottomSheet(
                    activity = host,
                    musicController = host.musicController,
                    listenTogetherManager = d.roomManager(),
                    onOpenScanner = openScan,
                    onDismiss = ctx.onOverlayDismiss,
                ).show()
            }
            "redemption_history" -> {
                if (!cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(activity, "redemption")) return
                val host = activity as? FragmentActivity ?: unavailable()
                requireLogin(host)
                val repo = d.redemptionRepository()
                val owner = repo.owner() ?: throw PmActionException("LOGIN_REQUIRED", "请先登录")
                RedemptionHistorySheet.show(host, repo, owner) {
                    ctx.onOverlayDismiss?.invoke()
                }
            }
            "checkin_history" -> {
                if (!cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(activity, "checkin")) return
                val host = activity as? FragmentActivity ?: unavailable()
                requireLogin(host)
                CheckinHistorySheet.show(
                    activity = host,
                    scope = host.lifecycleScope,
                    checkinRepository = d.checkinRepository(),
                    loadSummaryIfMissing = true,
                    onDismiss = ctx.onOverlayDismiss,
                )
            }
            "extra_quota_history" -> {
                val host = activity as? FragmentActivity ?: unavailable()
                requireLogin(host)
                ExtraQuotaHistorySheet.show(
                    activity = host,
                    scope = host.lifecycleScope,
                    repository = d.quotaRepository(),
                    onDismiss = ctx.onOverlayDismiss,
                )
            }
            "my_questions" -> {
                MainActivity.openNavigation(
                    activity,
                    MainNavigationRequest(
                        destination = MainTopLevelDestination.DISCOVER,
                        discoverTab = DiscoverNativeFragment.TAB_FAQ,
                        faqSheet = MainFaqSheetTarget.MY_QUESTIONS,
                    ),
                )
            }
            "ask_question" -> {
                if (!cn.partialy.pm.network.config.MusicSourceRuntime.guardModule(activity, "qa_interaction")) return
                MainActivity.openNavigation(
                    activity,
                    MainNavigationRequest(
                        destination = MainTopLevelDestination.DISCOVER,
                        discoverTab = DiscoverNativeFragment.TAB_FAQ,
                        faqSheet = MainFaqSheetTarget.ASK_QUESTION,
                    ),
                )
            }
            "play_queue" -> {
                val host = activity as? BaseActivity ?: unavailable()
                PlayerQueueBottomSheet.show(
                    activity = host,
                    musicController = host.musicController,
                    loveManager = host.loveManager,
                    listenTogetherManager = d.roomManager(),
                    onDismiss = ctx.onOverlayDismiss,
                )
            }
            "mini_player_water_settings" -> {
                val host = activity as? FragmentActivity ?: unavailable()
                val currentSong = (activity as? BaseActivity)?.musicController?.currentSong?.value
                MiniPlayerWaterSettingsBottomSheet.show(
                    activity = host,
                    currentSong = currentSong,
                    onSaved = {},
                    onDismiss = ctx.onOverlayDismiss,
                )
            }
            "lyric_style" -> {
                val host = activity as? FragmentActivity ?: unavailable()
                LyricSettingsSheet.show(host, ctx.onOverlayDismiss) {}
            }
            "dynamic_background_settings" -> {
                val host = activity as? FragmentActivity ?: unavailable()
                val currentSong = (activity as? BaseActivity)?.musicController?.currentSong?.value
                DynamicBackgroundSettingsSheet.show(
                    activity = host,
                    song = currentSong,
                    onSaved = {},
                    onDismiss = ctx.onOverlayDismiss,
                )
            }
            else -> throw PmActionException("UNSUPPORTED_PLATFORM", "当前平台不支持该弹窗")
        }
    }

    private fun showThemePicker(activity: Activity, onDismiss: (() -> Unit)?) {
        val host = activity as? AppCompatActivity ?: unavailable()
        host.lifecycleScope.launch {
            try {
                val modes = listOf(
                    SettingsPrefs.ThemeMode.Dark,
                    SettingsPrefs.ThemeMode.Light,
                    SettingsPrefs.ThemeMode.System,
                )
                val choice = showSettingsOptionPicker(
                    host,
                    host.getString(R.string.drawer_theme_appearance),
                    listOf(
                        SettingsOption("dark", host.getString(R.string.settings_theme_dark)),
                        SettingsOption("light", host.getString(R.string.settings_theme_light)),
                        SettingsOption("system", host.getString(R.string.settings_theme_system)),
                    ),
                    selectedIndex = modes.indexOf(SettingsPrefs.getThemeMode(host)),
                ) ?: return@launch
                val mode = when (choice.id) {
                    "dark" -> SettingsPrefs.ThemeMode.Dark
                    "light" -> SettingsPrefs.ThemeMode.Light
                    "system" -> SettingsPrefs.ThemeMode.System
                    else -> return@launch
                }
                if (!host.isDestroyed && !host.isFinishing && SettingsPrefs.getThemeMode(host) != mode) {
                    SettingsPrefs.setThemeMode(host, mode)
                    AppCompatDelegate.setDefaultNightMode(SettingsPrefs.toNightMode(mode))
                }
            } finally {
                onDismiss?.invoke()
            }
        }
    }

    private fun unavailable(): Nothing =
        throw PmActionException("CONTEXT_UNAVAILABLE", "当前环境无法打开弹窗")
}
