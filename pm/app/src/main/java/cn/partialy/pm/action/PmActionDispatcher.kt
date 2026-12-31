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
        val notificationId: String? = null,
        val onActionStateChanged: ((PmActionUiState) -> Unit)? = null,
        val preferDrawer: Boolean = false,
    )
    private val handlers: Map<String, (Context, Map<String, String>) -> Unit> = mapOf(
        "open_page" to { ctx, p -> PmPageActionRouter.execute(ctx, p) },
        "open_setting" to { ctx, p -> PmSettingActionRouter.execute(ctx, p) },
        "open_faq" to { ctx, p -> PmFaqActionRouter.execute(ctx, p) },
        "open_dialog" to { ctx, p -> PmDialogActionRouter.execute(ctx, p) },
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
        "open_login" to { ctx, _ -> LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer) },
        "share_app" to { ctx, _ -> AppShareBottomSheet.show(ctx.activity as? FragmentActivity ?: unsupported(), ctx.onOverlayDismiss) },
        "check_update" to { ctx, _ -> ManualUpdateChecker.check(ctx.activity as? AppCompatActivity ?: unsupported()) },
        "scan" to { ctx, _ -> (ctx.openScan ?: unsupported()).invoke() },
        "join_room" to { ctx, p ->
            val id = p.getValue("room_id")
            if (ListenTogetherScanLink.parse(ListenTogetherScanLink.buildAppLink(id)) == null)
                throw PmActionException("INVALID_PARAMS", "房间号格式无效")
            val baseAct = ctx.activity as? BaseActivity
            if (baseAct == null || !baseAct.openEmbeddedPlayer(listenTogetherRoomId = id)) {
                ctx.activity.startActivity(PlayerLaunchRequest.createIntent(ctx.activity, id))
            }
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
        },
        "appeal_20028" to { ctx, p -> Appeal20028ActionHandler.execute(ctx, p) },
    )

    fun capabilities(context: Context): List<String> = PmActionRegistry.capabilities(context)

    fun supports(uri: String, context: Context): Boolean = runCatching {
        val a = PmActionProtocol.parse(uri)
        PmActionRegistry.supports(a, context) && handlers.containsKey(a.operation)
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
