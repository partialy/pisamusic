package cn.partialy.pm.permission

import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** 每个 Activity 独立注册 launcher，禁止同时发起多个系统授权流程。 */
internal class PermissionRequestController(
    private val activity: ComponentActivity,
    private val onChanged: () -> Unit,
) {
    var inFlight: Boolean = false
        private set
    private val prefs by lazy { PermissionGuidePrefs(activity) }
    private val runtime = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        inFlight = false
        onChanged()
    }
    private val settings = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        inFlight = false
        onChanged()
    }

    /** 首次引导不自动打开系统设置；仅运行时弹窗。 */
    fun request(permission: PmPermission, allowSettings: Boolean = true): Boolean {
        if (inFlight || activity.isFinishing || activity.isDestroyed) return false
        val status = PmPermissionManager.status(activity, permission)
        if (!status.actionable) return false
        val missing = PermissionRegistry.runtimePermissions(permission)
            .filterNot { PmPermissionManager.hasRuntime(activity, it) }
        if (missing.isNotEmpty() && status != PermissionStatus.SETTINGS_REQUIRED) {
            prefs.markRequested(permission)
            inFlight = true
            return runCatching { runtime.launch(missing.toTypedArray()) }
                .fold({ true }, { inFlight = false; false })
        }
        if (!allowSettings) return false
        for (intent in PermissionRegistry.settingsIntents(activity, permission)) {
            inFlight = true
            if (runCatching { settings.launch(intent) }.isSuccess) return true
            inFlight = false
        }
        return false
    }
}
