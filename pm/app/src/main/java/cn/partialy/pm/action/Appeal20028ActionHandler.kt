package cn.partialy.pm.action

import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.notification.NotificationRepository
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * 萤火计划凭据 20028 申诉恢复独立业务动作处理器。
 * 通知中心与 PMDoc 渲染器不感知本处理器实现细节，仅通过通用 PmActionDispatcher 与 PmActionUiState 协作。
 */
internal object Appeal20028ActionHandler {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun notificationRepository(): NotificationRepository
    }

    private val inFlightCredentials: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun execute(context: PmActionDispatcher.Context, params: Map<String, String>) {
        val activity = context.activity as? ComponentActivity
            ?: throw PmActionException("CONTEXT_UNAVAILABLE", "当前页面不支持执行该动作")
        if (!AccountSessionStore.read(activity).loggedIn) {
            LoginActivity.start(activity)
            throw PmActionException("LOGIN_REQUIRED", "请先登录账号")
        }
        val credentialId = params["credentialId"]?.trim().orEmpty()
        if (credentialId.isEmpty()) {
            throw PmActionException("INVALID_PARAMS", "凭据编号无效")
        }
        val notificationId = params["notificationId"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: context.notificationId?.trim()?.takeIf { it.isNotEmpty() }

        if (!inFlightCredentials.add(credentialId)) {
            throw PmActionException("BUSY", "正在校验，请稍候")
        }

        val actionKey = "appeal_20028:$credentialId"
        val repo = EntryPointAccessors.fromApplication(activity.applicationContext, Dependencies::class.java)
            .notificationRepository()

        context.onActionStateChanged?.invoke(
            PmActionUiState(
                actionKey = actionKey,
                status = PmActionUiState.STATUS_EXECUTING,
                label = "正在校验…",
                executable = false,
            ),
        )

        activity.lifecycleScope.launch {
            try {
                val res = repo.appeal20028(credentialId = credentialId, notificationId = notificationId)
                if (activity.isFinishing || activity.isDestroyed) return@launch
                if (res.passed || res.enabled) {
                    PmMessage.success(activity, res.message.ifBlank { "验证通过，凭据已恢复启用" })
                    val serverState = res.actionState
                    context.onActionStateChanged?.invoke(
                        PmActionUiState(
                            actionKey = serverState?.actionKey ?: actionKey,
                            status = serverState?.status ?: PmActionUiState.STATUS_COMPLETED,
                            label = serverState?.label?.takeIf { it.isNotBlank() } ?: "已启用",
                            executable = serverState?.executable ?: false,
                            completedAt = serverState?.completedAt ?: res.checkedAt.takeIf { it > 0L },
                        ),
                    )
                } else {
                    val terminalState = terminalStateForErrorCode(actionKey, res.errorCode)
                    if (terminalState != null) {
                        context.onActionStateChanged?.invoke(terminalState)
                    } else {
                        context.onActionStateChanged?.invoke(
                            PmActionUiState(
                                actionKey = actionKey,
                                status = PmActionUiState.STATUS_ENABLED,
                                label = null,
                                executable = true,
                            ),
                        )
                    }
                    PmMessage.error(
                        activity,
                        res.message.ifBlank { "验证失败，请稍等一两分钟再试，或者撤回后重新登录" },
                    )
                }
            } catch (e: CancellationException) {
                context.onActionStateChanged?.invoke(
                    PmActionUiState(
                        actionKey = actionKey,
                        status = PmActionUiState.STATUS_ENABLED,
                        label = null,
                        executable = true,
                    ),
                )
                throw e
            } catch (e: Exception) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    context.onActionStateChanged?.invoke(
                        PmActionUiState(
                            actionKey = actionKey,
                            status = PmActionUiState.STATUS_ENABLED,
                            label = null,
                            executable = true,
                        ),
                    )
                    PmMessage.error(
                        activity,
                        e.message ?: "验证失败，请稍等一两分钟再试，或者撤回后重新登录",
                    )
                }
            } finally {
                inFlightCredentials.remove(credentialId)
            }
        }
    }

    internal fun terminalStateForErrorCode(actionKey: String, errorCode: String?): PmActionUiState? = when (errorCode) {
        "ACTION_ALREADY_COMPLETED" -> PmActionUiState(
            actionKey = actionKey,
            status = PmActionUiState.STATUS_COMPLETED,
            label = "已启用",
            executable = false,
        )
        "ACTION_EXPIRED" -> PmActionUiState(
            actionKey = actionKey,
            status = PmActionUiState.STATUS_EXPIRED,
            label = "已失效",
            executable = false,
        )
        else -> null
    }
}
