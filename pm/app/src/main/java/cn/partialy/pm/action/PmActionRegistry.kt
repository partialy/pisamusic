package cn.partialy.pm.action

import androidx.activity.ComponentActivity
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.activity.base.BaseActivity

/**
 * PM 端真实可执行动作的单一注册表。
 * supports() 与 execute() 共享同一套能力判定，避免协议声明与运行时不一致。
 */
internal object PmActionRegistry {

    private val baseOperations = setOf(
        "open_page",
        "open_setting",
        "open_faq",
        "open_dialog",
        "open_url",
        "copy_text",
        "show_message",
        "open_login",
        "share_app",
        "check_update",
        "scan",
        "search",
        "open_playlist",
        "playback_control",
        "join_room",
        "open_share",
        "appeal_20028",
        "set_theme",
    )

    fun capabilities(context: PmActionDispatcher.Context): List<String> = baseOperations.filter { operation ->
        when (operation) {
            "scan" -> context.openScan != null
            "playback_control" -> context.activity is BaseActivity
            "share_app" -> context.activity is FragmentActivity
            "check_update" -> context.activity is AppCompatActivity
            "appeal_20028" -> context.activity is ComponentActivity
            else -> true
        }
    }

    fun supports(action: PmAction, context: PmActionDispatcher.Context): Boolean {
        if (!PmActionProtocol.supports(action, "android")) return false
        if (!baseOperations.contains(action.operation)) return false
        return when (action.operation) {
            "open_page" -> PmPageActionRouter.supports(action.params["page"])
            "open_setting" -> PmSettingActionRouter.supports(action.params["section"], action.params["item"])
            "open_faq" -> !action.params["id"].isNullOrBlank()
            "open_dialog" -> PmDialogActionRouter.supports(action.params["dialog"], context)
            "playback_control" -> context.activity is BaseActivity
            "scan" -> context.openScan != null
            "share_app" -> context.activity is FragmentActivity
            "check_update" -> context.activity is AppCompatActivity
            "appeal_20028" -> context.activity is ComponentActivity && !action.params["credentialId"].isNullOrBlank()
            else -> true
        }
    }

    fun isRegisteredOperation(operation: String): Boolean = baseOperations.contains(operation)
}
