package cn.partialy.pm.action

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import androidx.appcompat.app.AppCompatDelegate
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.R
import cn.partialy.pm.activity.*
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.setting.SettingAboutActivity
import cn.partialy.pm.activity.setting.SettingAnnouncementsActivity
import cn.partialy.pm.ui.settings.ManualUpdateChecker
import androidx.appcompat.app.AppCompatActivity
import cn.partialy.pm.listen.ListenTogetherScanLink
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.share.ShareLink
import cn.partialy.pm.ui.dialog.AppShareBottomSheet
import cn.partialy.pm.ui.message.PmMessage

/** Only trusted native callers may use this entry point. Web host authorization is separate. */
object PmActionDispatcher {
    data class Context(
        val activity: Activity,
        val openScan: (() -> Unit)? = (activity as? MainActivity)?.let { it::startDrawerQrScan },
        val openDiscover: (() -> Unit)? = null,
        val onOverlayDismiss: (() -> Unit)? = null,
    )
    private val pages: Map<String, (Context) -> Unit> = mapOf(
        "player" to { PlayerActivity.start(it.activity) },
        "discover" to { it.openDiscover?.invoke() ?: MainActivity.openDiscover(it.activity) },
        "settings" to { SettingsActivity.start(it.activity) },
        "announcements" to { launch(it.activity, SettingAnnouncementsActivity::class.java) },
        "profile" to { if (AccountSessionStore.read(it.activity).loggedIn) AccountProfileActivity.start(it.activity) else LoginActivity.start(it.activity) },
        "downloads" to { DownloadManagementActivity.start(it.activity) },
        "favorites" to { LovedSongsPlaylistActivity.start(it.activity) },
        "about" to { launch(it.activity, SettingAboutActivity::class.java) },
        "data_management" to { DataSettingsActivity.start(it.activity) },
        "download_settings" to { DownloadSettingsActivity.start(it.activity) },
        "playback_settings" to { PlaybackSettingsActivity.start(it.activity) },
        "login" to { LoginActivity.start(it.activity) },
        "search" to { SearchActivity.start(it.activity) },
        "local_music" to { LocalMusicActivity.start(it.activity) },
        "playlist_management" to { PlaylistManagementActivity.start(it.activity) },
        "third_party_accounts" to { ThirdPartyAccountsActivity.start(it.activity) },
        "credential_contribution" to { CredentialContributionLoginActivity.start(it.activity) },
        "redemption" to { cn.partialy.pm.ui.dialog.RedemptionCodeBottomSheet.show(it.activity, it.onOverlayDismiss) }
    )
    private val handlers: Map<String, (Context, Map<String, String>) -> Unit> = mapOf(
        "open_page" to { ctx, p -> (pages[p.getValue("page")] ?: unsupported())(ctx) },
        "open_dialog" to { ctx, p -> when (val name = p.getValue("dialog")) { "feedback" -> FeedbackActivity.start(ctx.activity); else -> MusicActionHandlers.dialog(ctx.activity,name) } },
        "search" to { ctx,p -> MusicActionHandlers.search(ctx.activity,p.getValue("keyword"),p["source"]) },
        "open_playlist" to { ctx,p -> MusicActionHandlers.openPlaylist(ctx.activity,p.getValue("source"),p.getValue("id")) },
        "playback_control" to { ctx,p -> MusicActionHandlers.playback(ctx.activity,p.getValue("command")) },
        "open_url" to { ctx, p ->
            val url = p.getValue("url")
            when (p.getValue("mode")) {
                "browser" -> ctx.activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                "header" -> WebContentActivity.start(ctx.activity, url, p["title"] ?: "PisaMusic")
                "no_header" -> FullscreenWebContentActivity.start(ctx.activity, url)
            }
        },
        "copy_text" to { ctx, p ->
            val clipboard = ctx.activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: throw PmActionException("EXECUTION_FAILED", "剪贴板不可用")
            clipboard.setPrimaryClip(ClipData.newPlainText("PisaMusic", p.getValue("text")))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) PmMessage.success(ctx.activity, R.string.common_copied)
        },
        "show_message" to { ctx, p ->
            val text = p.getValue("text")
            when (p.getValue("type")) {
                "success" -> PmMessage.success(ctx.activity, text)
                "error" -> PmMessage.error(ctx.activity, text)
                "warning" -> PmMessage.warning(ctx.activity, text)
                else -> PmMessage.info(ctx.activity, text)
            }
        },
        "open_login" to { ctx, _ -> LoginActivity.start(ctx.activity) },
        "share_app" to { ctx, _ -> AppShareBottomSheet.show(ctx.activity as? FragmentActivity ?: unsupported()) },
        "check_update" to { ctx, _ -> ManualUpdateChecker.check(ctx.activity as? AppCompatActivity ?: unsupported()) },
        "scan" to { ctx, _ -> (ctx.openScan ?: unsupported()).invoke() },
        "join_room" to { ctx, p ->
            val id = p.getValue("room_id")
            if (ListenTogetherScanLink.parse(ListenTogetherScanLink.buildAppLink(id)) == null)
                throw PmActionException("INVALID_PARAMS", "房间号格式无效")
            PlayerActivity.startForListenTogetherJoin(ctx.activity, id)
        },
        "set_theme" to { ctx, p ->
            val mode = when (p.getValue("theme")) {
                "light" -> SettingsPrefs.ThemeMode.Light
                "dark" -> SettingsPrefs.ThemeMode.Dark
                "system" -> SettingsPrefs.ThemeMode.System
                else -> throw PmActionException("INVALID_PARAMS", "主题模式无效")
            }
            if (SettingsPrefs.getThemeMode(ctx.activity) != mode) {
                SettingsPrefs.setThemeMode(ctx.activity, mode)
                AppCompatDelegate.setDefaultNightMode(SettingsPrefs.toNightMode(mode))
            }
        },
        "open_share" to { ctx, p ->
            val uuid = p.getValue("uuid")
            if (ShareLink.parse(ShareLink.buildAppLink(uuid)) == null)
                throw PmActionException("INVALID_PARAMS", "分享编号格式无效")
            ShareDetailActivity.start(ctx.activity, uuid)
        }
    )

    fun capabilities(context: Context): List<String> = handlers.keys.filter { operation ->
        when (operation) {
            "scan" -> context.openScan != null
            "playback_control" -> context.activity is BaseActivity
            "share_app" -> context.activity is FragmentActivity
            "check_update" -> context.activity is AppCompatActivity
            else -> true
        }
    }

    fun supports(uri: String, context: Context): Boolean = runCatching {
        val a = PmActionProtocol.parse(uri)
        PmActionProtocol.supports(a, "android") && handlers.containsKey(a.operation) &&
            when (a.operation) {
                "open_page" -> pages.containsKey(a.params["page"])
                "open_dialog" -> a.params["dialog"] == "feedback" || context.activity is BaseActivity
                "playback_control" -> context.activity is BaseActivity
                "scan" -> context.openScan != null
                "share_app" -> context.activity is FragmentActivity
                "check_update" -> context.activity is AppCompatActivity
                else -> true
            }
    }.getOrDefault(false)

    fun execute(uri: String, context: Context): PmActionResult = try {
        val activity = context.activity
        if (Looper.myLooper() != Looper.getMainLooper() || activity.isFinishing || activity.isDestroyed)
            throw PmActionException("CONTEXT_UNAVAILABLE", "当前页面不可用")
        val action = PmActionProtocol.parse(uri)
        if (!supports(uri, context)) unsupported()
        (handlers[action.operation] ?: unsupported())(context, action.params)
        PmActionResult(true, "SUCCESS")
    } catch (e: PmActionException) {
        PmActionResult(false, e.code, e.message)
    } catch (_: Exception) {
        PmActionResult(false, "EXECUTION_FAILED", "动作执行失败")
    }

    private fun unsupported(): Nothing = throw PmActionException("UNSUPPORTED_PLATFORM", "当前环境不支持该动作")
    private fun launch(activity: Activity, page: Class<out Activity>) {
        activity.startActivity(Intent(activity, page))
        AppActivityTransitions.applyForward(activity)
    }
}
